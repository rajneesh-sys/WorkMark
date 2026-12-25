package com.workmark.leave.entity;

import com.workmark.common.entity.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "leave_deferred_entitlements")
public class LeaveDeferredEntitlement extends AuditedEntity {
    @Id
    private UUID id;
    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;
    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;
    @Enumerated(EnumType.STRING)
    @Column(name = "leave_type", nullable = false, updatable = false)
    private LeaveType leaveType;
    @Column(name = "policy_version_id", nullable = false, updatable = false)
    private UUID policyVersionId;
    @Column(name = "policy_year_start", nullable = false, updatable = false)
    private LocalDate policyYearStart;
    @Column(name = "accrual_period_start", updatable = false)
    private LocalDate accrualPeriodStart;
    @Column(name = "accrual_period_end", updatable = false)
    private LocalDate accrualPeriodEnd;
    @Column(name = "effective_at", nullable = false, updatable = false)
    private Instant effectiveAt;
    @Column(name = "expires_at", updatable = false)
    private Instant expiresAt;
    @Column(name = "earned_amount", nullable = false, updatable = false)
    private BigDecimal earnedAmount;
    @Column(name = "remaining_amount", nullable = false)
    private BigDecimal remainingAmount;
    @Column(name = "released_amount", nullable = false)
    private BigDecimal releasedAmount;
    @Column(name = "expired_amount", nullable = false)
    private BigDecimal expiredAmount;
    @Column(nullable = false, length = 24)
    private String state;
    @Column(name = "creation_operation_id", nullable = false, updatable = false)
    private UUID creationOperationId;
    @Column(name = "carry_forward_policy", nullable = false)
    private boolean carryForwardPolicy;
    @Column(name = "carry_forward_remaining", nullable = false)
    private BigDecimal carryForwardRemaining;
    @Column(name = "carry_forward_expires_at")
    private Instant carryForwardExpiresAt;
    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    protected LeaveDeferredEntitlement() {}

    public LeaveDeferredEntitlement(UUID companyId, UUID employeeId, LeaveType leaveType,
                                    UUID policyVersionId, LocalDate policyYearStart,
                                    LocalDate accrualPeriodStart, LocalDate accrualPeriodEnd,
                                    Instant effectiveAt, Instant expiresAt, BigDecimal earnedAmount,
                                    UUID creationOperationId, boolean carryForwardPolicy,
                                    Instant carryForwardExpiresAt) {
        this.id = UUID.randomUUID();
        this.companyId = companyId;
        this.employeeId = employeeId;
        this.leaveType = leaveType;
        this.policyVersionId = policyVersionId;
        this.policyYearStart = policyYearStart;
        this.accrualPeriodStart = accrualPeriodStart;
        this.accrualPeriodEnd = accrualPeriodEnd;
        this.effectiveAt = effectiveAt;
        this.expiresAt = expiresAt;
        this.earnedAmount = earnedAmount.setScale(2, java.math.RoundingMode.DOWN);
        this.remainingAmount = this.earnedAmount;
        this.releasedAmount = BigDecimal.ZERO.setScale(2);
        this.expiredAmount = BigDecimal.ZERO.setScale(2);
        this.state = "AVAILABLE";
        this.creationOperationId = creationOperationId;
        this.carryForwardPolicy = carryForwardPolicy;
        this.carryForwardRemaining = carryForwardPolicy ? this.earnedAmount : BigDecimal.ZERO.setScale(2);
        this.carryForwardExpiresAt = carryForwardExpiresAt;
    }

    public BigDecimal release(BigDecimal amount) {
        BigDecimal applied = amount.min(remainingAmount).setScale(2, java.math.RoundingMode.DOWN);
        if (applied.signum() <= 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        remainingAmount = remainingAmount.subtract(applied);
        releasedAmount = releasedAmount.add(applied);
        if (remainingAmount.signum() == 0) {
            state = "RELEASED";
        } else {
            state = "PARTIALLY_RELEASED";
        }
        return applied;
    }

    public BigDecimal expire(Instant asOf) {
        if (expiresAt == null || expiresAt.isAfter(asOf) || remainingAmount.signum() <= 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        BigDecimal expired = remainingAmount;
        remainingAmount = BigDecimal.ZERO.setScale(2);
        expiredAmount = expiredAmount.add(expired);
        state = "EXPIRED";
        return expired;
    }

    public UUID getId() { return id; }
    public UUID getCompanyId() { return companyId; }
    public UUID getEmployeeId() { return employeeId; }
    public LeaveType getLeaveType() { return leaveType; }
    public UUID getPolicyVersionId() { return policyVersionId; }
    public LocalDate getPolicyYearStart() { return policyYearStart; }
    public LocalDate getAccrualPeriodStart() { return accrualPeriodStart; }
    public LocalDate getAccrualPeriodEnd() { return accrualPeriodEnd; }
    public Instant getEffectiveAt() { return effectiveAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public BigDecimal getEarnedAmount() { return earnedAmount; }
    public BigDecimal getRemainingAmount() { return remainingAmount; }
    public BigDecimal getReleasedAmount() { return releasedAmount; }
    public BigDecimal getExpiredAmount() { return expiredAmount; }
    public String getState() { return state; }
    public UUID getCreationOperationId() { return creationOperationId; }
    public boolean isCarryForwardPolicy() { return carryForwardPolicy; }
    public BigDecimal getCarryForwardRemaining() { return carryForwardRemaining; }
    public Instant getCarryForwardExpiresAt() { return carryForwardExpiresAt; }
}
