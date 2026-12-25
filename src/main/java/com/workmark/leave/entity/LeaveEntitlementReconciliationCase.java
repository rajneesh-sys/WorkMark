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
@Table(name = "leave_entitlement_reconciliation_cases")
public class LeaveEntitlementReconciliationCase extends AuditedEntity {
    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "leave_type", nullable = false, length = 20, updatable = false)
    private LeaveType leaveType;

    @Column(name = "assessment_fingerprint", nullable = false, length = 64, updatable = false)
    private String assessmentFingerprint;

    @Column(name = "request_reason", nullable = false, length = 1000, updatable = false)
    private String requestReason;

    @Column(name = "evidence_reference", nullable = false, length = 1000, updatable = false)
    private String evidenceReference;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private UUID requestedBy;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private LeaveReconciliationCaseStatus status;

    @Column(name = "reviewed_by")
    private UUID reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "review_reason", length = 1000)
    private String reviewReason;

    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    protected LeaveEntitlementReconciliationCase() {}

    public LeaveEntitlementReconciliationCase(UUID companyId, UUID employeeId, LeaveType leaveType,
                                              String assessmentFingerprint, String evidenceReference,
                                              String requestReason,
                                              UUID requestedBy, Instant requestedAt) {
        this.id = UUID.randomUUID();
        this.companyId = companyId;
        this.employeeId = employeeId;
        this.leaveType = leaveType;
        this.assessmentFingerprint = assessmentFingerprint;
        this.evidenceReference = evidenceReference;
        this.requestReason = requestReason;
        this.requestedBy = requestedBy;
        this.requestedAt = requestedAt;
        this.status = LeaveReconciliationCaseStatus.PENDING_REVIEW;
    }

    public void approve(UUID reviewerId, Instant reviewedAt, String reason) {
        if (status != LeaveReconciliationCaseStatus.PENDING_REVIEW) {
            throw new IllegalStateException("Only a pending reconciliation case can be approved");
        }
        if (requestedBy.equals(reviewerId)) {
            throw new IllegalArgumentException("The requester cannot approve their own reconciliation case");
        }
        complete(LeaveReconciliationCaseStatus.APPROVED, reviewerId, reviewedAt, reason);
    }

    public void markStale(UUID reviewerId, Instant reviewedAt) {
        if (status != LeaveReconciliationCaseStatus.PENDING_REVIEW) {
            throw new IllegalStateException("Only a pending reconciliation case can be marked stale");
        }
        complete(LeaveReconciliationCaseStatus.STALE, reviewerId, reviewedAt,
                "Employee, policy, or ledger state changed after the assessment");
    }

    private void complete(LeaveReconciliationCaseStatus result, UUID reviewerId,
                          Instant reviewedAt, String reason) {
        this.status = result;
        this.reviewedBy = reviewerId;
        this.reviewedAt = reviewedAt;
        this.reviewReason = reason;
    }

    public UUID getId() { return id; }
    public UUID getCompanyId() { return companyId; }
    public UUID getEmployeeId() { return employeeId; }
    public LeaveType getLeaveType() { return leaveType; }
    public String getAssessmentFingerprint() { return assessmentFingerprint; }
    public String getEvidenceReference() { return evidenceReference; }
    public String getRequestReason() { return requestReason; }
    public UUID getRequestedBy() { return requestedBy; }
    public Instant getRequestedAt() { return requestedAt; }
    public LeaveReconciliationCaseStatus getStatus() { return status; }
    public UUID getReviewedBy() { return reviewedBy; }
    public Instant getReviewedAt() { return reviewedAt; }
    public String getReviewReason() { return reviewReason; }
    public long getRowVersion() { return rowVersion; }
}
