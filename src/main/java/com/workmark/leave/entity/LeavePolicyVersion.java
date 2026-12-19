package com.workmark.leave.entity;

import com.workmark.common.entity.AuditedEntity;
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
@Table(name = "leave_policy_versions")
public class LeavePolicyVersion extends AuditedEntity {
    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Column(name = "leave_policy_id", nullable = false, updatable = false)
    private UUID leavePolicyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "leave_type", nullable = false, length = 20, updatable = false)
    private LeaveType leaveType;

    @Column(nullable = false, updatable = false)
    private int version;

    @Column(name = "annual_entitlement_days", nullable = false, precision = 7, scale = 2, updatable = false)
    private BigDecimal annualEntitlementDays;

    @Enumerated(EnumType.STRING)
    @Column(name = "accrual_frequency", nullable = false, length = 16, updatable = false)
    private LeaveAccrualFrequency accrualFrequency;

    @Enumerated(EnumType.STRING)
    @Column(name = "credit_method", nullable = false, length = 16, updatable = false)
    private LeaveCreditMethod creditMethod;

    @Column(name = "prorate_on_joining", nullable = false, updatable = false)
    private boolean prorateOnJoining;

    @Enumerated(EnumType.STRING)
    @Column(name = "policy_year_type", nullable = false, length = 16, updatable = false)
    private LeavePolicyYearType policyYearType;

    @Column(name = "policy_year_start_month", nullable = false, updatable = false)
    private int policyYearStartMonth;

    @Column(name = "policy_year_start_day", nullable = false, updatable = false)
    private int policyYearStartDay;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Enumerated(EnumType.STRING)
    @Column(name = "joining_date_rule", nullable = false, length = 24, updatable = false)
    private LeaveJoiningDateRule joiningDateRule;

    @Column(name = "probation_period_days", updatable = false)
    private Integer probationPeriodDays;

    @Column(name = "waiting_period_days", updatable = false)
    private Integer waitingPeriodDays;

    @Enumerated(EnumType.STRING)
    @Column(name = "rounding_mode", nullable = false, length = 16, updatable = false)
    private LeavePolicyRoundingMode roundingMode;

    @Column(name = "rounding_scale", nullable = false, updatable = false)
    private int roundingScale;

    @Column(name = "maximum_balance_days", precision = 8, scale = 2, updatable = false)
    private BigDecimal maximumBalanceDays;

    @Enumerated(EnumType.STRING)
    @Column(name = "excess_entitlement_treatment", nullable = false, length = 16, updatable = false)
    private LeaveExcessEntitlementTreatment excessEntitlementTreatment;

    @Column(name = "forfeiture_approval_reference", length = 1000, updatable = false)
    private String forfeitureApprovalReference;

    @Column(name = "negative_balance_floor_days", precision = 8, scale = 2, updatable = false)
    private BigDecimal negativeBalanceFloorDays;

    @Column(name = "negative_balance_recovery_terms", length = 1000, updatable = false)
    private String negativeBalanceRecoveryTerms;

    @Column(name = "carry_forward_limit_days", nullable = false, precision = 7, scale = 2, updatable = false)
    private BigDecimal carryForwardLimitDays;

    @Column(name = "carry_forward_expiry_months", nullable = false, updatable = false)
    private int carryForwardExpiryMonths;

    @Column(name = "allow_negative_balance", nullable = false, updatable = false)
    private boolean allowNegativeBalance;

    @Column(name = "accrue_during_paid_leave", nullable = false, updatable = false)
    private boolean accrueDuringPaidLeave;

    @Column(name = "accrue_during_unpaid_leave", nullable = false, updatable = false)
    private boolean accrueDuringUnpaidLeave;

    @Enumerated(EnumType.STRING)
    @Column(name = "eligibility_scope", nullable = false, length = 24, updatable = false)
    private LeaveEligibilityScope eligibilityScope;

    @Column(name = "eligibility_finalized", nullable = false)
    private boolean eligibilityFinalized;

    @Column(name = "automatic_allocation_enabled", nullable = false)
    private boolean automaticAllocationEnabled;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    protected LeavePolicyVersion() {}

    public LeavePolicyVersion(UUID leavePolicyId, UUID companyId, LeaveType leaveType, int version,
                              BigDecimal annualEntitlementDays, LeaveAccrualFrequency accrualFrequency,
                              LeaveCreditMethod creditMethod, boolean prorateOnJoining,
                              LeavePolicyYearType policyYearType, int policyYearStartMonth,
                              int policyYearStartDay, LocalDate effectiveFrom, LocalDate effectiveTo,
                              LeaveJoiningDateRule joiningDateRule, Integer probationPeriodDays,
                              Integer waitingPeriodDays, LeavePolicyRoundingMode roundingMode,
                              int roundingScale, BigDecimal maximumBalanceDays,
                              BigDecimal carryForwardLimitDays, int carryForwardExpiryMonths,
                              boolean allowNegativeBalance, boolean accrueDuringPaidLeave,
                              boolean accrueDuringUnpaidLeave, LeaveEligibilityScope eligibilityScope,
                              boolean automaticAllocationEnabled, boolean active, UUID createdBy) {
        this(leavePolicyId, companyId, leaveType, version, annualEntitlementDays, accrualFrequency,
                creditMethod, prorateOnJoining, policyYearType, policyYearStartMonth, policyYearStartDay,
                effectiveFrom, effectiveTo, joiningDateRule, probationPeriodDays, waitingPeriodDays,
                roundingMode, roundingScale, maximumBalanceDays, carryForwardLimitDays,
                carryForwardExpiryMonths, allowNegativeBalance, accrueDuringPaidLeave,
                accrueDuringUnpaidLeave, eligibilityScope, LeaveExcessEntitlementTreatment.UNSPECIFIED,
                null, null, null, automaticAllocationEnabled, active, createdBy);
    }

    public LeavePolicyVersion(UUID leavePolicyId, UUID companyId, LeaveType leaveType, int version,
                              BigDecimal annualEntitlementDays, LeaveAccrualFrequency accrualFrequency,
                              LeaveCreditMethod creditMethod, boolean prorateOnJoining,
                              LeavePolicyYearType policyYearType, int policyYearStartMonth,
                              int policyYearStartDay, LocalDate effectiveFrom, LocalDate effectiveTo,
                              LeaveJoiningDateRule joiningDateRule, Integer probationPeriodDays,
                              Integer waitingPeriodDays, LeavePolicyRoundingMode roundingMode,
                              int roundingScale, BigDecimal maximumBalanceDays,
                              BigDecimal carryForwardLimitDays, int carryForwardExpiryMonths,
                              boolean allowNegativeBalance, boolean accrueDuringPaidLeave,
                              boolean accrueDuringUnpaidLeave, LeaveEligibilityScope eligibilityScope,
                              LeaveExcessEntitlementTreatment excessEntitlementTreatment,
                              String forfeitureApprovalReference, BigDecimal negativeBalanceFloorDays,
                              String negativeBalanceRecoveryTerms, boolean automaticAllocationEnabled,
                              boolean active, UUID createdBy) {
        this.id = UUID.randomUUID();
        this.leavePolicyId = leavePolicyId;
        this.companyId = companyId;
        this.leaveType = leaveType;
        this.version = version;
        this.annualEntitlementDays = annualEntitlementDays;
        this.accrualFrequency = accrualFrequency;
        this.creditMethod = creditMethod;
        this.prorateOnJoining = prorateOnJoining;
        this.policyYearType = policyYearType;
        this.policyYearStartMonth = policyYearStartMonth;
        this.policyYearStartDay = policyYearStartDay;
        this.effectiveFrom = effectiveFrom;
        this.effectiveTo = effectiveTo;
        this.joiningDateRule = joiningDateRule;
        this.probationPeriodDays = probationPeriodDays;
        this.waitingPeriodDays = waitingPeriodDays;
        this.roundingMode = roundingMode;
        this.roundingScale = roundingScale;
        this.maximumBalanceDays = maximumBalanceDays;
        this.excessEntitlementTreatment = excessEntitlementTreatment;
        this.forfeitureApprovalReference = normalize(forfeitureApprovalReference);
        this.negativeBalanceFloorDays = negativeBalanceFloorDays;
        this.negativeBalanceRecoveryTerms = normalize(negativeBalanceRecoveryTerms);
        this.carryForwardLimitDays = carryForwardLimitDays;
        this.carryForwardExpiryMonths = carryForwardExpiryMonths;
        this.allowNegativeBalance = allowNegativeBalance;
        this.accrueDuringPaidLeave = accrueDuringPaidLeave;
        this.accrueDuringUnpaidLeave = accrueDuringUnpaidLeave;
        this.eligibilityScope = eligibilityScope;
        this.eligibilityFinalized = eligibilityScope == LeaveEligibilityScope.ALL_EMPLOYEES;
        if (!this.eligibilityFinalized && (active || automaticAllocationEnabled)) {
            throw new IllegalArgumentException("Department-scoped policy versions must be finalized before activation");
        }
        this.automaticAllocationEnabled = automaticAllocationEnabled;
        this.active = active;
        this.createdBy = createdBy;
    }

    public void finalizeEligibility() {
        if (eligibilityFinalized) {
            throw new IllegalStateException("Policy eligibility has already been finalized");
        }
        eligibilityFinalized = true;
    }

    public void activate() {
        if (!eligibilityFinalized || active) {
            throw new IllegalStateException("Policy version cannot be activated in its current state");
        }
        validateCreditControls();
        active = true;
    }

    public void enableAutomaticAllocation() {
        if (!eligibilityFinalized || !active || automaticAllocationEnabled
                || leaveType == LeaveType.UNPAID) {
            throw new IllegalStateException("Automatic allocation cannot be enabled in the current policy state");
        }
        validateCreditControls();
        automaticAllocationEnabled = true;
    }

    public void closeOn(LocalDate lastEffectiveDate) {
        if (effectiveTo != null || lastEffectiveDate.isBefore(effectiveFrom)) {
            throw new IllegalStateException("Policy version cannot be closed on the requested date");
        }
        effectiveTo = lastEffectiveDate;
    }

    public UUID getId() { return id; }
    public UUID getCompanyId() { return companyId; }
    public UUID getLeavePolicyId() { return leavePolicyId; }
    public LeaveType getLeaveType() { return leaveType; }
    public int getVersion() { return version; }
    public BigDecimal getAnnualEntitlementDays() { return annualEntitlementDays; }
    public LeaveAccrualFrequency getAccrualFrequency() { return accrualFrequency; }
    public LeaveCreditMethod getCreditMethod() { return creditMethod; }
    public boolean isProrateOnJoining() { return prorateOnJoining; }
    public LeavePolicyYearType getPolicyYearType() { return policyYearType; }
    public int getPolicyYearStartMonth() { return policyYearStartMonth; }
    public int getPolicyYearStartDay() { return policyYearStartDay; }
    public LocalDate getEffectiveFrom() { return effectiveFrom; }
    public LocalDate getEffectiveTo() { return effectiveTo; }
    public LeaveJoiningDateRule getJoiningDateRule() { return joiningDateRule; }
    public Integer getProbationPeriodDays() { return probationPeriodDays; }
    public Integer getWaitingPeriodDays() { return waitingPeriodDays; }
    public LeavePolicyRoundingMode getRoundingMode() { return roundingMode; }
    public int getRoundingScale() { return roundingScale; }
    public BigDecimal getMaximumBalanceDays() { return maximumBalanceDays; }
    public LeaveExcessEntitlementTreatment getExcessEntitlementTreatment() {
        return excessEntitlementTreatment;
    }
    public String getForfeitureApprovalReference() { return forfeitureApprovalReference; }
    public BigDecimal getNegativeBalanceFloorDays() { return negativeBalanceFloorDays; }
    public String getNegativeBalanceRecoveryTerms() { return negativeBalanceRecoveryTerms; }
    public BigDecimal getCarryForwardLimitDays() { return carryForwardLimitDays; }
    public int getCarryForwardExpiryMonths() { return carryForwardExpiryMonths; }
    public boolean isAllowNegativeBalance() { return allowNegativeBalance; }
    public boolean isAccrueDuringPaidLeave() { return accrueDuringPaidLeave; }
    public boolean isAccrueDuringUnpaidLeave() { return accrueDuringUnpaidLeave; }
    public LeaveEligibilityScope getEligibilityScope() { return eligibilityScope; }
    public boolean isEligibilityFinalized() { return eligibilityFinalized; }
    public boolean isAutomaticAllocationEnabled() { return automaticAllocationEnabled; }
    public boolean isActive() { return active; }
    public UUID getCreatedBy() { return createdBy; }

    private void validateCreditControls() {
        if (maximumBalanceDays != null) {
            if (excessEntitlementTreatment == LeaveExcessEntitlementTreatment.DEFERRED) {
                throw new IllegalStateException("Deferred entitlement is not supported for automatic allocation");
            }
            if (excessEntitlementTreatment != LeaveExcessEntitlementTreatment.FORFEIT
                    || forfeitureApprovalReference == null) {
                throw new IllegalStateException(
                        "A maximum balance requires an approved forfeiture rule or supported deferral");
            }
        }
        if (allowNegativeBalance
                && (negativeBalanceFloorDays == null || negativeBalanceFloorDays.signum() >= 0
                    || negativeBalanceRecoveryTerms == null)) {
            throw new IllegalStateException(
                    "Negative balances require a numeric floor and employee-visible recovery terms");
        }
    }

    private static String normalize(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
