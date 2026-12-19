package com.workmark.auth.service;

import com.workmark.testing.CloseTestContextAfterClass;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = {
        "app.jwt.secret=reset-queue-integration-secret-with-more-than-32-characters",
        "app.auth.outbox.encryption-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "app.auth.password-reset-requests.async-enabled=true",
        "app.auth.password-reset-requests.capacity=100",
        "app.auth.password-reset-requests.max-attempts=2",
        "app.auth.login-rate-limit.reset-max-failures=100",
        "app.auth.login-rate-limit.reset-ip-max-failures=100",
        "app.frontend.base-url=https://frontend.example.test",
        "app.cors.allowed-origins=https://frontend.example.test",
        "app.mail.from=noreply@example.test",
        "spring.mail.host=mail.example.test",
        "spring.datasource.hikari.data-source-properties.sslmode=disable"
})
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("prod")
@CloseTestContextAfterClass
class PasswordResetRequestQueueIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withInitScript("postgres-test-init.sql");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired ActivationTokenService tokens;
    @Autowired PasswordResetRequestQueue queue;
    @Autowired PlatformTransactionManager transactionManager;
    @MockitoBean AccountTokenDelivery delivery;
    @MockitoBean AccountTokenOutboxWorker deliveryWorker;
    @MockitoBean PasswordResetRequestWorker requestWorker;
    private UUID userId;
    private String email;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM password_reset_request_queue");
        jdbc.update("UPDATE password_reset_request_queue_state SET pending_count=0");
        jdbc.update("DELETE FROM password_reset_attempt_buckets");
        jdbc.update("DELETE FROM account_token_outbox");
        UUID companyId = UUID.randomUUID();
        userId = UUID.randomUUID();
        email = userId + "@example.com";
        jdbc.update("""
                INSERT INTO companies(id, company_name, email, status, time_zone_id, created_at, updated_at)
                VALUES (?, 'Queue test', ?, 'ACTIVE', 'UTC', now(), now())
                """, companyId, companyId + "@example.com");
        jdbc.update("""
                INSERT INTO user_accounts(id, company_id, display_name, email, password_hash, role, active,
                                          token_version, row_version, created_at, updated_at)
                VALUES (?, ?, 'Queue user', ?, ?, 'COMPANY_ADMIN', true, 0, 0, now(), now())
                """, userId, companyId, email, encoder.encode("OldSecurePass!789"));
    }

    @Test
    void requestsAreDurableEncryptedAndProcessedAfterTheResponse() throws Exception {
        MockHttpServletResponse known = response(email, "192.0.2.1");
        MockHttpServletResponse unknown = response(UUID.randomUUID() + "@example.com", "192.0.2.2");
        assertEquals(202, known.getStatus());
        assertEquals(202, unknown.getStatus());
        var knownBody = json.readTree(known.getContentAsString());
        var unknownBody = json.readTree(unknown.getContentAsString());
        assertEquals(knownBody.path("message"), unknownBody.path("message"));
        assertEquals(knownBody.path("data"), unknownBody.path("data"));
        assertFalse(known.getContentAsString().contains(email));
        assertNull(tokenHash());
        assertEquals(0, count("account_token_outbox"));
        byte[] ciphertext = jdbc.queryForList(
                "SELECT payload_ciphertext FROM password_reset_request_queue", byte[].class).get(0);
        assertFalse(new String(ciphertext, StandardCharsets.UTF_8).contains(email));
        assertEquals(2, queue.processPendingBatch());
        assertNotNull(tokenHash());
        assertEquals(1, count("account_token_outbox"));
        assertEquals(0, pending());
        assertEquals(2, jdbc.queryForObject("""
                SELECT count(*) FROM password_reset_request_queue
                WHERE status='COMPLETED' AND payload_nonce IS NULL AND payload_ciphertext IS NULL
                """, Integer.class));
    }

    @Test
    void accountLimitedRequestsUseBoundedEncryptedNoOpAndStillConsumeIpQuota() throws Exception {
        MockHttpServletResponse allowed = response(email, "198.51.100.1");
        assertEquals(202, allowed.getStatus());
        int realLength = jdbc.queryForObject(
                "SELECT octet_length(payload_ciphertext) FROM password_reset_request_queue", Integer.class);
        assertEquals(1, queue.processPendingBatch());
        jdbc.update("UPDATE password_reset_attempt_buckets SET failure_count=99");
        assertEquals(202, request(email, "198.51.100.2"));
        assertEquals(1, queue.processPendingBatch());
        jdbc.update("""
                UPDATE user_accounts SET password_reset_token_hash=NULL, password_reset_expires_at=NULL,
                    password_reset_requested_at=NULL WHERE id=?
                """, userId);
        jdbc.update("DELETE FROM account_token_outbox");

        MockHttpServletResponse suppressed = response(email, "198.51.100.3");
        assertEquals(202, suppressed.getStatus());
        assertEquals(json.readTree(allowed.getContentAsString()).path("message"),
                json.readTree(suppressed.getContentAsString()).path("message"));
        assertEquals(1, pending());
        assertEquals(realLength, jdbc.queryForObject("""
                SELECT octet_length(payload_ciphertext) FROM password_reset_request_queue WHERE status='PENDING'
                """, Integer.class));
        assertEquals(1, queue.processPendingBatch());
        assertEquals(Boolean.FALSE, jdbc.queryForObject("""
                SELECT account_admitted FROM password_reset_request_queue
                WHERE status='COMPLETED' ORDER BY updated_at DESC LIMIT 1
                """, Boolean.class));
        assertNull(tokenHash());
        assertEquals(0, count("account_token_outbox"));

        jdbc.update("UPDATE password_reset_attempt_buckets SET failure_count=99 WHERE blocked_until IS NULL");
        assertEquals(202, request(email, "198.51.100.3"));
        assertEquals(1, pending());
        assertEquals(202, request(email, "198.51.100.3"));
        assertEquals(1, pending());
        assertEquals(1, queue.processPendingBatch());
        jdbc.update("UPDATE password_reset_request_queue_state SET pending_count=100");
        assertEquals(503, request(email, "198.51.100.4"));
        assertNull(tokenHash());
    }

    @Test
    void expiredRequestsAreDiscardedAndReleaseCapacity() throws Exception {
        assertEquals(202, request(email, "192.0.2.3"));
        jdbc.update("UPDATE password_reset_request_queue SET expires_at=now()-interval '1 second'");
        queue.processPendingBatch();
        assertNull(tokenHash());
        assertEquals(0, pending());
        assertEquals("EXPIRED", jdbc.queryForObject("SELECT status FROM password_reset_request_queue", String.class));
    }

    @Test
    void expiredLeaseIsReclaimedAfterInterruptedWorker() throws Exception {
        assertEquals(202, request(email, "192.0.2.6"));
        jdbc.update("""
                UPDATE password_reset_request_queue SET status='PROCESSING', attempt_count=1,
                    lease_token=?, lease_until=now()-interval '1 second'
                """, UUID.randomUUID());
        queue.processPendingBatch();
        assertEquals(2, jdbc.queryForObject("SELECT attempt_count FROM password_reset_request_queue", Integer.class));
        assertEquals("COMPLETED", jdbc.queryForObject("SELECT status FROM password_reset_request_queue", String.class));
        assertEquals(1, count("account_token_outbox"));
        assertEquals(0, pending());
    }

    @Test
    void interruptedFinalAttemptIsNotRetriedBeyondLimit() throws Exception {
        assertEquals(202, request(email, "192.0.2.7"));
        jdbc.update("""
                UPDATE password_reset_request_queue SET status='PROCESSING', attempt_count=2,
                    lease_token=?, lease_until=now()-interval '1 second'
                """, UUID.randomUUID());
        queue.processPendingBatch();
        assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM password_reset_request_queue", String.class));
        assertEquals(2, jdbc.queryForObject("SELECT attempt_count FROM password_reset_request_queue", Integer.class));
        assertNull(tokenHash());
        assertEquals(0, count("account_token_outbox"));
        assertEquals(0, pending());
    }

    @Test
    void competingWorkersCannotExceedRetryLimit() throws Exception {
        assertEquals(202, request(email, "192.0.2.8"));
        jdbc.update("""
                UPDATE password_reset_request_queue SET status='PROCESSING', attempt_count=1,
                    payload_ciphertext=decode('00','hex'), lease_token=?,
                    lease_until=now()-interval '1 second'
                """, UUID.randomUUID());
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(8)) {
            var tasks = java.util.stream.IntStream.range(0, 8)
                    .mapToObj(index -> executor.submit(() -> {
                        assertTrue(start.await(10, TimeUnit.SECONDS));
                        queue.processPendingBatch();
                        return null;
                    })).toList();
            start.countDown();
            for (var task : tasks) task.get(30, TimeUnit.SECONDS);
        }
        assertEquals(2, jdbc.queryForObject("SELECT attempt_count FROM password_reset_request_queue", Integer.class));
        assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM password_reset_request_queue", String.class));
        assertEquals(0, pending());
        assertNull(tokenHash());
        assertEquals(0, count("account_token_outbox"));
    }

    @Test
    void corruptRequestsRetryThenFailWithoutIssuingTokens() throws Exception {
        assertEquals(202, request(email, "192.0.2.4"));
        jdbc.update("UPDATE password_reset_request_queue SET payload_ciphertext=decode('00','hex')");
        queue.processPendingBatch();
        assertEquals(1, pending());
        assertEquals(1, jdbc.queryForObject("SELECT attempt_count FROM password_reset_request_queue", Integer.class));
        jdbc.update("UPDATE password_reset_request_queue SET next_attempt_at=now()-interval '1 second'");
        queue.processPendingBatch();
        assertEquals(0, pending());
        assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM password_reset_request_queue", String.class));
        assertNull(tokenHash());
        assertEquals(0, count("account_token_outbox"));
    }

    @Test
    void fullQueueFailsExplicitlyWithoutCreatingARequest() throws Exception {
        jdbc.update("UPDATE password_reset_request_queue_state SET pending_count=100");
        assertEquals(503, request(email, "192.0.2.5"));
        assertEquals(0, count("password_reset_request_queue"));
        assertNull(tokenHash());
    }

    @Test
    void concurrentIntakeCannotExceedQueueCapacity() throws Exception {
        jdbc.update("UPDATE password_reset_request_queue_state SET pending_count=97");
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(20)) {
            var tasks = java.util.stream.IntStream.range(0, 20)
                    .mapToObj(index -> executor.submit(() -> {
                        assertTrue(start.await(10, TimeUnit.SECONDS));
                        return request(UUID.randomUUID() + "@example.com", "203.0.113." + (index + 1));
                    })).toList();
            start.countDown();
            int accepted = 0;
            int full = 0;
            for (var task : tasks) {
                int status = task.get(60, TimeUnit.SECONDS);
                if (status == 202) accepted++;
                else if (status == 503) full++;
                else fail("Unexpected HTTP status: " + status);
            }
            assertEquals(3, accepted);
            assertEquals(17, full);
        }
        assertEquals(100, pending());
        assertEquals(3, count("password_reset_request_queue"));
    }

    @Test
    void queuedRequestsAreRevokedByAccountAndTenantSecurityChanges() throws Exception {
        UUID companyId = jdbc.queryForObject("SELECT company_id FROM user_accounts WHERE id=?", UUID.class, userId);
        for (int i = 0; i < 5; i++) {
            assertEquals(202, request(email, "192.0.2." + (10 + i)));
            if (i == 0) {
                jdbc.update("UPDATE user_accounts SET password_hash=? WHERE id=?", encoder.encode("ChangedPass!789"), userId);
            } else if (i == 1) {
                jdbc.update("UPDATE user_accounts SET active=false WHERE id=?", userId);
                jdbc.update("UPDATE user_accounts SET active=true WHERE id=?", userId);
            } else if (i == 2) {
                jdbc.update("UPDATE companies SET status='INACTIVE' WHERE id=?", companyId);
                jdbc.update("UPDATE user_accounts SET token_version=token_version+1 WHERE company_id=?", companyId);
                jdbc.update("UPDATE companies SET status='ACTIVE' WHERE id=?", companyId);
            } else if (i == 3) {
                jdbc.update("UPDATE user_accounts SET token_version=token_version+1 WHERE id=?", userId);
            } else {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    jdbc.update("UPDATE companies SET status='ARCHIVED' WHERE id=?", companyId);
                    jdbc.update("UPDATE user_accounts SET token_version=token_version+1 WHERE company_id=?", companyId);
                });
                jdbc.update("UPDATE companies SET status='INACTIVE' WHERE id=?", companyId);
                jdbc.update("UPDATE companies SET status='ACTIVE' WHERE id=?", companyId);
            }
            queue.processPendingBatch();
            assertNull(tokenHash());
            assertEquals(0, pending());
            assertEquals(0, count("account_token_outbox"));
        }
    }

    @Test
    void queuedRequestIsRevokedWhenConcurrentPasswordChangeCommitsAfterIntake() throws Exception {
        CountDownLatch updated = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var change = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbc.update("UPDATE user_accounts SET password_hash=? WHERE id=?",
                        encoder.encode("ChangedPass!789"), userId);
                updated.countDown();
                try {
                    if (!commit.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("Commit timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }));
            try {
                assertTrue(updated.await(10, TimeUnit.SECONDS));
                assertEquals(202, request(email, "192.0.2.60"));
            } finally {
                commit.countDown();
            }
            change.get(20, TimeUnit.SECONDS);
        }
        assertEquals(1, queue.processPendingBatch());
        assertNull(tokenHash());
        assertEquals(0, count("account_token_outbox"));
    }

    @Test
    void rolledBackConcurrentSecurityChangeDoesNotRevokeRequest() throws Exception {
        CountDownLatch updated = new CountDownLatch(1);
        CountDownLatch rollback = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var change = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbc.update("UPDATE user_accounts SET password_hash=? WHERE id=?", "rolled-back-hash", userId);
                updated.countDown();
                try {
                    if (!rollback.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("Rollback timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
                status.setRollbackOnly();
            }));
            try {
                assertTrue(updated.await(10, TimeUnit.SECONDS));
                assertEquals(202, request(email, "192.0.2.61"));
            } finally {
                rollback.countDown();
            }
            change.get(20, TimeUnit.SECONDS);
        }
        assertEquals(1, queue.processPendingBatch());
        assertNotNull(tokenHash());
        assertEquals(1, count("account_token_outbox"));
    }

    @Test
    void requestAfterCommittedSecurityChangeCanIssueToken() throws Exception {
        jdbc.update("UPDATE user_accounts SET password_hash=? WHERE id=?", encoder.encode("ChangedPass!789"), userId);
        assertEquals(202, request(email, "192.0.2.62"));
        assertEquals(1, queue.processPendingBatch());
        assertNotNull(tokenHash());
        assertEquals(1, count("account_token_outbox"));
    }

    @Test
    void authenticatedPasswordChangeRevokesQueuedRequest() throws Exception {
        String login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", "OldSecurePass!789"))))
                .andReturn().getResponse().getContentAsString();
        String jwt = json.readTree(login).path("data").path("accessToken").asText();
        assertFalse(jwt.isBlank());
        assertEquals(202, request(email, "192.0.2.63"));
        assertEquals(200, mvc.perform(post("/api/v1/auth/password").header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
                                Map.of("currentPassword", "OldSecurePass!789", "newPassword", "ChangedPass!789"))))
                .andReturn().getResponse().getStatus());
        assertEquals(1, queue.processPendingBatch());
        assertNull(tokenHash());
        assertEquals(0, count("account_token_outbox"));
    }

    @Test
    void successfulResetConfirmationRevokesQueuedRequest() throws Exception {
        var token = tokens.issue(java.time.Duration.ofMinutes(10));
        jdbc.update("""
                UPDATE user_accounts SET password_reset_token_hash=?, password_reset_expires_at=?,
                    password_reset_requested_at=now() WHERE id=?
                """, token.hash(), java.sql.Timestamp.from(token.expiresAt()), userId);
        assertEquals(202, request(email, "192.0.2.64"));
        assertEquals(200, mvc.perform(post("/api/v1/auth/password-reset/confirm")
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
                                Map.of("token", token.value(), "newPassword", "ChangedPass!789"))))
                .andReturn().getResponse().getStatus());
        assertEquals(1, queue.processPendingBatch());
        assertNull(tokenHash());
        assertEquals(0, count("account_token_outbox"));
    }

    @Test
    void emailChangeAndAccountRecreationRevokeQueuedRequests() throws Exception {
        assertEquals(202, request(email, "192.0.2.65"));
        jdbc.update("UPDATE user_accounts SET email=? WHERE id=?", "changed-" + email, userId);
        jdbc.update("UPDATE user_accounts SET email=? WHERE id=?", email, userId);
        assertEquals(1, queue.processPendingBatch());
        assertNull(tokenHash());
        assertEquals(0, count("account_token_outbox"));

        assertEquals(202, request(email, "192.0.2.66"));
        UUID companyId = jdbc.queryForObject("SELECT company_id FROM user_accounts WHERE id=?", UUID.class, userId);
        jdbc.update("DELETE FROM user_accounts WHERE id=?", userId);
        userId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO user_accounts(id, company_id, display_name, email, password_hash, role, active,
                                          token_version, row_version, created_at, updated_at)
                VALUES (?, ?, 'Replacement user', ?, ?, 'COMPANY_ADMIN', true, 0, 0, now(), now())
                """, userId, companyId, email, encoder.encode("OldSecurePass!789"));
        assertEquals(1, queue.processPendingBatch());
        assertNull(tokenHash());
        assertEquals(0, count("account_token_outbox"));
    }

    @Test
    void accountCreationCommittedAfterIntakeCannotReceiveStaleReset() throws Exception {
        String newEmail = UUID.randomUUID() + "@example.com";
        UUID companyId = jdbc.queryForObject("SELECT company_id FROM user_accounts WHERE id=?", UUID.class, userId);
        UUID newUserId = UUID.randomUUID();
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var creation = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbc.update("""
                        INSERT INTO user_accounts(id, company_id, display_name, email, password_hash, role, active,
                                                  token_version, row_version, created_at, updated_at)
                        VALUES (?, ?, 'New user', ?, ?, 'COMPANY_ADMIN', true, 0, 0, now(), now())
                        """, newUserId, companyId, newEmail, "new-hash");
                inserted.countDown();
                try {
                    if (!commit.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("Commit timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }));
            try {
                assertTrue(inserted.await(10, TimeUnit.SECONDS));
                assertEquals(202, request(newEmail, "192.0.2.70"));
            } finally {
                commit.countDown();
            }
            creation.get(20, TimeUnit.SECONDS);
        }
        assertEquals(1, queue.processPendingBatch());
        assertNull(jdbc.queryForObject("SELECT password_reset_token_hash FROM user_accounts WHERE id=?",
                String.class, newUserId));
        assertEquals(0, count("account_token_outbox"));
    }

    @Test
    void retryAfterSecurityChangeCannotIssueStaleToken() throws Exception {
        assertEquals(202, request(email, "192.0.2.67"));
        jdbc.execute("""
                CREATE FUNCTION test_reset_queue_fail_retry() RETURNS trigger AS $$
                BEGIN
                    IF NEW.status = 'COMPLETED' THEN RAISE EXCEPTION 'test failure'; END IF;
                    RETURN NEW;
                END;
                $$ LANGUAGE plpgsql
                """);
        jdbc.execute("""
                CREATE TRIGGER test_reset_queue_fail_retry BEFORE UPDATE ON password_reset_request_queue
                FOR EACH ROW EXECUTE FUNCTION test_reset_queue_fail_retry()
                """);
        try {
            assertEquals(1, queue.processPendingBatch());
            assertEquals(1, pending());
            assertNull(tokenHash());
            assertEquals(0, count("account_token_outbox"));
        } finally {
            jdbc.execute("DROP TRIGGER test_reset_queue_fail_retry ON password_reset_request_queue");
            jdbc.execute("DROP FUNCTION test_reset_queue_fail_retry()");
        }
        jdbc.update("UPDATE user_accounts SET password_hash=? WHERE id=?", encoder.encode("ChangedPass!789"), userId);
        jdbc.update("UPDATE password_reset_request_queue SET next_attempt_at=now()-interval '1 second'");
        assertEquals(1, queue.processPendingBatch());
        assertEquals(0, pending());
        assertNull(tokenHash());
        assertEquals(0, count("account_token_outbox"));
    }

    @Test
    void concurrentSecurityChangesAndWorkersCannotIssueStaleTokens() throws Exception {
        CountDownLatch updated = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(3)) {
            var first = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbc.update("UPDATE user_accounts SET password_hash=? WHERE id=?", "first-change", userId);
                updated.countDown();
                try {
                    if (!commit.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("Commit timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }));
            try {
                assertTrue(updated.await(10, TimeUnit.SECONDS));
                var second = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    secondStarted.countDown();
                    jdbc.update("UPDATE user_accounts SET token_version=token_version+1 WHERE id=?", userId);
                }));
                assertTrue(secondStarted.await(10, TimeUnit.SECONDS));
                assertEquals(202, request(email, "192.0.2.68"));
                assertEquals(202, request(email, "192.0.2.69"));
                commit.countDown();
                first.get(20, TimeUnit.SECONDS);
                second.get(20, TimeUnit.SECONDS);
                var worker1 = executor.submit(queue::processPendingBatch);
                var worker2 = executor.submit(queue::processPendingBatch);
                assertEquals(2, worker1.get(30, TimeUnit.SECONDS) + worker2.get(30, TimeUnit.SECONDS));
            } finally {
                commit.countDown();
            }
        }
        assertEquals(0, pending());
        assertNull(tokenHash());
        assertEquals(0, count("account_token_outbox"));
    }

    @Test
    void intakeDoesNotWaitForAnAccountTableLock() throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var holder = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbc.execute("LOCK TABLE user_accounts IN ACCESS EXCLUSIVE MODE");
                locked.countDown();
                try {
                    if (!release.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("Lock release timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }));
            try {
                assertTrue(locked.await(10, TimeUnit.SECONDS));
                var accepted = executor.submit(() -> request(email, "192.0.2.40"));
                assertEquals(202, accepted.get(10, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
            holder.get(20, TimeUnit.SECONDS);
        }
        assertEquals(1, pending());
    }

    @Test
    void intakeDoesNotWaitForAnAccountRateLimitBucketLock() throws Exception {
        assertEquals(202, request(email, "192.0.2.50"));
        assertEquals(1, queue.processPendingBatch());
        var mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(
                "reset-queue-integration-secret-with-more-than-32-characters".getBytes(StandardCharsets.UTF_8),
                "HmacSHA256"));
        String accountKey = java.util.HexFormat.of().formatHex(
                mac.doFinal(("reset-account:" + email).getBytes(StandardCharsets.UTF_8)));
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var holder = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT key_hash FROM password_reset_attempt_buckets WHERE key_hash=? FOR UPDATE",
                        String.class, accountKey);
                locked.countDown();
                try {
                    if (!release.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("Lock release timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }));
            try {
                assertTrue(locked.await(10, TimeUnit.SECONDS));
                var accepted = executor.submit(() -> request(email, "192.0.2.51"));
                assertEquals(202, accepted.get(10, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
            holder.get(20, TimeUnit.SECONDS);
        }
    }

    @Test
    void workerReleasesAccountBucketBeforeWaitingForUserLock() throws Exception {
        assertEquals(202, request(email, "192.0.2.52"));
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch checkBucket = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var holder = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM user_accounts WHERE id=? FOR UPDATE", UUID.class, userId);
                locked.countDown();
                try {
                    if (!checkBucket.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("Admission timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
                jdbc.execute("SET LOCAL lock_timeout='2s'");
                jdbc.update("DELETE FROM password_reset_attempt_buckets");
            }));
            try {
                assertTrue(locked.await(10, TimeUnit.SECONDS));
                var worker = executor.submit(queue::processPendingBatch);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                boolean admitted = false;
                while (System.nanoTime() < deadline) {
                    admitted = Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT account_admitted FROM password_reset_request_queue", Boolean.class));
                    if (admitted) break;
                    Thread.sleep(20);
                }
                assertTrue(admitted, "Worker did not commit account admission before acquiring the user lock");
                checkBucket.countDown();
                holder.get(10, TimeUnit.SECONDS);
                assertEquals(1, worker.get(20, TimeUnit.SECONDS));
            } finally {
                checkBucket.countDown();
            }
        }
    }

    @Test
    void failedQueueInsertDoesNotReturnAcceptedOrReserveCapacity() throws Exception {
        jdbc.execute("""
                CREATE FUNCTION test_reset_queue_fail_insert() RETURNS trigger AS $$
                BEGIN RAISE EXCEPTION 'test failure'; END;
                $$ LANGUAGE plpgsql
                """);
        jdbc.execute("""
                CREATE TRIGGER test_reset_queue_fail_insert BEFORE INSERT ON password_reset_request_queue
                FOR EACH ROW EXECUTE FUNCTION test_reset_queue_fail_insert()
                """);
        try {
            assertEquals(500, request(email, "192.0.2.41"));
            assertEquals(0, pending());
            assertEquals(0, count("password_reset_request_queue"));
        } finally {
            jdbc.execute("DROP TRIGGER test_reset_queue_fail_insert ON password_reset_request_queue");
            jdbc.execute("DROP FUNCTION test_reset_queue_fail_insert()");
        }
    }

    @Test
    void processingRollbackDoesNotLeaveTokenOrDeliveryAndCanRetry() throws Exception {
        assertEquals(202, request(email, "192.0.2.30"));
        jdbc.execute("""
                CREATE FUNCTION test_reset_queue_fail_completion() RETURNS trigger AS $$
                BEGIN
                    IF NEW.status = 'COMPLETED' THEN RAISE EXCEPTION 'test failure'; END IF;
                    RETURN NEW;
                END;
                $$ LANGUAGE plpgsql
                """);
        jdbc.execute("""
                CREATE TRIGGER test_reset_queue_fail_completion BEFORE UPDATE ON password_reset_request_queue
                FOR EACH ROW EXECUTE FUNCTION test_reset_queue_fail_completion()
                """);
        try {
            queue.processPendingBatch();
            assertNull(tokenHash());
            assertEquals(0, count("account_token_outbox"));
            assertEquals(1, pending());
            assertEquals(Boolean.TRUE, jdbc.queryForObject(
                    "SELECT account_admitted FROM password_reset_request_queue", Boolean.class));
        } finally {
            jdbc.execute("DROP TRIGGER test_reset_queue_fail_completion ON password_reset_request_queue");
            jdbc.execute("DROP FUNCTION test_reset_queue_fail_completion()");
        }
        jdbc.update("UPDATE password_reset_request_queue SET next_attempt_at=now()-interval '1 second'");
        queue.processPendingBatch();
        assertNotNull(tokenHash());
        assertEquals(1, count("account_token_outbox"));
        assertEquals(0, pending());
        assertEquals(2, jdbc.queryForObject(
                "SELECT sum(failure_count) FROM password_reset_attempt_buckets", Integer.class));
    }

    @Test
    void simultaneousRequestsAndWorkersIssueOnlyOneToken() throws Exception {
        for (int workers : List.of(2, 10, 25, 50)) {
            jdbc.update("DELETE FROM password_reset_request_queue");
            jdbc.update("UPDATE password_reset_request_queue_state SET pending_count=0");
            jdbc.update("DELETE FROM password_reset_attempt_buckets");
            jdbc.update("DELETE FROM account_token_outbox");
            jdbc.update("""
                    UPDATE user_accounts SET password_reset_token_hash=NULL, password_reset_expires_at=NULL,
                        password_reset_requested_at=NULL WHERE id=?
                    """, userId);
            CountDownLatch start = new CountDownLatch(1);
            try (var executor = Executors.newFixedThreadPool(workers)) {
                var tasks = new ArrayList<java.util.concurrent.Future<Integer>>();
                for (int i = 0; i < workers; i++) {
                    int ip = i + 1;
                    tasks.add(executor.submit(() -> {
                        assertTrue(start.await(10, TimeUnit.SECONDS));
                        return request(email, "198.51.100." + ip);
                    }));
                }
                start.countDown();
                for (var task : tasks) assertEquals(202, task.get(60, TimeUnit.SECONDS));
            }
            assertEquals(workers, pending());
            try (var executor = Executors.newFixedThreadPool(4)) {
                var tasks = new ArrayList<java.util.concurrent.Future<?>>();
                for (int i = 0; i < 4; i++) {
                    tasks.add(executor.submit(() -> {
                        while (queue.processPendingBatch() > 0) { }
                    }));
                }
                for (var task : tasks) task.get(60, TimeUnit.SECONDS);
            }
            assertEquals(0, pending());
            assertNotNull(tokenHash());
            assertEquals(1, count("account_token_outbox"));
        }
    }

    private int request(String address, String ip) throws Exception {
        return response(address, ip).getStatus();
    }

    private MockHttpServletResponse response(String address, String ip) throws Exception {
        return mvc.perform(post("/api/v1/auth/password-reset/request")
                        .with(request -> { request.setRemoteAddr(ip); return request; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", address))))
                .andReturn().getResponse();
    }

    private String tokenHash() {
        return jdbc.queryForObject("SELECT password_reset_token_hash FROM user_accounts WHERE id=?", String.class, userId);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private long pending() {
        return jdbc.queryForObject("SELECT pending_count FROM password_reset_request_queue_state WHERE id=1", Long.class);
    }
}
