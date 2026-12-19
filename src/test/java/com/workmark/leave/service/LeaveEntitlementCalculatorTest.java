package com.workmark.leave.service;

import com.workmark.leave.entity.LeaveAccrualFrequency;
import com.workmark.leave.entity.LeaveCreditMethod;
import com.workmark.leave.entity.LeaveEligibilityScope;
import com.workmark.leave.entity.LeaveJoiningDateRule;
import com.workmark.leave.entity.LeavePolicyRoundingMode;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeavePolicyYearType;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.service.LeaveEntitlementCalculator.Calculation;
import com.workmark.leave.service.LeaveEntitlementCalculator.EmploymentInterval;
import com.workmark.leave.service.LeavePolicyCalendar.AccrualPeriod;
import com.workmark.leave.service.LeavePolicyCalendar.PolicyYear;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LeaveEntitlementCalculatorTest {
    private static final LocalDate JANUARY_FIRST = LocalDate.of(2025, 1, 1);
    private static final LocalDate DECEMBER_THIRTY_FIRST = LocalDate.of(2025, 12, 31);
    private final LeaveEntitlementCalculator calculator = new LeaveEntitlementCalculator();

    @Test
    void fullYearEntitlementIsAllocatedOnceAtTheConfiguredPrecision() {
        LeavePolicyVersion policy = policy(LeaveType.CASUAL, "24", LeaveAccrualFrequency.ANNUAL,
                LeaveCreditMethod.UPFRONT, JANUARY_FIRST, null, true, LeaveJoiningDateRule.PRORATE,
                null, null, null, 2, LeavePolicyYearType.CALENDAR, 1, 1);

        Calculation result = calculate(policy, JANUARY_FIRST, List.of(interval(JANUARY_FIRST, null)),
                year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST), period(JANUARY_FIRST, DECEMBER_THIRTY_FIRST),
                DECEMBER_THIRTY_FIRST, "0", "0");

        assertEquals(new BigDecimal("24.00"), result.targetEntitlementDays());
        assertEquals(new BigDecimal("24.00"), result.creditDueDays());
    }

    @Test
    void midyearJoiningUsesInclusiveDaysAndActualPolicyYearLength() {
        LeavePolicyVersion policy = policy(LeaveType.CASUAL, "24", LeaveAccrualFrequency.ANNUAL,
                LeaveCreditMethod.UPFRONT, JANUARY_FIRST, null, true, LeaveJoiningDateRule.PRORATE,
                null, null, null, 2, LeavePolicyYearType.CALENDAR, 1, 1);
        LocalDate joining = LocalDate.of(2025, 7, 1);

        Calculation result = calculate(policy, joining, List.of(interval(joining, null)),
                year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST), period(JANUARY_FIRST, DECEMBER_THIRTY_FIRST),
                joining, "0", "0");

        assertEquals(184, result.eligibleDays());
        assertEquals(365, result.policyYearDays());
        assertEquals(new BigDecimal("12.10"), result.creditDueDays());
    }

    @Test
    void lastDayJoiningReceivesOneDayOfProratedEntitlement() {
        LeavePolicyVersion policy = policy(LeaveType.CASUAL, "24", LeaveAccrualFrequency.ANNUAL,
                LeaveCreditMethod.UPFRONT, JANUARY_FIRST, null, true, LeaveJoiningDateRule.PRORATE,
                null, null, null, 2, LeavePolicyYearType.CALENDAR, 1, 1);

        Calculation result = calculate(policy, DECEMBER_THIRTY_FIRST,
                List.of(interval(DECEMBER_THIRTY_FIRST, null)), year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST),
                period(JANUARY_FIRST, DECEMBER_THIRTY_FIRST), DECEMBER_THIRTY_FIRST, "0", "0");

        assertEquals(1, result.eligibleDays());
        assertEquals(new BigDecimal("0.07"), result.creditDueDays());
    }

    @Test
    void leapYearUses366DaysAndFutureJoiningDateIsNotCreditedEarly() {
        LeavePolicyVersion policy = policy(LeaveType.CASUAL, "24", LeaveAccrualFrequency.ANNUAL,
                LeaveCreditMethod.UPFRONT, LocalDate.of(2024, 1, 1), null, true,
                LeaveJoiningDateRule.PRORATE, null, null, null, 2, LeavePolicyYearType.CALENDAR, 1, 1);
        LocalDate joining = LocalDate.of(2024, 7, 1);
        PolicyYear year = year(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31));
        AccrualPeriod period = period(year.start(), year.end());

        Calculation current = calculate(policy, joining, List.of(interval(joining, null)), year, period,
                joining, "0", "0");
        Calculation future = calculate(policy, LocalDate.of(2024, 12, 31),
                List.of(interval(LocalDate.of(2024, 12, 31), null)), year, period,
                LocalDate.of(2024, 12, 30), "0", "0");

        assertEquals(366, current.policyYearDays());
        assertEquals(new BigDecimal("12.07"), current.creditDueDays());
        assertEquals(BigDecimal.ZERO.setScale(2), future.creditDueDays());
    }

    @Test
    void monthlyAndQuarterlyPeriodsAreAnchoredToPolicyYearBoundaries() {
        LeavePolicyVersion monthly = policy(LeaveType.CASUAL, "24", LeaveAccrualFrequency.MONTHLY,
                LeaveCreditMethod.PERIODIC, JANUARY_FIRST, null, true, LeaveJoiningDateRule.PRORATE,
                null, null, null, 2, LeavePolicyYearType.CALENDAR, 1, 1);
        LeavePolicyVersion quarterly = policy(LeaveType.CASUAL, "24", LeaveAccrualFrequency.QUARTERLY,
                LeaveCreditMethod.PERIODIC, JANUARY_FIRST, null, true, LeaveJoiningDateRule.PRORATE,
                null, null, null, 2, LeavePolicyYearType.CALENDAR, 1, 1);

        assertEquals(List.of(
                new AccrualPeriod(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 31)),
                new AccrualPeriod(LocalDate.of(2025, 2, 1), LocalDate.of(2025, 2, 28))),
                LeavePolicyCalendar.periods(monthly, year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST)).subList(0, 2));
        assertEquals(new AccrualPeriod(JANUARY_FIRST, LocalDate.of(2025, 3, 31)),
                LeavePolicyCalendar.periods(quarterly, year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST)).get(0));
    }

    @Test
    void customPolicyYearUsesConfiguredMonthAndClampedDay() {
        LeavePolicyVersion aprilPolicy = policy(LeaveType.EARNED, "24", LeaveAccrualFrequency.MONTHLY,
                LeaveCreditMethod.PERIODIC, LocalDate.of(2025, 4, 15), null, true,
                LeaveJoiningDateRule.PRORATE, null, null, null, 2, LeavePolicyYearType.CUSTOM, 4, 15);
        LeavePolicyVersion leapPolicy = policy(LeaveType.EARNED, "24", LeaveAccrualFrequency.MONTHLY,
                LeaveCreditMethod.PERIODIC, LocalDate.of(2024, 2, 29), null, true,
                LeaveJoiningDateRule.PRORATE, null, null, null, 2, LeavePolicyYearType.CUSTOM, 2, 29);

        assertEquals(LocalDate.of(2025, 4, 15),
                LeavePolicyCalendar.yearContaining(aprilPolicy, LocalDate.of(2025, 5, 1)).start());
        assertEquals(LocalDate.of(2024, 2, 29),
                LeavePolicyCalendar.yearContaining(leapPolicy, LocalDate.of(2024, 3, 1)).start());
        assertEquals(LocalDate.of(2025, 2, 27),
                LeavePolicyCalendar.yearContaining(leapPolicy, LocalDate.of(2024, 3, 1)).end());
    }

    @Test
    void customPolicyYearAndPartialPeriodUseRealCalendarDays() {
        LeavePolicyVersion policy = policy(LeaveType.EARNED, "24", LeaveAccrualFrequency.MONTHLY,
                LeaveCreditMethod.PERIODIC, LocalDate.of(2025, 4, 1), null, true,
                LeaveJoiningDateRule.PRORATE, null, null, null, 2, LeavePolicyYearType.CUSTOM, 4, 1);
        PolicyYear year = LeavePolicyCalendar.yearContaining(policy, LocalDate.of(2025, 7, 10));
        AccrualPeriod firstPeriod = LeavePolicyCalendar.periods(policy, year).get(0);

        Calculation result = calculate(policy, LocalDate.of(2025, 4, 15),
                List.of(interval(LocalDate.of(2025, 4, 15), null)), year, firstPeriod,
                firstPeriod.end(), "0", "0");

        assertEquals(JANUARY_FIRST.withMonth(4), year.start());
        assertEquals(LocalDate.of(2026, 3, 31), year.end());
        assertEquals(16, result.eligibleDays());
        assertEquals(new BigDecimal("1.05"), result.creditDueDays());
    }

    @Test
    void monthlyRoundedCumulativeCreditsHaveNoAnnualRoundingDrift() {
        LeavePolicyVersion policy = policy(LeaveType.CASUAL, "24", LeaveAccrualFrequency.MONTHLY,
                LeaveCreditMethod.PERIODIC, JANUARY_FIRST, null, true, LeaveJoiningDateRule.PRORATE,
                null, null, null, 2, LeavePolicyYearType.CALENDAR, 1, 1);
        List<AccrualPeriod> periods = LeavePolicyCalendar.periods(policy,
                year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST));
        BigDecimal allocated = BigDecimal.ZERO.setScale(2);
        for (AccrualPeriod accrualPeriod : periods) {
            Calculation result = calculate(policy, JANUARY_FIRST, List.of(interval(JANUARY_FIRST, null)),
                    year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST), accrualPeriod,
                    accrualPeriod.end(), allocated.toPlainString(), "0");
            allocated = allocated.add(result.creditDueDays());
        }

        assertEquals(new BigDecimal("24.00"), allocated);
    }

    @Test
    void policyVersionChangeWithinAnAccrualPeriodAllocatesOnlyEachVersionsEffectiveDays() {
        LeavePolicyVersion earlier = policy(LeaveType.CASUAL, "24", LeaveAccrualFrequency.QUARTERLY,
                LeaveCreditMethod.PERIODIC, JANUARY_FIRST, LocalDate.of(2025, 1, 15), true,
                LeaveJoiningDateRule.PRORATE, null, null, null, 2, LeavePolicyYearType.CALENDAR, 1, 1);
        LeavePolicyVersion later = policy(LeaveType.CASUAL, "12", LeaveAccrualFrequency.QUARTERLY,
                LeaveCreditMethod.PERIODIC, LocalDate.of(2025, 1, 16), null, true,
                LeaveJoiningDateRule.PRORATE, null, null, null, 2, LeavePolicyYearType.CALENDAR, 1, 1);
        AccrualPeriod firstQuarter = new AccrualPeriod(JANUARY_FIRST, LocalDate.of(2025, 3, 31));
        PolicyYear policyYear = year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST);

        Calculation earlierResult = calculate(earlier, JANUARY_FIRST,
                List.of(interval(JANUARY_FIRST, null)), policyYear, firstQuarter,
                firstQuarter.end(), "0", "0");
        Calculation laterResult = calculate(later, JANUARY_FIRST,
                List.of(interval(JANUARY_FIRST, null)), policyYear, firstQuarter,
                firstQuarter.end(), "0", "0");

        assertEquals(new BigDecimal("0.99"), earlierResult.creditDueDays());
        assertEquals(new BigDecimal("2.47"), laterResult.creditDueDays());
        assertEquals(new BigDecimal("3.46"),
                earlierResult.creditDueDays().add(laterResult.creditDueDays()));
        assertEquals(false, earlierResult.reconciliationRequired());
        assertEquals(false, laterResult.reconciliationRequired());
    }

    @Test
    void deactivationAndReactivationExcludeInactiveDays() {
        LeavePolicyVersion policy = policy(LeaveType.SICK, "24", LeaveAccrualFrequency.ANNUAL,
                LeaveCreditMethod.UPFRONT, JANUARY_FIRST, null, true, LeaveJoiningDateRule.PRORATE,
                null, null, null, 2, LeavePolicyYearType.CALENDAR, 1, 1);
        List<EmploymentInterval> periods = List.of(
                interval(JANUARY_FIRST, LocalDate.of(2025, 7, 1)),
                interval(LocalDate.of(2025, 9, 1), null));

        Calculation result = calculate(policy, JANUARY_FIRST, periods,
                year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST), period(JANUARY_FIRST, DECEMBER_THIRTY_FIRST),
                DECEMBER_THIRTY_FIRST, "0", "0");

        assertEquals(303, result.eligibleDays());
        assertEquals(new BigDecimal("19.92"), result.creditDueDays());
    }

    @Test
    void waitingAndProbationDaysAreCompleteIneligibleDays() {
        LeavePolicyVersion policy = policy(LeaveType.CASUAL, "24", LeaveAccrualFrequency.ANNUAL,
                LeaveCreditMethod.UPFRONT, JANUARY_FIRST, null, true, LeaveJoiningDateRule.PRORATE,
                90, 30, null, 2, LeavePolicyYearType.CALENDAR, 1, 1);

        Calculation result = calculate(policy, JANUARY_FIRST, List.of(interval(JANUARY_FIRST, null)),
                year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST), period(JANUARY_FIRST, DECEMBER_THIRTY_FIRST),
                DECEMBER_THIRTY_FIRST, "0", "0");

        assertEquals(275, result.eligibleDays());
        assertEquals(new BigDecimal("18.08"), result.creditDueDays());
    }

    @Test
    void joiningRuleCanDeferEligibilityToTheNextAccrualPeriod() {
        LeavePolicyVersion policy = policy(LeaveType.CASUAL, "24", LeaveAccrualFrequency.MONTHLY,
                LeaveCreditMethod.PERIODIC, JANUARY_FIRST, null, true,
                LeaveJoiningDateRule.NEXT_ACCRUAL_PERIOD, null, null, null, 2,
                LeavePolicyYearType.CALENDAR, 1, 1);
        LocalDate joining = LocalDate.of(2025, 1, 15);

        Calculation result = calculate(policy, joining, List.of(interval(joining, null)),
                year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST),
                period(LocalDate.of(2025, 2, 1), LocalDate.of(2025, 2, 28)),
                LocalDate.of(2025, 2, 28), "0", "0");

        assertEquals(28, result.eligibleDays());
        assertEquals(new BigDecimal("1.84"), result.creditDueDays());
    }

    @Test
    void disablingJoiningProrationDoesNotSkipPeriodicAccrualWindow() {
        LeavePolicyVersion policy = policy(LeaveType.CASUAL, "24", LeaveAccrualFrequency.MONTHLY,
                LeaveCreditMethod.PERIODIC, JANUARY_FIRST, null, false,
                LeaveJoiningDateRule.NO_PRORATION, null, null, null, 2,
                LeavePolicyYearType.CALENDAR, 1, 1);
        AccrualPeriod january = period(JANUARY_FIRST, LocalDate.of(2025, 1, 31));

        Calculation result = calculate(policy, JANUARY_FIRST, List.of(interval(JANUARY_FIRST, null)),
                year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST), january, january.end(), "0", "0");

        assertEquals(31, result.eligibleDays());
        assertEquals(new BigDecimal("2.04"), result.creditDueDays());
    }

    @Test
    void noJoiningProrationDoesNotAccruePeriodsBeforeMidmonthHire() {
        LeavePolicyVersion policy = policy(LeaveType.CASUAL, "24", LeaveAccrualFrequency.MONTHLY,
                LeaveCreditMethod.PERIODIC, JANUARY_FIRST, null, false,
                LeaveJoiningDateRule.NO_PRORATION, null, null, null, 2,
                LeavePolicyYearType.CALENDAR, 1, 1);
        LocalDate joining = LocalDate.of(2025, 7, 16);
        AccrualPeriod july = period(LocalDate.of(2025, 7, 1), LocalDate.of(2025, 7, 31));

        Calculation result = calculate(policy, joining, List.of(interval(joining, null)),
                year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST), july, july.end(), "0", "0");

        assertEquals(31, result.eligibleDays());
        assertEquals(new BigDecimal("2.04"), result.creditDueDays());
    }

    @Test
    void maximumBalanceCapsOnlyNewCreditsAndConsumptionDoesNotChangeEntitlement() {
        LeavePolicyVersion policy = policy(LeaveType.EARNED, "24", LeaveAccrualFrequency.ANNUAL,
                LeaveCreditMethod.PERIODIC, JANUARY_FIRST, null, true, LeaveJoiningDateRule.PRORATE,
                null, null, new BigDecimal("20.00"), 2, LeavePolicyYearType.CALENDAR, 1, 1);

        Calculation result = calculate(policy, JANUARY_FIRST, List.of(interval(JANUARY_FIRST, null)),
                year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST), period(JANUARY_FIRST, DECEMBER_THIRTY_FIRST),
                DECEMBER_THIRTY_FIRST, "5.00", "19.00");

        assertEquals(new BigDecimal("19.00"), result.earnedForPeriodDays());
        assertEquals(new BigDecimal("1.00"), result.creditDueDays());
        assertEquals(new BigDecimal("18.00"), result.cappedDays());
    }

    @Test
    void manuallyCreditedBalanceDoesNotCountAsEarnedEntitlement() {
        LeavePolicyVersion policy = policy(LeaveType.CASUAL, "12", LeaveAccrualFrequency.ANNUAL,
                LeaveCreditMethod.UPFRONT, JANUARY_FIRST, null, true, LeaveJoiningDateRule.PRORATE,
                null, null, null, 2, LeavePolicyYearType.CALENDAR, 1, 1);

        Calculation result = calculate(policy, JANUARY_FIRST, List.of(interval(JANUARY_FIRST, null)),
                year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST), period(JANUARY_FIRST, DECEMBER_THIRTY_FIRST),
                DECEMBER_THIRTY_FIRST, "0", "7.50");

        assertEquals(new BigDecimal("12.00"), result.targetEntitlementDays());
        assertEquals(new BigDecimal("12.00"), result.earnedForPeriodDays());
        assertEquals(new BigDecimal("12.00"), result.creditDueDays());
    }

    @Test
    void unpaidLeaveAndMissingEmploymentHistoryNeverProducePaidCredits() {
        LeavePolicyVersion unpaid = policy(LeaveType.UNPAID, "0", LeaveAccrualFrequency.ANNUAL,
                LeaveCreditMethod.UPFRONT, JANUARY_FIRST, null, true, LeaveJoiningDateRule.PRORATE,
                null, null, null, 2, LeavePolicyYearType.CALENDAR, 1, 1);
        LeavePolicyVersion paid = policy(LeaveType.CASUAL, "24", LeaveAccrualFrequency.ANNUAL,
                LeaveCreditMethod.UPFRONT, JANUARY_FIRST, null, true, LeaveJoiningDateRule.PRORATE,
                null, null, null, 2, LeavePolicyYearType.CALENDAR, 1, 1);

        Calculation unpaidResult = calculate(unpaid, JANUARY_FIRST, List.of(interval(JANUARY_FIRST, null)),
                year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST), period(JANUARY_FIRST, DECEMBER_THIRTY_FIRST),
                DECEMBER_THIRTY_FIRST, "0", "0");
        Calculation missingHistory = calculate(paid, JANUARY_FIRST, List.of(),
                year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST), period(JANUARY_FIRST, DECEMBER_THIRTY_FIRST),
                DECEMBER_THIRTY_FIRST, "0", "0");

        assertEquals(LeaveEntitlementCalculator.ResultStatus.UNPAID_EXCLUDED, unpaidResult.status());
        assertEquals(BigDecimal.ZERO, unpaidResult.creditDueDays());
        assertEquals(LeaveEntitlementCalculator.ResultStatus.MISSING_EMPLOYMENT_HISTORY, missingHistory.status());
    }

    @Test
    void overlappingEligibilityIntervalsAreRejectedInsteadOfMerged() {
        LeavePolicyVersion policy = policy(LeaveType.CASUAL, "24", LeaveAccrualFrequency.ANNUAL,
                LeaveCreditMethod.UPFRONT, JANUARY_FIRST, null, true, LeaveJoiningDateRule.PRORATE,
                null, null, null, 2, LeavePolicyYearType.CALENDAR, 1, 1);

        assertThrows(IllegalArgumentException.class, () -> calculate(policy, JANUARY_FIRST,
                List.of(interval(JANUARY_FIRST, LocalDate.of(2025, 8, 1)),
                        interval(LocalDate.of(2025, 7, 1), null)),
                year(JANUARY_FIRST, DECEMBER_THIRTY_FIRST), period(JANUARY_FIRST, DECEMBER_THIRTY_FIRST),
                DECEMBER_THIRTY_FIRST, "0", "0"));
    }

    private Calculation calculate(LeavePolicyVersion policy, LocalDate joiningDate,
                                  List<EmploymentInterval> intervals, PolicyYear year,
                                  AccrualPeriod accrualPeriod, LocalDate asOf,
                                  String previouslyEarned, String balance) {
        return calculator.calculate(policy, joiningDate, intervals, year, accrualPeriod, asOf,
                new BigDecimal(previouslyEarned), new BigDecimal(balance));
    }

    private static EmploymentInterval interval(LocalDate start, LocalDate endExclusive) {
        return new EmploymentInterval(start, endExclusive);
    }

    private static PolicyYear year(LocalDate start, LocalDate end) {
        return new PolicyYear(start, end);
    }

    private static AccrualPeriod period(LocalDate start, LocalDate end) {
        return new AccrualPeriod(start, end);
    }

    private static LeavePolicyVersion policy(LeaveType leaveType, String annualEntitlement,
                                             LeaveAccrualFrequency frequency, LeaveCreditMethod creditMethod,
                                             LocalDate effectiveFrom, LocalDate effectiveTo, boolean prorate,
                                             LeaveJoiningDateRule joiningRule, Integer probationDays,
                                             Integer waitingDays, BigDecimal maximumBalance, int roundingScale,
                                             LeavePolicyYearType yearType, int yearMonth, int yearDay) {
        return new LeavePolicyVersion(UUID.randomUUID(), UUID.randomUUID(), leaveType, 1,
                new BigDecimal(annualEntitlement), frequency, creditMethod, prorate, yearType,
                yearMonth, yearDay, effectiveFrom, effectiveTo, joiningRule, probationDays, waitingDays,
                LeavePolicyRoundingMode.HALF_UP, roundingScale, maximumBalance, BigDecimal.ZERO,
                0, false, true, false, LeaveEligibilityScope.ALL_EMPLOYEES, false, true, null);
    }
}
