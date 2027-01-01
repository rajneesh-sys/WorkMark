package com.workmark.leave.scheduler;

public enum LeaveAccrualFailureClass {
    RETRYABLE_INFRASTRUCTURE(true),
    PERMANENT_CONFIGURATION(false),
    ELIGIBILITY(false),
    AMBIGUOUS_HISTORY(false),
    CONCURRENCY_CONFLICT(true),
    UNSUPPORTED_POLICY(false);

    private final boolean retryable;

    LeaveAccrualFailureClass(boolean retryable) {
        this.retryable = retryable;
    }

    public boolean isRetryable() {
        return retryable;
    }
}
