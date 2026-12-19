package com.workmark.leave.entity;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LeavePolicyVersionTest {
    @Test
    void departmentPolicyAllocationCanOnlyBeEnabledAfterFinalizationAndActivation() {
        LeavePolicyVersion policy = departmentPolicy();

        assertThrows(IllegalStateException.class, policy::enableAutomaticAllocation);
        policy.finalizeEligibility();
        assertThrows(IllegalStateException.class, policy::enableAutomaticAllocation);
        policy.activate();
        policy.enableAutomaticAllocation();

        assertTrue(policy.isAutomaticAllocationEnabled());
        assertThrows(IllegalStateException.class, policy::enableAutomaticAllocation);
    }

    @Test
    void departmentPolicyCanRemainExplicitlyDisabledAfterActivation() {
        LeavePolicyVersion policy = departmentPolicy();
        policy.finalizeEligibility();
        policy.activate();

        assertFalse(policy.isAutomaticAllocationEnabled());
    }

    private LeavePolicyVersion departmentPolicy() {
        return new LeavePolicyVersion(UUID.randomUUID(), UUID.randomUUID(), LeaveType.CASUAL, 1,
                BigDecimal.TEN, LeaveAccrualFrequency.MONTHLY, LeaveCreditMethod.PERIODIC, true,
                LeavePolicyYearType.CALENDAR, 1, 1, LocalDate.of(2025, 1, 1), null,
                LeaveJoiningDateRule.PRORATE, null, null, LeavePolicyRoundingMode.HALF_UP, 2,
                null, BigDecimal.ZERO, 0, false, true, false,
                LeaveEligibilityScope.DEPARTMENTS, false, false, null);
    }
}
