package com.workmark.auth.service;

import com.workmark.testing.CloseTestContextAfterClass;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.HexFormat;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "app.jwt.secret=reset-limiter-integration-secret-with-more-than-32-characters",
        "app.auth.login-rate-limit.reset-max-failures=1000",
        "app.auth.login-rate-limit.reset-ip-max-failures=1000",
        "app.auth.login-rate-limit.reset-max-tracked-keys=10000"
})
@Testcontainers
@CloseTestContextAfterClass
class PostgresPasswordResetRateLimiterIntegrationTest {
    private static final String SECRET = "reset-limiter-integration-secret-with-more-than-32-characters";
    private static final long PREVIOUS_GLOBAL_LOCK_KEY = 6288528922353146195L;

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withInitScript("postgres-test-init.sql");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired Clock clock;

    @BeforeEach
    void clearBuckets() {
        jdbc.update("DELETE FROM password_reset_attempt_buckets");
    }

    @Test
    void requestCountsSurviveRollbackOfTheCallingTransaction() throws Exception {
        PostgresPasswordResetRateLimiter limiter = limiter(configuredProperties());
        TransactionTemplate outer = new TransactionTemplate(transactionManager);
        outer.executeWithoutResult(status -> {
            assertTrue(limiter.isAllowed("192.0.2.1", "rollback@example.com"));
            limiter.recordRequest("192.0.2.1", "rollback@example.com");
            status.setRollbackOnly();
        });
        assertEquals(1, jdbc.queryForObject(
                "SELECT failure_count FROM password_reset_attempt_buckets WHERE key_hash = ?",
                Integer.class, hash("reset-account:rollback@example.com")));
    }

    @Test
    void concurrentRequestsForOneAccountDoNotLoseBucketUpdates() throws Exception {
        int workers = 16;
        LoginRateLimitProperties config = configuredProperties();
        PostgresPasswordResetRateLimiter limiter = limiter(config);
        ExecutorService executor = Executors.newFixedThreadPool(workers);
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch start = new CountDownLatch(1);
        try {
            var tasks = java.util.stream.IntStream.range(0, workers)
                    .mapToObj(index -> executor.submit(() -> {
                        ready.countDown();
                        assertTrue(start.await(10, TimeUnit.SECONDS));
                        limiter.recordRequest("192.0.2." + (index + 1), "same@example.com");
                        return null;
                    })).toList();
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            for (var task : tasks) task.get(30, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }

        assertEquals(workers, jdbc.queryForObject(
                "SELECT failure_count FROM password_reset_attempt_buckets WHERE key_hash = ?",
                Integer.class, hash("reset-account:same@example.com")));
    }

    @Test
    void atomicAdmissionEnforcesAccountThresholdUnderConcurrency() throws Exception {
        int workers = 50;
        LoginRateLimitProperties config = configuredProperties();
        config.setResetMaxFailures(3);
        config.setBaseBlock(Duration.ofMinutes(1));
        PostgresPasswordResetRateLimiter limiter = limiter(config);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(workers)) {
            var tasks = java.util.stream.IntStream.range(0, workers)
                    .mapToObj(index -> executor.submit(() -> {
                        assertTrue(start.await(10, TimeUnit.SECONDS));
                        return limiter.tryAcquire("198.51.100." + (index + 1), "atomic@example.com");
                    })).toList();
            start.countDown();
            int admitted = 0;
            for (var task : tasks) if (task.get(60, TimeUnit.SECONDS)) admitted++;
            assertEquals(3, admitted);
        }
        assertEquals(4, jdbc.queryForObject("SELECT count(*) FROM password_reset_attempt_buckets", Integer.class));
    }

    @Test
    void confirmationAdmissionIsDistributedAtomicAndIndependent() throws Exception {
        LoginRateLimitProperties config = configuredProperties();
        config.setResetIpMaxFailures(3);
        PostgresPasswordResetRateLimiter first = limiter(config);
        PostgresPasswordResetRateLimiter second = limiter(config);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(20)) {
            var tasks = java.util.stream.IntStream.range(0, 20)
                    .mapToObj(index -> executor.submit(() -> {
                        assertTrue(start.await(10, TimeUnit.SECONDS));
                        return (index % 2 == 0 ? first : second).tryAcquireConfirmation("198.51.100.1");
                    })).toList();
            start.countDown();
            int admitted = 0;
            for (var task : tasks) if (task.get(60, TimeUnit.SECONDS)) admitted++;
            assertEquals(3, admitted);
        }
        assertTrue(first.tryAcquire("198.51.100.1", "independent@example.com"));
        assertTrue(second.tryAcquireConfirmation("198.51.100.2"));
        assertEquals(1, jdbc.queryForObject(
                "SELECT block_level FROM password_reset_attempt_buckets WHERE key_hash=?",
                Integer.class, hash("reset-confirm-ip:198.51.100.1")));
    }

    @Test
    void confirmationAdmissionRespectsSharedBucketCapacity() {
        LoginRateLimitProperties config = configuredProperties();
        config.setResetMaxTrackedKeys(2);
        PostgresPasswordResetRateLimiter limiter = limiter(config);
        assertTrue(limiter.tryAcquireConfirmation("198.51.100.1"));
        assertTrue(limiter.tryAcquireConfirmation("198.51.100.2"));
        assertTrue(!limiter.tryAcquireConfirmation("198.51.100.3"));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM password_reset_attempt_buckets", Integer.class));
    }

    @Test
    void workerAccountAdmissionEnforcesThresholdAcrossConcurrentTransactions() throws Exception {
        LoginRateLimitProperties config = configuredProperties();
        config.setResetMaxFailures(3);
        PostgresPasswordResetRateLimiter limiter = limiter(config);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(10)) {
            var tasks = java.util.stream.IntStream.range(0, 10).mapToObj(index -> executor.submit(() -> {
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return new TransactionTemplate(transactionManager)
                        .execute(status -> limiter.tryAcquireAccount("worker@example.com"));
            })).toList();
            start.countDown();
            int admitted = 0;
            for (var task : tasks) if (Boolean.TRUE.equals(task.get(60, TimeUnit.SECONDS))) admitted++;
            assertEquals(3, admitted);
        }
    }

    @Test
    void newBucketsCannotExceedCapacityDuringConcurrentAdmission() throws Exception {
        LoginRateLimitProperties config = configuredProperties();
        config.setResetMaxTrackedKeys(4);
        PostgresPasswordResetRateLimiter limiter = limiter(config);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(20)) {
            var tasks = java.util.stream.IntStream.range(0, 20)
                    .mapToObj(index -> executor.submit(() -> {
                        assertTrue(start.await(10, TimeUnit.SECONDS));
                        return limiter.tryAcquire("192.0.2." + (index + 1), "capacity" + index + "@example.com");
                    })).toList();
            start.countDown();
            int admitted = 0;
            for (var task : tasks) if (task.get(60, TimeUnit.SECONDS)) admitted++;
            assertEquals(2, admitted);
        }
        assertEquals(4, jdbc.queryForObject("SELECT count(*) FROM password_reset_attempt_buckets", Integer.class));
    }

    @Test
    void blockDurationStartsAfterWaitingForBucketLock() throws Exception {
        Instant initial = Instant.parse("2026-01-01T00:00:00Z");
        AtomicReference<Instant> current = new AtomicReference<>(initial);
        AtomicInteger clockCalls = new AtomicInteger();
        CountDownLatch ipLocked = new CountDownLatch(1);
        Clock advancingClock = mock(Clock.class);
        when(advancingClock.instant()).thenAnswer(invocation -> {
            if (clockCalls.incrementAndGet() == 3) ipLocked.countDown();
            return current.get();
        });
        LoginRateLimitProperties config = configuredProperties();
        config.setResetMaxFailures(1);
        config.setBaseBlock(Duration.ofMinutes(1));
        PostgresPasswordResetRateLimiter limiter = new PostgresPasswordResetRateLimiter(
                jdbc, transactionManager, config, advancingClock, SECRET);
        String ipHash = hash("reset-ip:192.0.2.77");
        String accountHash = hash("reset-account:wait@example.com");
        for (String key : new String[]{ipHash, accountHash}) {
            jdbc.update("""
                    INSERT INTO password_reset_attempt_buckets
                        (key_hash, failure_count, window_started_at, blocked_until, block_level, last_requested_at)
                    VALUES (?, 0, ?, NULL, 0, ?)
                    """, key, Timestamp.from(initial), Timestamp.from(initial));
        }
        CountDownLatch accountLocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var holder = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT key_hash FROM password_reset_attempt_buckets WHERE key_hash=? FOR UPDATE",
                        String.class, accountHash);
                accountLocked.countDown();
                try {
                    if (!release.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("Lock release timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }));
            try {
                assertTrue(accountLocked.await(10, TimeUnit.SECONDS));
                var admission = executor.submit(() -> limiter.tryAcquire("192.0.2.77", "wait@example.com"));
                assertTrue(ipLocked.await(10, TimeUnit.SECONDS));
                Instant afterWait = initial.plus(Duration.ofMinutes(5));
                current.set(afterWait);
                release.countDown();
                assertTrue(admission.get(20, TimeUnit.SECONDS));
                assertEquals(afterWait.plus(Duration.ofMinutes(1)),
                        jdbc.queryForObject("SELECT blocked_until FROM password_reset_attempt_buckets WHERE key_hash=?",
                                Timestamp.class, accountHash).toInstant());
            } finally {
                release.countDown();
            }
            holder.get(20, TimeUnit.SECONDS);
        }
    }

    @Test
    void unrelatedAccountBucketsProceedWithoutTheFormerGlobalLock() throws Exception {
        PostgresPasswordResetRateLimiter limiter = limiter(configuredProperties());
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        try {
            var holder = executor.submit(() -> transactions.executeWithoutResult(status -> {
                jdbc.execute("SELECT pg_advisory_xact_lock(" + PREVIOUS_GLOBAL_LOCK_KEY + ")");
                lockAcquired.countDown();
                try {
                    if (!releaseLock.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Timed out waiting to release test advisory lock");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while holding test advisory lock", exception);
                }
            }));
            assertTrue(lockAcquired.await(10, TimeUnit.SECONDS));
            var unrelated = executor.submit(() -> {
                limiter.recordRequest("192.0.2.200", "independent@example.com");
                return true;
            });
            assertTrue(unrelated.get(3, TimeUnit.SECONDS));
            releaseLock.countDown();
            holder.get(10, TimeUnit.SECONDS);
        } finally {
            releaseLock.countDown();
            executor.shutdownNow();
        }
    }

    private LoginRateLimitProperties configuredProperties() {
        LoginRateLimitProperties configured = new LoginRateLimitProperties();
        configured.setResetMaxFailures(1000);
        configured.setResetIpMaxFailures(1000);
        configured.setResetMaxTrackedKeys(10_000);
        configured.setWindow(Duration.ofMinutes(5));
        configured.setBaseBlock(Duration.ofSeconds(1));
        configured.setMaxBlock(Duration.ofMinutes(1));
        return configured;
    }

    private PostgresPasswordResetRateLimiter limiter(LoginRateLimitProperties configured) {
        return new PostgresPasswordResetRateLimiter(jdbc, transactionManager, configured, clock, SECRET);
    }

    private String hash(String input) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
    }
}
