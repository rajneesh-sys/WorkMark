package com.workmark.leave.dto;

import com.workmark.leave.entity.LeaveAccrualFrequency;
import com.workmark.leave.entity.LeaveCreditMethod;
import com.workmark.leave.entity.LeaveEligibilityScope;
import com.workmark.leave.entity.LeaveExcessEntitlementTreatment;
import com.workmark.leave.entity.LeaveJoiningDateRule;
import com.workmark.leave.entity.LeavePolicyRoundingMode;
import com.workmark.leave.entity.LeavePolicyYearType;
import com.workmark.leave.entity.LeaveType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

public record LeavePolicyVersionView(
        UUID id,
        UUID leavePolicyId,
        UUID companyId,
        LeaveType leaveType,
        int version,
        BigDecimal annualEntitlementDays,
        LeaveAccrualFrequency accrualFrequency,
        LeaveCreditMethod creditMethod,
        boolean prorateOnJoining,
        LeavePolicyYearType policyYearType,
        int policyYearStartMonth,
        int policyYearStartDay,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        LeaveJoiningDateRule joiningDateRule,
        Integer probationPeriodDays,
        Integer waitingPeriodDays,
        LeavePolicyRoundingMode roundingMode,
        int roundingScale,
        BigDecimal maximumBalanceDays,
        LeaveExcessEntitlementTreatment excessEntitlementTreatment,
        String forfeitureApprovalReference,
        BigDecimal carryForwardLimitDays,
        int carryForwardExpiryMonths,
        boolean allowNegativeBalance,
        BigDecimal negativeBalanceFloorDays,
        String negativeBalanceRecoveryTerms,
        boolean accrueDuringPaidLeave,
        boolean accrueDuringUnpaidLeave,
        LeaveEligibilityScope eligibilityScope,
        Set<UUID> departmentIds,
        boolean eligibilityFinalized,
        boolean automaticAllocationEnabled,
        boolean active) {}
