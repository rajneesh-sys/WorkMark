package com.workmark.leave.scheduler;

/**
 * Scheduler execution modes ordered from least to most privileged. The effective mode of a tenant is
 * the minimum of the configured mode, the tenant control and (for EXECUTE) the database rollout gate.
 */
public enum LeaveAccrualProcessingMode {
    DISABLED,
    DRY_RUN,
    EXECUTE;

    public static LeaveAccrualProcessingMode min(LeaveAccrualProcessingMode first,
                                                 LeaveAccrualProcessingMode second) {
        if (first == null || second == null) {
            return DISABLED;
        }
        return first.ordinal() <= second.ordinal() ? first : second;
    }

    public boolean mutates() {
        return this == EXECUTE;
    }
}
