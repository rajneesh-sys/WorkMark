package com.workmark.leave.dto;

import com.workmark.leave.entity.LeaveAccrualFrequency;
import com.workmark.leave.entity.LeaveCreditMethod;
import com.workmark.leave.entity.LeaveEligibilityScope;
import com.workmark.leave.entity.LeaveExcessEntitlementTreatment;
import com.workmark.leave.entity.LeaveJoiningDateRule;
import com.workmark.leave.entity.LeavePolicyRoundingMode;
import com.workmark.leave.entity.LeavePolicyYearType;
import com.workmark.leave.entity.LeaveType;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

public record LeavePolicyVersionCreateRequest(
        @NotNull LeaveType leaveType,
        @NotNull @DecimalMin("0.00") @Digits(integer = 5, fraction = 2)
        BigDecimal annualEntitlementDays,
        @NotNull LeaveAccrualFrequency accrualFrequency,
        @NotNull LeaveCreditMethod creditMethod,
        boolean prorateOnJoining,
        @NotNull LeavePolicyYearType policyYearType,
        @Min(1) @Max(12) int policyYearStartMonth,
        @Min(1) @Max(31) int policyYearStartDay,
        @NotNull LocalDate effectiveFrom,
        LocalDate effectiveTo,
        @NotNull LeaveJoiningDateRule joiningDateRule,
        @Min(0) Integer probationPeriodDays,
        @Min(0) Integer waitingPeriodDays,
        @NotNull LeavePolicyRoundingMode roundingMode,
        @Min(0) @Max(2) int roundingScale,
        @DecimalMin("0.00") @Digits(integer = 6, fraction = 2) BigDecimal maximumBalanceDays,
        @NotNull @DecimalMin("0.00") @Digits(integer = 5, fraction = 2)
        BigDecimal carryForwardLimitDays,
        @Min(0) @Max(120) int carryForwardExpiryMonths,
        boolean allowNegativeBalance,
        boolean accrueDuringPaidLeave,
        boolean accrueDuringUnpaidLeave,
        @NotNull LeaveEligibilityScope eligibilityScope,
        @NotNull LeaveExcessEntitlementTreatment excessEntitlementTreatment,
        @Size(max = 1000) String forfeitureApprovalReference,
        @Digits(integer = 6, fraction = 2) BigDecimal negativeBalanceFloorDays,
        @Size(max = 1000) String negativeBalanceRecoveryTerms,
        Set<UUID> departmentIds) {}
