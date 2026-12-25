package com.workmark.leave.scheduler;

import com.workmark.common.entity.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "leave_accrual_scheduler_runs")
public class LeaveAccrualSchedulerRun extends AuditedEntity {
    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "processing_mode", nullable = false, length = 16, updatable = false)
    private LeaveAccrualProcessingMode processingMode;

    @Column(name = "node_id", nullable = false, length = 100, updatable = false)
    private String nodeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private LeaveAccrualRunStatus status;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "tenants_claimed", nullable = false)
    private int tenantsClaimed;
    @Column(name = "tenants_failed", nullable = false)
    private int tenantsFailed;
    @Column(name = "employees_evaluated", nullable = false)
    private int employeesEvaluated;
    @Column(name = "eligible_employees", nullable = false)
    private int eligibleEmployees;
    @Column(name = "skipped_employees", nullable = false)
    private int skippedEmployees;
    @Column(name = "pending_reconciliation", nullable = false)
    private int pendingReconciliation;
    @Column(name = "due_periods_discovered", nullable = false)
    private int duePeriodsDiscovered;
    @Column(name = "catch_up_periods", nullable = false)
    private int catchUpPeriods;
    @Column(name = "proposed_credits", nullable = false)
    private int proposedCredits;
    @Column(name = "posted_operations", nullable = false)
    private int postedOperations;
    @Column(name = "duplicates_prevented", nullable = false)
    private int duplicatesPrevented;
    @Column(name = "flagged_items", nullable = false)
    private int flaggedItems;
    @Column(name = "failed_items", nullable = false)
    private int failedItems;
    @Column(name = "retry_attempts", nullable = false)
    private int retryAttempts;
    @Column(name = "unsupported_policies", nullable = false)
    private int unsupportedPolicies;
    @Column(name = "backlog_tenants", nullable = false)
    private int backlogTenants;
    @Column(name = "failure_summary", length = 1000)
    private String failureSummary;

    protected LeaveAccrualSchedulerRun() {}

    public LeaveAccrualSchedulerRun(LeaveAccrualProcessingMode processingMode, String nodeId, Instant startedAt) {
        this.id = UUID.randomUUID();
        this.processingMode = processingMode;
        this.nodeId = nodeId;
        this.status = LeaveAccrualRunStatus.RUNNING;
        this.startedAt = startedAt;
    }

    public void complete(LeaveAccrualRunCounters counters, Instant finishedAt, String failureSummary) {
        this.tenantsClaimed = counters.tenantsClaimed();
        this.tenantsFailed = counters.tenantsFailed();
        this.employeesEvaluated = counters.employeesEvaluated();
        this.eligibleEmployees = counters.eligibleEmployees();
        this.skippedEmployees = counters.skippedEmployees();
        this.pendingReconciliation = counters.pendingReconciliation();
        this.duePeriodsDiscovered = counters.duePeriodsDiscovered();
        this.catchUpPeriods = counters.catchUpPeriods();
        this.proposedCredits = counters.proposedCredits();
        this.postedOperations = counters.postedOperations();
        this.duplicatesPrevented = counters.duplicatesPrevented();
        this.flaggedItems = counters.flaggedItems();
        this.failedItems = counters.failedItems();
        this.retryAttempts = counters.retryAttempts();
        this.unsupportedPolicies = counters.unsupportedPolicies();
        this.backlogTenants = counters.backlogTenants();
        this.failureSummary = failureSummary;
        this.status = failureSummary == null ? LeaveAccrualRunStatus.COMPLETED : LeaveAccrualRunStatus.FAILED;
        this.finishedAt = finishedAt;
    }

    public UUID getId() { return id; }
    public LeaveAccrualProcessingMode getProcessingMode() { return processingMode; }
    public String getNodeId() { return nodeId; }
    public LeaveAccrualRunStatus getStatus() { return status; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public int getTenantsClaimed() { return tenantsClaimed; }
    public int getTenantsFailed() { return tenantsFailed; }
    public int getEmployeesEvaluated() { return employeesEvaluated; }
    public int getEligibleEmployees() { return eligibleEmployees; }
    public int getSkippedEmployees() { return skippedEmployees; }
    public int getPendingReconciliation() { return pendingReconciliation; }
    public int getDuePeriodsDiscovered() { return duePeriodsDiscovered; }
    public int getCatchUpPeriods() { return catchUpPeriods; }
    public int getProposedCredits() { return proposedCredits; }
    public int getPostedOperations() { return postedOperations; }
    public int getDuplicatesPrevented() { return duplicatesPrevented; }
    public int getFlaggedItems() { return flaggedItems; }
    public int getFailedItems() { return failedItems; }
    public int getRetryAttempts() { return retryAttempts; }
    public int getUnsupportedPolicies() { return unsupportedPolicies; }
    public int getBacklogTenants() { return backlogTenants; }
    public String getFailureSummary() { return failureSummary; }
}
