package com.workmark.leave.scheduler;

import com.workmark.common.entity.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

/**
 * Per-tenant lease, scan cursor and bounded retry state. Rows are mutated with native statements by the
 * claim service; this mapping exists for schema validation and operator read models.
 */
@Entity
@Table(name = "leave_accrual_tenant_claims")
public class LeaveAccrualTenantClaim extends AuditedEntity {
    @Id
    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Column(name = "lease_run_id")
    private UUID leaseRunId;

    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "cursor_mode", length = 16)
    private LeaveAccrualProcessingMode cursorMode;

    @Column(name = "cursor_employee_id")
    private UUID cursorEmployeeId;

    @Column(name = "last_run_started_at")
    private Instant lastRunStartedAt;

    @Column(name = "last_pass_completed_at")
    private Instant lastPassCompletedAt;

    @Column(name = "next_eligible_at")
    private Instant nextEligibleAt;

    @Column(name = "consecutive_failures", nullable = false)
    private int consecutiveFailures;

    @Column(nullable = false)
    private boolean halted;

    @Enumerated(EnumType.STRING)
    @Column(name = "last_failure_class", length = 40)
    private LeaveAccrualFailureClass lastFailureClass;

    @Column(name = "last_failure_detail", length = 1000)
    private String lastFailureDetail;

    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    protected LeaveAccrualTenantClaim() {}

    public UUID getCompanyId() { return companyId; }
    public UUID getLeaseRunId() { return leaseRunId; }
    public Instant getLeaseExpiresAt() { return leaseExpiresAt; }
    public LeaveAccrualProcessingMode getCursorMode() { return cursorMode; }
    public UUID getCursorEmployeeId() { return cursorEmployeeId; }
    public Instant getLastRunStartedAt() { return lastRunStartedAt; }
    public Instant getLastPassCompletedAt() { return lastPassCompletedAt; }
    public Instant getNextEligibleAt() { return nextEligibleAt; }
    public int getConsecutiveFailures() { return consecutiveFailures; }
    public boolean isHalted() { return halted; }
    public LeaveAccrualFailureClass getLastFailureClass() { return lastFailureClass; }
    public String getLastFailureDetail() { return lastFailureDetail; }
}
