package com.workmark.leave.scheduler;

import java.util.concurrent.atomic.AtomicInteger;

/** Thread-safe per-run counters; they are copied into the run row when the run finishes. */
public final class LeaveAccrualRunCounters {
    private final AtomicInteger tenantsClaimed = new AtomicInteger();
    private final AtomicInteger tenantsFailed = new AtomicInteger();
    private final AtomicInteger employeesEvaluated = new AtomicInteger();
    private final AtomicInteger eligibleEmployees = new AtomicInteger();
    private final AtomicInteger skippedEmployees = new AtomicInteger();
    private final AtomicInteger pendingReconciliation = new AtomicInteger();
    private final AtomicInteger duePeriodsDiscovered = new AtomicInteger();
    private final AtomicInteger catchUpPeriods = new AtomicInteger();
    private final AtomicInteger proposedCredits = new AtomicInteger();
    private final AtomicInteger postedOperations = new AtomicInteger();
    private final AtomicInteger duplicatesPrevented = new AtomicInteger();
    private final AtomicInteger flaggedItems = new AtomicInteger();
    private final AtomicInteger failedItems = new AtomicInteger();
    private final AtomicInteger retryAttempts = new AtomicInteger();
    private final AtomicInteger unsupportedPolicies = new AtomicInteger();
    private final AtomicInteger backlogTenants = new AtomicInteger();

    public void tenantClaimed() { tenantsClaimed.incrementAndGet(); }
    public void tenantFailed() { tenantsFailed.incrementAndGet(); }
    public void employeeEvaluated() { employeesEvaluated.incrementAndGet(); }
    public void eligibleEmployee() { eligibleEmployees.incrementAndGet(); }
    public void skippedEmployee() { skippedEmployees.incrementAndGet(); }
    public void incrementPendingReconciliation() { pendingReconciliation.incrementAndGet(); }
    public void duePeriodDiscovered() { duePeriodsDiscovered.incrementAndGet(); }
    public void catchUpPeriod() { catchUpPeriods.incrementAndGet(); }
    public void proposedCredit() { proposedCredits.incrementAndGet(); }
    public void postedOperation() { postedOperations.incrementAndGet(); }
    public void duplicatePrevented() { duplicatesPrevented.incrementAndGet(); }
    public void flaggedItem() { flaggedItems.incrementAndGet(); }
    public void failedItem() { failedItems.incrementAndGet(); }
    public void retryAttempt() { retryAttempts.incrementAndGet(); }
    public void unsupportedPolicy() { unsupportedPolicies.incrementAndGet(); }
    public void backlogTenant() { backlogTenants.incrementAndGet(); }
    public void setBacklogTenants(int count) { backlogTenants.set(count); }

    public int tenantsClaimed() { return tenantsClaimed.get(); }
    public int tenantsFailed() { return tenantsFailed.get(); }
    public int employeesEvaluated() { return employeesEvaluated.get(); }
    public int eligibleEmployees() { return eligibleEmployees.get(); }
    public int skippedEmployees() { return skippedEmployees.get(); }
    public int pendingReconciliation() { return pendingReconciliation.get(); }
    public int duePeriodsDiscovered() { return duePeriodsDiscovered.get(); }
    public int catchUpPeriods() { return catchUpPeriods.get(); }
    public int proposedCredits() { return proposedCredits.get(); }
    public int postedOperations() { return postedOperations.get(); }
    public int duplicatesPrevented() { return duplicatesPrevented.get(); }
    public int flaggedItems() { return flaggedItems.get(); }
    public int failedItems() { return failedItems.get(); }
    public int retryAttempts() { return retryAttempts.get(); }
    public int unsupportedPolicies() { return unsupportedPolicies.get(); }
    public int backlogTenants() { return backlogTenants.get(); }
}
