package com.workmark.leave.scheduler;

import com.workmark.common.entity.AuditedEntity;
import com.workmark.leave.entity.LeaveType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "leave_accrual_run_items")
public class LeaveAccrualRunItem extends AuditedEntity {
    @Id
    private UUID id;

    @Column(name = "run_id", nullable = false, updatable = false)
    private UUID runId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Column(name = "employee_id", updatable = false)
    private UUID employeeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "leave_type", length = 20, updatable = false)
    private LeaveType leaveType;

    @Column(name = "policy_version_id", updatable = false)
    private UUID policyVersionId;

    @Column(name = "policy_year_start", updatable = false)
    private LocalDate policyYearStart;

    @Column(name = "accrual_period_start", updatable = false)
    private LocalDate accrualPeriodStart;

    @Column(name = "accrual_period_end", updatable = false)
    private LocalDate accrualPeriodEnd;

    @Column(name = "effective_date", updatable = false)
    private LocalDate effectiveDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "processing_mode", nullable = false, length = 16, updatable = false)
    private LeaveAccrualProcessingMode processingMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 24, updatable = false)
    private LeaveAccrualItemEventType eventType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24, updatable = false)
    private LeaveAccrualItemOutcome outcome;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason_code", length = 64, updatable = false)
    private LeaveAccrualReasonCode reasonCode;

    @Column(length = 1000, updatable = false)
    private String detail;

    @Column(name = "proposed_delta_days", precision = 8, scale = 2, updatable = false)
    private BigDecimal proposedDeltaDays;

    @Column(name = "posted_delta_days", precision = 8, scale = 2, updatable = false)
    private BigDecimal postedDeltaDays;

    @Column(name = "capped_days", precision = 8, scale = 2, updatable = false)
    private BigDecimal cappedDays;

    @Column(name = "ledger_operation_id", updatable = false)
    private UUID ledgerOperationId;

    protected LeaveAccrualRunItem() {}

    public LeaveAccrualRunItem(UUID runId, UUID companyId, UUID employeeId, LeaveType leaveType,
                               UUID policyVersionId, LocalDate policyYearStart, LocalDate accrualPeriodStart,
                               LocalDate accrualPeriodEnd, LocalDate effectiveDate,
                               LeaveAccrualProcessingMode processingMode, LeaveAccrualItemEventType eventType,
                               LeaveAccrualItemOutcome outcome, LeaveAccrualReasonCode reasonCode, String detail,
                               BigDecimal proposedDeltaDays, BigDecimal postedDeltaDays, BigDecimal cappedDays,
                               UUID ledgerOperationId) {
        this.id = UUID.randomUUID();
        this.runId = runId;
        this.companyId = companyId;
        this.employeeId = employeeId;
        this.leaveType = leaveType;
        this.policyVersionId = policyVersionId;
        this.policyYearStart = policyYearStart;
        this.accrualPeriodStart = accrualPeriodStart;
        this.accrualPeriodEnd = accrualPeriodEnd;
        this.effectiveDate = effectiveDate;
        this.processingMode = processingMode;
        this.eventType = eventType;
        this.outcome = outcome;
        this.reasonCode = reasonCode;
        this.detail = detail == null ? null : detail.length() > 1000 ? detail.substring(0, 1000) : detail;
        this.proposedDeltaDays = proposedDeltaDays;
        this.postedDeltaDays = postedDeltaDays;
        this.cappedDays = cappedDays;
        this.ledgerOperationId = ledgerOperationId;
    }

    public UUID getId() { return id; }
    public UUID getRunId() { return runId; }
    public UUID getCompanyId() { return companyId; }
    public UUID getEmployeeId() { return employeeId; }
    public LeaveType getLeaveType() { return leaveType; }
    public UUID getPolicyVersionId() { return policyVersionId; }
    public LocalDate getPolicyYearStart() { return policyYearStart; }
    public LocalDate getAccrualPeriodStart() { return accrualPeriodStart; }
    public LocalDate getAccrualPeriodEnd() { return accrualPeriodEnd; }
    public LocalDate getEffectiveDate() { return effectiveDate; }
    public LeaveAccrualProcessingMode getProcessingMode() { return processingMode; }
    public LeaveAccrualItemEventType getEventType() { return eventType; }
    public LeaveAccrualItemOutcome getOutcome() { return outcome; }
    public LeaveAccrualReasonCode getReasonCode() { return reasonCode; }
    public String getDetail() { return detail; }
    public BigDecimal getProposedDeltaDays() { return proposedDeltaDays; }
    public BigDecimal getPostedDeltaDays() { return postedDeltaDays; }
    public BigDecimal getCappedDays() { return cappedDays; }
    public UUID getLedgerOperationId() { return ledgerOperationId; }
}
