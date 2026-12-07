package com.workmark.auth.service;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

@Service
@Profile({"dev", "test"})
public class InMemoryPasswordResetRateLimiter implements PasswordResetRateLimiter {
    private final LoginRateLimitProperties properties;
    private final Clock clock;
    private final Map<String, Bucket> buckets = new HashMap<>();
    private Instant nextCleanup = Instant.EPOCH;

    public InMemoryPasswordResetRateLimiter(LoginRateLimitProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        properties.validate();
    }

    @Override
    public synchronized boolean tryAcquire(String remoteAddress, String email) {
        if (!isAllowed(remoteAddress, email)) return false;
        recordRequest(remoteAddress, email);
        return true;
    }

    @Override
    public synchronized boolean tryAcquireConfirmation(String remoteAddress) {
        Instant now = clock.instant();
        if (!now.isBefore(nextCleanup)) {
            removeExpired(now);
            nextCleanup = now.plus(java.time.Duration.ofMinutes(1));
        }
        String key = fingerprint("reset-confirm-ip:" + (remoteAddress == null ? "unknown" : remoteAddress));
        if ((!buckets.containsKey(key) && buckets.size() >= properties.getResetMaxTrackedKeys())
                || blocked(key, now)) return false;
        record(key, properties.getResetIpMaxFailures(), now);
        return true;
    }

    @Override
    public synchronized boolean tryAcquireRequestIp(String remoteAddress) {
        cleanupExpired();
        Instant now = clock.instant();
        String key = ipKey(remoteAddress);
        if ((!buckets.containsKey(key) && buckets.size() >= properties.getResetMaxTrackedKeys())
                || blocked(key, now)) return false;
        record(key, properties.getResetIpMaxFailures(), now);
        return true;
    }

    @Override
    public synchronized boolean tryAcquireAccount(String email) {
        Instant now = clock.instant();
        String key = accountKey(email);
        if ((!buckets.containsKey(key) && buckets.size() >= properties.getResetMaxTrackedKeys())
                || blocked(key, now)) return false;
        record(key, properties.getResetMaxFailures(), now);
        return true;
    }

    @Override
    public synchronized void cleanupExpired() {
        Instant now = clock.instant();
        if (!now.isBefore(nextCleanup)) {
            removeExpired(now);
            nextCleanup = now.plus(java.time.Duration.ofMinutes(1));
        }
    }

    @Override
    public synchronized boolean isAllowed(String remoteAddress, String email) {
        Instant now = clock.instant();
        if (!now.isBefore(nextCleanup)) {
            removeExpired(now);
            nextCleanup = now.plus(java.time.Duration.ofMinutes(1));
        }
        String ipKey = ipKey(remoteAddress);
        String accountKey = accountKey(email);
        int newKeys = (buckets.containsKey(ipKey) ? 0 : 1)
                + (buckets.containsKey(accountKey) ? 0 : 1);
        if (buckets.size() + newKeys > properties.getResetMaxTrackedKeys()) {
            return false;
        }
        return !blocked(ipKey(remoteAddress), now) && !blocked(accountKey(email), now);
    }

    @Override
    public synchronized void recordRequest(String remoteAddress, String email) {
        Instant now = clock.instant();
        if (!now.isBefore(nextCleanup)) {
            removeExpired(now);
            nextCleanup = now.plus(java.time.Duration.ofMinutes(1));
        }
        record(ipKey(remoteAddress), properties.getResetIpMaxFailures(), now);
        record(accountKey(email), properties.getResetMaxFailures(), now);
    }

    @Override
    public synchronized void recordSuccess(String email) {
        buckets.remove(accountKey(email));
    }

    private void record(String key, int threshold, Instant now) {
        if (!buckets.containsKey(key) && buckets.size() >= properties.getResetMaxTrackedKeys()) {
            return;
        }
        Bucket bucket = buckets.computeIfAbsent(key, ignored -> new Bucket());
        if (bucket.blockedUntil != null && now.isBefore(bucket.blockedUntil)) return;
        if (bucket.blockedUntil != null) bucket.blockedUntil = null;
        if (!now.isBefore(bucket.windowStartedAt.plus(properties.getWindow()))) {
            bucket.failures = 0;
            bucket.windowStartedAt = now;
        }
        bucket.failures++;
        bucket.lastTouched = now;
        if (bucket.failures >= threshold) {
            bucket.blockedUntil = now.plus(blockDuration(bucket.blockLevel));
            bucket.blockLevel++;
            bucket.failures = 0;
            bucket.windowStartedAt = now;
        }
    }

    private java.time.Duration blockDuration(int level) {
        long multiplier = 1L << Math.min(level, 30);
        try {
            java.time.Duration duration = properties.getBaseBlock().multipliedBy(multiplier);
            return duration.compareTo(properties.getMaxBlock()) > 0
                    ? properties.getMaxBlock() : duration;
        } catch (ArithmeticException exception) {
            return properties.getMaxBlock();
        }
    }

    private boolean blocked(String key, Instant now) {
        Bucket bucket = buckets.get(key);
        if (bucket == null) return false;
        if (bucket.blockedUntil != null && now.isBefore(bucket.blockedUntil)) return true;
        if (bucket.blockedUntil != null) bucket.blockedUntil = null;
        return false;
    }

    private void removeExpired(Instant now) {
        java.util.Iterator<Map.Entry<String, Bucket>> iterator = buckets.entrySet().iterator();
        while (iterator.hasNext()) {
            Bucket bucket = iterator.next().getValue();
            if (bucket.blockedUntil != null && now.isBefore(bucket.blockedUntil)) continue;
            if (bucket.lastTouched.plus(properties.getWindow().plus(properties.getMaxBlock())).isBefore(now)) {
                iterator.remove();
            }
        }
    }

    private String ipKey(String address) {
        return fingerprint("reset-ip:" + (address == null ? "unknown" : address));
    }

    private String accountKey(String email) {
        String normalized = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        return fingerprint("reset-account:" + normalized);
    }

    private String fingerprint(String value) {
        try {
            return java.util.HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static final class Bucket {
        private int failures;
        private int blockLevel;
        private Instant blockedUntil;
        private Instant windowStartedAt = Instant.EPOCH;
        private Instant lastTouched = Instant.EPOCH;
    }
}
