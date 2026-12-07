package com.workmark.auth.service;

public interface PasswordResetRateLimiter {
    boolean tryAcquire(String remoteAddress, String email);
    boolean tryAcquireRequestIp(String remoteAddress);
    boolean tryAcquireAccount(String email);
    void cleanupExpired();
    boolean tryAcquireConfirmation(String remoteAddress);
    boolean isAllowed(String remoteAddress, String email);
    void recordRequest(String remoteAddress, String email);
    void recordSuccess(String email);
}
