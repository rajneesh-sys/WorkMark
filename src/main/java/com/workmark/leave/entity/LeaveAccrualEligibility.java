package com.workmark.leave.entity;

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

@Entity
@Table(name = "leave_accrual_eligibility")
public class LeaveAccrualEligibility extends AuditedEntity {
    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "leave_type", nullable = false, length = 20, updatable = false)
    private LeaveType leaveType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private LeaveAccrualEligibilityStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private LeaveAccrualEligibilitySource source;

    @Column(nullable = false, length = 1000)
    private String reason;

    @Column(name = "last_reviewed_by")
    private UUID lastReviewedBy;

    @Column(name = "last_reviewed_at")
    private Instant lastReviewedAt;

    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    protected LeaveAccrualEligibility() {}

    public LeaveAccrualEligibility(UUID companyId, UUID employeeId, LeaveType leaveType,
                                   LeaveAccrualEligibilityStatus status,
                                   LeaveAccrualEligibilitySource source, String reason) {
        this.id = UUID.randomUUID();
        this.companyId = companyId;
        this.employeeId = employeeId;
        this.leaveType = leaveType;
        this.status = status;
        this.source = source;
        this.reason = reason;
    }

    public void transition(LeaveAccrualEligibilityStatus newStatus,
                           LeaveAccrualEligibilitySource newSource, String newReason,
                           UUID reviewerId, Instant reviewedAt) {
        if (newStatus == status) {
            throw new IllegalStateException("Eligibility state is already set");
        }
        if (newStatus == LeaveAccrualEligibilityStatus.RECONCILED
                || newStatus == LeaveAccrualEligibilityStatus.EXCLUDED) {
            if (reviewerId == null || reviewedAt == null) {
                throw new IllegalArgumentException("A reviewer and review time are required");
            }
        } else if (reviewerId != null || reviewedAt != null) {
            throw new IllegalArgumentException("A pending eligibility state cannot carry review metadata");
        }
        this.status = newStatus;
        this.source = newSource;
        this.reason = newReason;
        this.lastReviewedBy = reviewerId;
        this.lastReviewedAt = reviewedAt;
    }

    public UUID getId() { return id; }
    public UUID getCompanyId() { return companyId; }
    public UUID getEmployeeId() { return employeeId; }
    public LeaveType getLeaveType() { return leaveType; }
    public LeaveAccrualEligibilityStatus getStatus() { return status; }
    public LeaveAccrualEligibilitySource getSource() { return source; }
    public String getReason() { return reason; }
    public UUID getLastReviewedBy() { return lastReviewedBy; }
    public Instant getLastReviewedAt() { return lastReviewedAt; }
    public long getRowVersion() { return rowVersion; }
}
