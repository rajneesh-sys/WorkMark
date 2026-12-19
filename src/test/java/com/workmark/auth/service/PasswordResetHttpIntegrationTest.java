package com.workmark.auth.service;

import com.workmark.testing.CloseTestContextAfterClass;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.jwt.secret=reset-http-integration-secret-with-more-than-32-characters",
        "app.auth.outbox.encryption-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "app.auth.activation-token-ttl=PT24H",
        "app.auth.password-reset-ttl=PT5M",
        "app.auth.password-reset-requests.async-enabled=true",
        "app.auth.login-rate-limit.reset-ip-max-failures=1000",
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
class PasswordResetHttpIntegrationTest {
    private static final String OLD_PASSWORD = "OldSecurePass!789";
    private static final String NEW_PASSWORD = "NewSecurePass!789";
    private static final String REQUEST = "/api/v1/auth/password-reset/request";
    private static final String CONFIRM = "/api/v1/auth/password-reset/confirm";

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
    @Autowired PostgresAccountTokenOutbox outbox;
    @Autowired PasswordResetRequestQueue requestQueue;
    @Autowired Clock clock;
    @MockitoBean AccountTokenDelivery delivery;
    @MockitoBean AccountTokenOutboxWorker worker;
    @MockitoBean PasswordResetRequestWorker requestWorker;

    private UUID companyId;
    private UUID userId;
    private String email;

    @BeforeEach
    void setUp() {
        reset(delivery);
        jdbc.update("DELETE FROM password_reset_request_queue");
        jdbc.update("UPDATE password_reset_request_queue_state SET pending_count=0");
        jdbc.update("DELETE FROM account_token_outbox");
        jdbc.update("DELETE FROM password_reset_attempt_buckets");
        jdbc.update("DELETE FROM login_attempt_buckets");
        companyId = UUID.randomUUID();
        userId = UUID.randomUUID();
        email = userId + "@example.com";
        jdbc.update("""
                INSERT INTO companies(id, company_name, email, status, time_zone_id, created_at, updated_at)
                VALUES (?, 'Reset test', ?, 'ACTIVE', 'UTC', now(), now())
                """, companyId, companyId + "@example.com");
        jdbc.update("""
                INSERT INTO user_accounts(id, company_id, display_name, email, password_hash, role, active,
                                          token_version, row_version, created_at, updated_at)
                VALUES (?, ?, 'Reset user', ?, ?, 'COMPANY_ADMIN', true, 0, 0, now(), now())
                """, userId, companyId, email, encoder.encode(OLD_PASSWORD));
    }

    @Test
    void malformedBodiesTokensAndPasswordsAreRejectedWithoutLeakingInput() throws Exception {
        for (String path : List.of(REQUEST, CONFIRM)) {
            for (String body : List.of("", "{", "null", "[]")) {
                mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(status().isBadRequest());
            }
            for (String body : List.of("{}", "{\"email\":\" \"}", "{\"email\":\"not-an-email\"}")) {
                mvc.perform(post(REQUEST).contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(status().isBadRequest());
            }
        }
        String validTokenShape = "A".repeat(43);
        for (String body : List.of(
                "{}", "{\"token\":\" \",\"newPassword\":\"" + NEW_PASSWORD + "\"}",
                "{\"token\":\"short\",\"newPassword\":\"" + NEW_PASSWORD + "\"}",
                "{\"token\":\"" + "A".repeat(65) + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}",
                "{\"token\":\"" + validTokenShape + "\"}",
                "{\"token\":\"" + validTokenShape + "\",\"newPassword\":\" \"}",
                "{\"token\":\"" + validTokenShape + "\",\"newPassword\":\"short\"}",
                "{\"token\":\"" + validTokenShape + "\",\"newPassword\":\"password123456\"}",
                "{\"token\":\"" + validTokenShape + "\",\"newPassword\":\"" + "x".repeat(73) + "\"}",
                "{\"token\":\"" + validTokenShape + "\",\"newPassword\":\"" + "é".repeat(37) + "\"}")) {
            String response = mvc.perform(post(CONFIRM).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
            assertFalse(response.contains(validTokenShape));
            assertFalse(response.contains(NEW_PASSWORD));
        }
        String invalid = json.writeValueAsString(Map.of("token", validTokenShape, "newPassword", NEW_PASSWORD));
        mvc.perform(post(CONFIRM).contentType(MediaType.APPLICATION_JSON).content(invalid))
                .andExpect(status().isBadRequest());
    }

    @Test
    void requestIsGenericAndEnqueuesEncryptedTokenWithConfiguredLifetime() throws Exception {
        JsonNode existing = requestReset(email);
        Instant responseTime = clock.instant();
        JsonNode unknown = requestReset(UUID.randomUUID() + "@example.com");
        assertEquals(existing.get("message"), unknown.get("message"));
        assertEquals(existing.get("data"), unknown.get("data"));
        assertFalse(existing.toString().contains(email));
        assertFalse(existing.toString().contains("developmentToken"));

        String hash = jdbc.queryForObject("SELECT password_reset_token_hash FROM user_accounts WHERE id=?",
                String.class, userId);
        Instant expiry = jdbc.queryForObject("SELECT password_reset_expires_at FROM user_accounts WHERE id=?",
                Timestamp.class, userId).toInstant();
        Instant requested = jdbc.queryForObject("SELECT password_reset_requested_at FROM user_accounts WHERE id=?",
                Timestamp.class, userId).toInstant();
        Duration ttl = Duration.ofMinutes(5);
        // PostgreSQL timestamps are rounded to microseconds.
        assertFalse(expiry.isBefore(requested.plus(ttl).minusNanos(1_000)),
                "Reset token expires before the configured lifetime");
        assertFalse(expiry.isAfter(responseTime.plus(ttl).plusNanos(1_000)),
                "Reset token expires after the configured lifetime");
        byte[] ciphertext = jdbc.queryForObject("SELECT payload_ciphertext FROM account_token_outbox",
                byte[].class);
        String token = deliverToken(email);
        assertNotEquals(token, hash);
        assertFalse(new String(ciphertext, StandardCharsets.UTF_8).contains(token));
        assertFalse(existing.toString().contains(token));
    }

    @Test
    void requestThrottleKeepsResponseGenericAndSuppressesFurtherIssuance() throws Exception {
        JsonNode first = requestReset(email);
        requestReset(email);
        requestReset(email);
        jdbc.update("""
                UPDATE user_accounts SET password_reset_token_hash=NULL, password_reset_expires_at=NULL,
                    password_reset_requested_at=NULL WHERE id=?
                """, userId);
        JsonNode throttled = requestReset(email);
        assertEquals(first.get("message"), throttled.get("message"));
        assertEquals(first.get("data"), throttled.get("data"));
        assertNull(jdbc.queryForObject("SELECT password_reset_token_hash FROM user_accounts WHERE id=?",
                String.class, userId));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM account_token_outbox", Integer.class));
    }

    @Test
    void queuedRequestsCanBeDrained() {
        requestQueue.enqueue(email);
        assertNull(jdbc.queryForObject("SELECT password_reset_token_hash FROM user_accounts WHERE id=?",
                String.class, userId));
        assertEquals(1, requestQueue.processPendingBatch());
        assertNotNull(jdbc.queryForObject("SELECT password_reset_token_hash FROM user_accounts WHERE id=?",
                String.class, userId));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM account_token_outbox", Integer.class));
    }

    @Test
    void ineligibleAccountsReceiveTheSameResponseWithoutQueuedMail() throws Exception {
        JsonNode unknown = requestReset(UUID.randomUUID() + "@example.com");
        jdbc.update("UPDATE user_accounts SET active=false WHERE id=?", userId);
        JsonNode inactive = requestReset(email);
        jdbc.update("UPDATE user_accounts SET active=true WHERE id=?", userId);
        jdbc.update("UPDATE companies SET status='INACTIVE' WHERE id=?", companyId);
        JsonNode suspended = requestReset(email);
        jdbc.update("UPDATE companies SET status='ARCHIVED' WHERE id=?", companyId);
        JsonNode archived = requestReset(email);

        for (JsonNode response : List.of(inactive, suspended, archived)) {
            assertEquals(unknown.get("message"), response.get("message"));
            assertEquals(unknown.get("data"), response.get("data"));
        }
        assertNull(jdbc.queryForObject("SELECT password_reset_token_hash FROM user_accounts WHERE id=?",
                String.class, userId));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM account_token_outbox", Integer.class));
    }

    @Test
    void concurrentRequestsQueueOnlyOneResetToken() throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return requestReset(email);
            });
            var second = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return requestReset(email);
            });
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            JsonNode firstResponse = first.get(30, TimeUnit.SECONDS);
            JsonNode secondResponse = second.get(30, TimeUnit.SECONDS);
            assertEquals(firstResponse.get("message"), secondResponse.get("message"));
            assertEquals(firstResponse.get("data"), secondResponse.get("data"));
        } finally {
            start.countDown();
        }
        assertNotNull(jdbc.queryForObject("SELECT password_reset_token_hash FROM user_accounts WHERE id=?",
                String.class, userId));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM account_token_outbox", Integer.class));
    }

    @Test
    void expiredAndConsumedTokensCannotBeReused() throws Exception {
        requestReset(email);
        String token = deliverToken(email);
        jdbc.update("UPDATE user_accounts SET password_reset_expires_at=? WHERE id=?",
                Timestamp.from(Instant.now().minusSeconds(1)), userId);
        confirm(token, NEW_PASSWORD, 400);
        assertTrue(encoder.matches(OLD_PASSWORD, passwordHash(userId)));

        jdbc.update("UPDATE user_accounts SET password_reset_expires_at=? WHERE id=?",
                Timestamp.from(Instant.now().plusSeconds(60)), userId);
        confirm(token, NEW_PASSWORD, 200);
        confirm(token, "OtherSecurePass!789", 400);
        assertTrue(encoder.matches(NEW_PASSWORD, passwordHash(userId)));
    }

    @Test
    void resetChangesOnlyBoundAccountAndRevokesItsJwt() throws Exception {
        UUID otherCompany = UUID.randomUUID();
        UUID otherUser = UUID.randomUUID();
        String otherEmail = otherUser + "@example.com";
        jdbc.update("""
                INSERT INTO companies(id, company_name, email, status, time_zone_id, created_at, updated_at)
                VALUES (?, 'Other tenant', ?, 'ACTIVE', 'UTC', now(), now())
                """, otherCompany, otherCompany + "@example.com");
        jdbc.update("""
                INSERT INTO user_accounts(id, company_id, display_name, email, password_hash, role, active,
                                          token_version, row_version, created_at, updated_at)
                VALUES (?, ?, 'Other user', ?, ?, 'COMPANY_ADMIN', true, 0, 0, now(), now())
                """, otherUser, otherCompany, otherEmail, encoder.encode(OLD_PASSWORD));
        String oldJwt = login(email, OLD_PASSWORD, 200);
        String otherJwt = login(otherEmail, OLD_PASSWORD, 200);
        requestReset(email);
        String token = deliverToken(email);

        confirm(token, NEW_PASSWORD, 200);
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + oldJwt))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + otherJwt))
                .andExpect(status().isOk());
        login(email, OLD_PASSWORD, 401);
        String newJwt = login(email, NEW_PASSWORD, 200);
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + newJwt))
                .andExpect(status().isOk());
        assertTrue(encoder.matches(OLD_PASSWORD, passwordHash(otherUser)));
        assertEquals(0, jdbc.queryForObject("SELECT token_version FROM user_accounts WHERE id=?",
                Integer.class, otherUser));
    }

    @Test
    void resetRejectsTokenWhenAccountOrTenantIsInactive() throws Exception {
        requestReset(email);
        String token = deliverToken(email);
        jdbc.update("UPDATE user_accounts SET active=false WHERE id=?", userId);
        confirm(token, NEW_PASSWORD, 400);
        assertTrue(encoder.matches(OLD_PASSWORD, passwordHash(userId)));

        jdbc.update("UPDATE user_accounts SET active=true WHERE id=?", userId);
        jdbc.update("UPDATE companies SET status='INACTIVE' WHERE id=?", companyId);
        confirm(token, NEW_PASSWORD, 400);
        assertTrue(encoder.matches(OLD_PASSWORD, passwordHash(userId)));
    }

    @Test
    void authenticatedPasswordChangeRevokesOutstandingResetToken() throws Exception {
        String jwt = login(email, OLD_PASSWORD, 200);
        requestReset(email);
        String token = deliverToken(email);
        mvc.perform(post("/api/v1/auth/password").header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("currentPassword", OLD_PASSWORD,
                                "newPassword", NEW_PASSWORD))))
                .andExpect(status().isOk());
        confirm(token, "OtherSecurePass!789", 400);
        assertTrue(encoder.matches(NEW_PASSWORD, passwordHash(userId)));
    }

    @Test
    void tenantSuspensionPermanentlyRevokesOutstandingResetToken() throws Exception {
        UUID superId = UUID.randomUUID();
        String superEmail = superId + "@example.com";
        jdbc.update("""
                INSERT INTO user_accounts(id, display_name, email, password_hash, role, active,
                                          token_version, row_version, created_at, updated_at)
                VALUES (?, 'Platform admin', ?, ?, 'SUPER_ADMIN', true, 0, 0, now(), now())
                """, superId, superEmail, encoder.encode(OLD_PASSWORD));
        String superJwt = login(superEmail, OLD_PASSWORD, 200);
        requestReset(email);
        String token = deliverToken(email);
        for (String action : List.of("suspend", "reactivate")) {
            mvc.perform(post("/api/v1/companies/{id}/" + action, companyId)
                            .header("Authorization", "Bearer " + superJwt)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"reason\":\"Security review\"}"))
                    .andExpect(status().isOk());
            confirm(token, NEW_PASSWORD, 400);
        }
        assertTrue(encoder.matches(OLD_PASSWORD, passwordHash(userId)));
    }

    @Test
    void concurrentConfirmationConsumesTokenExactlyOnce() throws Exception {
        requestReset(email);
        String token = deliverToken(email);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> concurrentConfirm(token, "FirstSecurePass!789", ready, start));
            var second = executor.submit(() -> concurrentConfirm(token, "SecondSecurePass!789", ready, start));
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            assertEquals(List.of(200, 400), java.util.stream.Stream.of(
                    first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)).sorted().toList());
        } finally {
            start.countDown();
        }
        assertEquals(1, jdbc.queryForObject("SELECT token_version FROM user_accounts WHERE id=?",
                Integer.class, userId));
        assertNull(jdbc.queryForObject("SELECT password_reset_token_hash FROM user_accounts WHERE id=?",
                String.class, userId));
    }

    private int concurrentConfirm(String token, String password, CountDownLatch ready, CountDownLatch start)
            throws Exception {
        ready.countDown();
        assertTrue(start.await(10, TimeUnit.SECONDS));
        return mvc.perform(post(CONFIRM).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "newPassword", password))))
                .andReturn().getResponse().getStatus();
    }

    private JsonNode requestReset(String address) throws Exception {
        String response = mvc.perform(post(REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", address))))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        requestQueue.processPendingBatch();
        return json.readTree(response);
    }

    private String deliverToken(String recipient) {
        assertEquals(1, outbox.processPendingBatch());
        ArgumentCaptor<String> token = ArgumentCaptor.forClass(String.class);
        verify(delivery).deliver(eq(recipient), anyString(), token.capture(), any(),
                eq(AccountTokenDelivery.Purpose.PASSWORD_RESET), anyString());
        return token.getValue();
    }

    private void confirm(String token, String password, int expectedStatus) throws Exception {
        mvc.perform(post(CONFIRM).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "newPassword", password))))
                .andExpect(status().is(expectedStatus));
    }

    private String login(String address, String password, int expectedStatus) throws Exception {
        String response = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", address, "password", password))))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString();
        return expectedStatus == 200 ? json.readTree(response).path("data").path("accessToken").asText() : null;
    }

    private String passwordHash(UUID id) {
        return jdbc.queryForObject("SELECT password_hash FROM user_accounts WHERE id=?", String.class, id);
    }
}
