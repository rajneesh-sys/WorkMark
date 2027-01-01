package com.workmark.leave.scheduler;

import com.workmark.leave.entity.LeaveAccrualFrequency;
import com.workmark.leave.entity.LeaveCreditMethod;
import com.workmark.leave.entity.LeaveEligibilityScope;
import com.workmark.leave.entity.LeaveJoiningDateRule;
import com.workmark.leave.entity.LeavePolicyRoundingMode;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeavePolicyYearType;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.service.LeaveEntitlementCalculator.EmploymentInterval;
import com.workmark.leave.service.LeavePolicyCalendar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LeaveAccrualDuePeriodDiscoveryTest {
    private final LeaveAccrualDuePeriodDiscovery discovery = new LeaveAccrualDuePeriodDiscovery();

    @Test
    void discoversMonthlyAndLeapYearPeriodsWithoutDuplicates() {
        LeavePolicyVersion policy = policy(LeaveAccrualFrequency.MONTHLY, LeaveCreditMethod.PERIODIC,
                LocalDate.of(2024, 1, 1));
        List<EmploymentInterval> employment = List.of(
                new EmploymentInterval(LocalDate.of(2024, 1, 15), null));

        LeaveAccrualDuePeriodDiscovery.Discovery result = discovery.discover(
                List.of(policy), employment, LocalDate.of(2024, 3, 31),
                LocalDate.of(2024, 1, 1), Set.of());

        assertFalse(result.flagged());
        assertEquals(3, result.events().size());
        assertEquals(LocalDate.of(2024, 1, 31), result.events().get(0).period().end());
        assertEquals(LocalDate.of(2024, 3, 31), result.events().get(2).period().end());
    }

    @Test
    void quarterlyAndUpfrontPoliciesProduceTheApprovedDueShape() {
        LeavePolicyVersion quarterly = policy(LeaveAccrualFrequency.QUARTERLY, LeaveCreditMethod.PERIODIC,
                LocalDate.of(2025, 1, 1));
        LeavePolicyVersion upfront = policy(LeaveAccrualFrequency.ANNUAL, LeaveCreditMethod.UPFRONT,
                LocalDate.of(2025, 1, 1));
        List<EmploymentInterval> employment = List.of(
                new EmploymentInterval(LocalDate.of(2025, 1, 1), null));

        var quarterlyResult = discovery.discover(List.of(quarterly), employment,
                LocalDate.of(2025, 6, 30), LocalDate.of(2024, 1, 1), Set.of());
        var upfrontResult = discovery.discover(List.of(upfront), employment,
                LocalDate.of(2025, 6, 30), LocalDate.of(2024, 1, 1), Set.of());

        assertEquals(2, quarterlyResult.events().size());
        assertEquals(1, upfrontResult.events().size());
        assertEquals(LeaveAccrualItemEventType.INITIAL_ALLOCATION,
                upfrontResult.events().get(0).eventType());
    }

    @Test
    void oldAmbiguousBacklogFailsClosedInsteadOfSilentCatchUp() {
        LeavePolicyVersion policy = policy(LeaveAccrualFrequency.MONTHLY, LeaveCreditMethod.PERIODIC,
                LocalDate.of(2023, 1, 1));
        List<EmploymentInterval> employment = List.of(
                new EmploymentInterval(LocalDate.of(2023, 1, 1), null));

        var result = discovery.discover(List.of(policy), employment,
                LocalDate.of(2025, 1, 31), LocalDate.of(2024, 1, 1), Set.of());

        assertTrue(result.flagged());
        assertEquals(LeaveAccrualReasonCode.BACKLOG_EXCEEDS_LOOKBACK_WINDOW,
                result.flaggedReason());
    }

    @Test
    void discoversMissedPeriodsUnderHistoricalPolicyVersion() {
        LeavePolicyVersion historical = policy(LeaveAccrualFrequency.MONTHLY, LeaveCreditMethod.PERIODIC,
                LocalDate.of(2024, 1, 1), LocalDate.of(2024, 6, 30));
        LeavePolicyVersion replacement = policy(LeaveAccrualFrequency.MONTHLY, LeaveCreditMethod.PERIODIC,
                LocalDate.of(2024, 7, 1), null);

        var result = discovery.discover(List.of(historical, replacement),
                List.of(new EmploymentInterval(LocalDate.of(2024, 1, 1), null)),
                LocalDate.of(2024, 7, 31), LocalDate.of(2024, 1, 1), Set.of());

        assertFalse(result.flagged());
        assertTrue(result.events().stream().anyMatch(event -> event.versionId().equals(historical.getId())
                && event.period().end().equals(LocalDate.of(2024, 6, 30))));
        assertTrue(result.events().stream().anyMatch(event -> event.versionId().equals(replacement.getId())
                && event.period().end().equals(LocalDate.of(2024, 7, 31))));
    }

    @Test
    void leapYearPolicyYearHas366ActualDays() {
        LeavePolicyVersion policy = policy(LeaveAccrualFrequency.ANNUAL, LeaveCreditMethod.UPFRONT,
                LocalDate.of(2024, 1, 1));
        LeavePolicyCalendar.PolicyYear year = LeavePolicyCalendar.yearContaining(policy,
                LocalDate.of(2024, 6, 30));

        assertEquals(366, year.dayCount());
    }

    private LeavePolicyVersion policy(LeaveAccrualFrequency frequency, LeaveCreditMethod method,
                                      LocalDate effectiveFrom) {
        return policy(frequency, method, effectiveFrom, null);
    }

    private LeavePolicyVersion policy(LeaveAccrualFrequency frequency, LeaveCreditMethod method,
                                      LocalDate effectiveFrom, LocalDate effectiveTo) {
        UUID actor = UUID.randomUUID();
        LeavePolicyVersion policy = new LeavePolicyVersion(UUID.randomUUID(), UUID.randomUUID(),
                LeaveType.CASUAL, 1, BigDecimal.valueOf(24), frequency, method, true,
                LeavePolicyYearType.CALENDAR, 1, 1, effectiveFrom, effectiveTo,
                LeaveJoiningDateRule.PRORATE, null, null, LeavePolicyRoundingMode.HALF_UP, 2,
                null, BigDecimal.ZERO, 0, false, false, false,
                LeaveEligibilityScope.ALL_EMPLOYEES,
                com.workmark.leave.entity.LeaveExcessEntitlementTreatment.UNSPECIFIED,
                null, null, null, true, true, actor);
        return policy;
    }
}
