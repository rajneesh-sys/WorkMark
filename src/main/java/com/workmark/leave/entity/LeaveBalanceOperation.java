package com.workmark.leave.entity;

import com.workmark.common.entity.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Immutable
@Table(name = "leave_balance_operations")
public class LeaveBalanceOperation extends AuditedEntity {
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
    @Column(name = "operation_type", nullable = false, length = 32, updatable = false)
    private LeaveBalanceOperationType operationType;

    @Enumerated(EnumType.STRING)
    @Column(name = "entitlement_source", nullable = false, length = 40, updatable = false)
    private LeaveEntitlementSource entitlementSource;

    @Column(name = "idempotency_key", nullable = false, length = 200, updatable = false)
    private String idempotencyKey;

    @Column(name = "policy_version_id", updatable = false)
    private UUID policyVersionId;

    @Column(name = "policy_year_start", updatable = false)
    private LocalDate policyYearStart;

    @Column(name = "accrual_period_start", updatable = false)
    private LocalDate accrualPeriodStart;

    @Column(name = "accrual_period_end", updatable = false)
    private LocalDate accrualPeriodEnd;

    @Column(name = "entitlement_delta_days", nullable = false, precision = 8, scale = 2, updatable = false)
    private BigDecimal entitlementDeltaDays;

    @Column(name = "requested_delta_days", nullable = false, precision = 8, scale = 2, updatable = false)
    private BigDecimal requestedDeltaDays;

    @Column(name = "posted_delta_days", nullable = false, precision = 8, scale = 2, updatable = false)
    private BigDecimal postedDeltaDays;

    @Column(name = "related_entry_id", updatable = false)
    private UUID relatedEntryId;

    @Column(name = "actor_id", updatable = false)
    private UUID actorId;

    @Column(nullable = false, length = 1000, updatable = false)
    private String reason;

    protected LeaveBalanceOperation() {}

    public LeaveBalanceOperation(UUID companyId, UUID employeeId, LeaveType leaveType,
                                 LeaveBalanceOperationType operationType, String idempotencyKey,
                                 UUID policyVersionId, LocalDate policyYearStart, LocalDate accrualPeriodStart,
                                 LocalDate accrualPeriodEnd, BigDecimal entitlementDeltaDays,
                                 BigDecimal requestedDeltaDays, BigDecimal postedDeltaDays,
                                 UUID relatedEntryId, UUID actorId, String reason) {
        this.id = UUID.randomUUID();
        this.companyId = companyId;
        this.employeeId = employeeId;
        this.leaveType = leaveType;
        this.operationType = operationType;
        this.entitlementSource = sourceFor(operationType);
        this.idempotencyKey = idempotencyKey;
        this.policyVersionId = policyVersionId;
        this.policyYearStart = policyYearStart;
        this.accrualPeriodStart = accrualPeriodStart;
        this.accrualPeriodEnd = accrualPeriodEnd;
        this.entitlementDeltaDays = entitlementDeltaDays;
        this.requestedDeltaDays = requestedDeltaDays;
        this.postedDeltaDays = postedDeltaDays;
        this.relatedEntryId = relatedEntryId;
        this.actorId = actorId;
        this.reason = reason;
    }

    public UUID getId() { return id; }
    public UUID getCompanyId() { return companyId; }
    public UUID getEmployeeId() { return employeeId; }
    public LeaveType getLeaveType() { return leaveType; }
    public LeaveBalanceOperationType getOperationType() { return operationType; }
    public LeaveEntitlementSource getEntitlementSource() { return entitlementSource; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public UUID getPolicyVersionId() { return policyVersionId; }
    public LocalDate getPolicyYearStart() { return policyYearStart; }
    public LocalDate getAccrualPeriodStart() { return accrualPeriodStart; }
    public LocalDate getAccrualPeriodEnd() { return accrualPeriodEnd; }
    public BigDecimal getEntitlementDeltaDays() { return entitlementDeltaDays; }
    public BigDecimal getRequestedDeltaDays() { return requestedDeltaDays; }
    public BigDecimal getPostedDeltaDays() { return postedDeltaDays; }
    public UUID getRelatedEntryId() { return relatedEntryId; }
    public UUID getActorId() { return actorId; }
    public String getReason() { return reason; }

    private static LeaveEntitlementSource sourceFor(LeaveBalanceOperationType operationType) {
        return switch (operationType) {
            case INITIAL_ALLOCATION -> LeaveEntitlementSource.UPFRONT_ALLOCATION;
            case PERIODIC_ACCRUAL -> LeaveEntitlementSource.PERIODIC_ACCRUAL;
            case CARRY_FORWARD -> LeaveEntitlementSource.CARRY_FORWARD;
            case MANUAL_ADJUSTMENT -> LeaveEntitlementSource.VERIFIED_MANUAL_CREDIT;
            case POLICY_ADJUSTMENT, ELIGIBILITY_ADJUSTMENT ->
                    LeaveEntitlementSource.AUTHORIZED_RECONCILIATION_ADJUSTMENT;
            case EXPIRY -> LeaveEntitlementSource.EXPIRY;
            case CONSUMPTION -> LeaveEntitlementSource.CONSUMPTION;
            case RESTORATION -> LeaveEntitlementSource.RESTORATION;
            case REVERSAL -> LeaveEntitlementSource.REVERSAL;
        };
    }
}
