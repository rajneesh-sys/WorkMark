package com.workmark.auth.service;

import com.workmark.common.exception.ApiException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Gauge;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class PasswordResetRequestQueue {
    private static final Logger log = LoggerFactory.getLogger(PasswordResetRequestQueue.class);
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final PostgresAccountTokenOutbox encryption;
    private final ObjectProvider<AuthService> auth;
    private final PasswordResetRateLimiter limiter;
    private final MeterRegistry meters;
    private final Clock clock;
    private final int capacity;
    private final int batchSize;
    private final int maxAttempts;
    private final Duration expiry;
    private final Duration retention;
    private final Duration processingLease;
    private final Duration baseRetryDelay;
    private final Duration maxRetryDelay;
    private final SecureRandom random = new SecureRandom();

    public PasswordResetRequestQueue(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                                     PostgresAccountTokenOutbox encryption, ObjectProvider<AuthService> auth,
                                     PasswordResetRateLimiter limiter,
                                     MeterRegistry meters, Clock clock,
                                     @Value("${app.auth.password-reset-requests.capacity:10000}") int capacity,
                                     @Value("${app.auth.password-reset-requests.batch-size:20}") int batchSize,
                                     @Value("${app.auth.password-reset-requests.max-attempts:8}") int maxAttempts,
                                     @Value("${app.auth.password-reset-requests.expiry:PT15M}") Duration expiry,
                                     @Value("${app.auth.password-reset-requests.retention:PT720H}") Duration retention,
                                     @Value("${app.auth.password-reset-requests.processing-lease:PT2M}") Duration processingLease,
                                     @Value("${app.auth.password-reset-requests.base-retry-delay:PT5S}") Duration baseRetryDelay,
                                     @Value("${app.auth.password-reset-requests.max-retry-delay:PT1H}") Duration maxRetryDelay) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.encryption = encryption;
        this.auth = auth;
        this.limiter = limiter;
        this.meters = meters;
        this.clock = clock;
        this.capacity = capacity;
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
        this.expiry = expiry;
        this.retention = retention;
        this.processingLease = processingLease;
        this.baseRetryDelay = baseRetryDelay;
        this.maxRetryDelay = maxRetryDelay;
    }

    @PostConstruct
    void validateConfiguration() {
        if (capacity < 1 || batchSize < 1 || maxAttempts < 1 || !positive(expiry)
                || !positive(retention) || !positive(processingLease)
                || !positive(baseRetryDelay) || !positive(maxRetryDelay)
                || maxRetryDelay.compareTo(baseRetryDelay) < 0) {
            throw new IllegalStateException("Password reset request queue configuration is invalid");
        }
        Gauge.builder("workmark.password_reset_requests.pending", this, queue -> queue.pendingCount())
                .register(meters);
    }

    public void enqueue(String email) {
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        byte[] ciphertext = encryption.encrypt(email, nonce);
        transactions.executeWithoutResult(status -> {
            int reserved = jdbc.update("""
                    UPDATE password_reset_request_queue_state SET pending_count = pending_count + 1
                    WHERE id = 1 AND pending_count < ?
                    """, capacity);
            if (reserved != 1) {
                meters.counter("workmark.password_reset_requests", "outcome", "capacity").increment();
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Password reset service is temporarily unavailable");
            }
            Instant now = clock.instant();
            jdbc.update("""
                    INSERT INTO password_reset_request_queue
                        (id, payload_nonce, payload_ciphertext, status, next_attempt_at, expires_at, created_at, updated_at,
                         intake_snapshot)
                    VALUES (?, ?, ?, 'PENDING', ?, ?, ?, ?, pg_current_snapshot())
                    """, UUID.randomUUID(), nonce, ciphertext, time(now), time(now.plus(expiry)), time(now), time(now));
        });
        meters.counter("workmark.password_reset_requests", "outcome", "accepted").increment();
    }

    public int processPendingBatch() {
        limiter.cleanupExpired();
        expireStale();
        int processed = 0;
        while (processed < batchSize && processOne()) processed++;
        Instant cutoff = clock.instant().minus(retention);
        jdbc.update("""
                DELETE FROM password_reset_request_queue WHERE id IN (
                    SELECT id FROM password_reset_request_queue
                    WHERE status NOT IN ('PENDING', 'PROCESSING') AND updated_at < ? ORDER BY updated_at LIMIT ?
                )
                """, time(cutoff), batchSize);
        return processed;
    }

    private boolean processOne() {
        Request request = claim();
        if (request == null) return false;
        if (request.leaseToken == null) {
            meters.counter("workmark.password_reset_requests", "outcome", "failed").increment();
            log.warn("Password reset request exhausted after an interrupted attempt; requestId={} attempt={}",
                    request.id, request.attempts);
            return true;
        }
        try {
            // Persist admission before taking company/user locks, and reuse it across retries.
            Boolean admitted = transactions.execute(status -> {
                List<AdmissionPayload> rows = jdbc.query("""
                        SELECT payload_nonce, payload_ciphertext, account_admitted
                        FROM password_reset_request_queue
                        WHERE id = ? AND status = 'PROCESSING' AND lease_token = ? FOR UPDATE
                        """, (rs, row) -> new AdmissionPayload(rs.getBytes("payload_nonce"),
                        rs.getBytes("payload_ciphertext"), (Boolean) rs.getObject("account_admitted")),
                        request.id, request.leaseToken);
                if (rows.isEmpty()) return null;
                AdmissionPayload payload = rows.get(0);
                if (payload.admitted != null) return payload.admitted;
                String email = encryption.decrypt(payload.ciphertext, payload.nonce, String.class);
                boolean allowed = limiter.tryAcquireAccount(email);
                jdbc.update("UPDATE password_reset_request_queue SET account_admitted=? WHERE id=?",
                        allowed, request.id);
                return allowed;
            });
            if (admitted == null) return true;
            Boolean processed = transactions.execute(status -> {
                List<Payload> rows = jdbc.query("""
                        SELECT payload_nonce, payload_ciphertext, expires_at, security_generation, intake_snapshot
                        FROM password_reset_request_queue
                        WHERE id = ? AND status = 'PROCESSING' AND lease_token = ? FOR UPDATE
                        """, (rs, row) -> new Payload(rs.getBytes("payload_nonce"),
                        rs.getBytes("payload_ciphertext"), rs.getTimestamp("expires_at").toInstant(),
                        rs.getLong("security_generation"), rs.getString("intake_snapshot")), request.id, request.leaseToken);
                if (rows.isEmpty()) return false;
                Payload payload = rows.get(0);
                if (admitted) {
                    String email = encryption.decrypt(payload.ciphertext, payload.nonce, String.class);
                    if (payload.intakeSnapshot == null) {
                        throw new IllegalStateException("Password reset request has no intake snapshot");
                    }
                    auth.getObject().issuePasswordReset(email, payload.expiresAt, payload.securityGeneration,
                            payload.intakeSnapshot);
                }
                finish(request.id, "COMPLETED", clock.instant());
                return true;
            });
            if (Boolean.TRUE.equals(processed)) {
                meters.counter("workmark.password_reset_requests", "outcome", "completed").increment();
            }
            return true;
        } catch (RuntimeException exception) {
            recordFailure(request, exception);
            return true;
        }
    }

    private record AdmissionPayload(byte[] nonce, byte[] ciphertext, Boolean admitted) {}

    private Request claim() {
        return transactions.execute(status -> {
            Instant now = clock.instant();
            List<Request> rows = jdbc.query("""
                    SELECT id, attempt_count FROM password_reset_request_queue
                    WHERE expires_at > ?
                      AND ((status = 'PENDING' AND next_attempt_at <= ?)
                           OR (status = 'PROCESSING' AND lease_until <= ?))
                    ORDER BY next_attempt_at, created_at LIMIT 1 FOR UPDATE SKIP LOCKED
                    """, (rs, row) -> new Request(rs.getObject("id", UUID.class),
                    rs.getInt("attempt_count"), null), time(now), time(now), time(now));
            if (rows.isEmpty()) return null;
            Request candidate = rows.get(0);
            if (candidate.attempts >= maxAttempts) {
                finish(candidate.id, "FAILED", now);
                return candidate;
            }
            UUID leaseToken = UUID.randomUUID();
            jdbc.update("""
                    UPDATE password_reset_request_queue
                    SET status = 'PROCESSING', attempt_count = attempt_count + 1,
                        lease_token = ?, lease_until = ?, updated_at = ?
                    WHERE id = ?
                    """, leaseToken, time(now.plus(processingLease)), time(now), candidate.id);
            return new Request(candidate.id, candidate.attempts + 1, leaseToken);
        });
    }

    private void recordFailure(Request request, RuntimeException exception) {
        boolean exhausted = request.attempts >= maxAttempts;
        Instant now = clock.instant();
        int changed = transactions.execute(status -> {
            int updated = jdbc.update("""
                    UPDATE password_reset_request_queue
                    SET status = CASE WHEN ? THEN 'FAILED' ELSE 'PENDING' END,
                        payload_nonce = CASE WHEN ? THEN NULL ELSE payload_nonce END,
                        payload_ciphertext = CASE WHEN ? THEN NULL ELSE payload_ciphertext END,
                        lease_token = NULL, lease_until = NULL,
                        next_attempt_at = ?, updated_at = ?
                    WHERE id = ? AND status = 'PROCESSING' AND lease_token = ?
                    """, exhausted, exhausted, exhausted, time(now.plus(retryDelay(request.attempts))),
                    time(now), request.id, request.leaseToken);
            if (updated == 1 && exhausted) decrementCapacity(1);
            return updated;
        });
        if (changed == 1) {
            meters.counter("workmark.password_reset_requests", "outcome", exhausted ? "failed" : "retry").increment();
            log.warn("Password reset request processing failed; requestId={} attempt={} category={} exhausted={}",
                    request.id, request.attempts, exception.getClass().getSimpleName(), exhausted);
        } else {
            log.warn("Password reset request processing failed after its lease changed; requestId={} attempt={} category={}",
                    request.id, request.attempts, exception.getClass().getSimpleName());
        }
    }

    private void expireStale() {
        Instant now = clock.instant();
        Integer expired = transactions.execute(status -> {
            Integer count = jdbc.queryForObject("""
                    WITH candidates AS (
                        SELECT id FROM password_reset_request_queue
                        WHERE expires_at <= ?
                          AND (status = 'PENDING' OR (status = 'PROCESSING' AND lease_until <= ?))
                        ORDER BY expires_at LIMIT ? FOR UPDATE SKIP LOCKED
                    ), expired AS (
                        UPDATE password_reset_request_queue q
                        SET status = 'EXPIRED', payload_nonce = NULL, payload_ciphertext = NULL,
                            lease_token = NULL, lease_until = NULL, updated_at = ?
                        FROM candidates WHERE q.id = candidates.id RETURNING q.id
                    ) SELECT count(*) FROM expired
                    """, Integer.class, time(now), time(now), batchSize, time(now));
            if (count != null && count > 0) decrementCapacity(count);
            return count;
        });
        if (expired != null && expired > 0) {
            meters.counter("workmark.password_reset_requests", "outcome", "expired").increment(expired);
        }
    }

    private void finish(UUID id, String state, Instant now) {
        int updated = jdbc.update("""
                UPDATE password_reset_request_queue
                SET status = ?, payload_nonce = NULL, payload_ciphertext = NULL,
                    lease_token = NULL, lease_until = NULL, updated_at = ?
                WHERE id = ? AND status IN ('PENDING', 'PROCESSING')
                """, state, time(now), id);
        if (updated != 1) throw new IllegalStateException("Password reset request state changed unexpectedly");
        decrementCapacity(1);
    }

    private void decrementCapacity(int count) {
        if (jdbc.update("""
                UPDATE password_reset_request_queue_state SET pending_count = pending_count - ?
                WHERE id = 1 AND pending_count >= ?
                """, count, count) != 1) {
            throw new IllegalStateException("Password reset request queue capacity is inconsistent");
        }
    }

    private long pendingCount() {
        Long count = jdbc.queryForObject(
                "SELECT pending_count FROM password_reset_request_queue_state WHERE id = 1", Long.class);
        if (count == null) throw new IllegalStateException("Password reset request queue state is missing");
        return count;
    }

    private Duration retryDelay(int attempt) {
        try {
            Duration delay = baseRetryDelay.multipliedBy(1L << Math.min(attempt - 1, 30));
            return delay.compareTo(maxRetryDelay) > 0 ? maxRetryDelay : delay;
        } catch (ArithmeticException exception) {
            return maxRetryDelay;
        }
    }

    private boolean positive(Duration duration) {
        return duration != null && !duration.isNegative() && !duration.isZero();
    }

    private Timestamp time(Instant instant) {
        return Timestamp.from(instant);
    }

    private record Request(UUID id, int attempts, UUID leaseToken) {}
    private record Payload(byte[] nonce, byte[] ciphertext, Instant expiresAt, long securityGeneration,
                           String intakeSnapshot) {}
}
