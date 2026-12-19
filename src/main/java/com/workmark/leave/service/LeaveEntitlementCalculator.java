package com.workmark.leave.service;

import com.workmark.leave.entity.LeaveJoiningDateRule;
import com.workmark.leave.entity.LeavePolicyRoundingMode;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeaveType;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Component
public final class LeaveEntitlementCalculator {
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    public Calculation calculate(LeavePolicyVersion policy, LocalDate joiningDate,
                                 List<EmploymentInterval> employmentIntervals,
                                 LeavePolicyCalendar.PolicyYear policyYear,
                                 LeavePolicyCalendar.AccrualPeriod accrualPeriod,
                                 LocalDate asOfDate, BigDecimal previouslyEarnedDays,
                                 BigDecimal currentBalanceDays) {
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(policyYear, "policyYear");
        Objects.requireNonNull(accrualPeriod, "accrualPeriod");
        Objects.requireNonNull(asOfDate, "asOfDate");
        Objects.requireNonNull(previouslyEarnedDays, "previouslyEarnedDays");
        Objects.requireNonNull(currentBalanceDays, "currentBalanceDays");
        if (policy.getLeaveType() == LeaveType.UNPAID) {
            return Calculation.unpaidExcluded(policy, policyYear, accrualPeriod);
        }
        if (previouslyEarnedDays.signum() < 0) {
            throw new IllegalArgumentException("Previously earned entitlement cannot be negative");
        }
        validateWindow(policyYear, accrualPeriod);
        List<EmploymentInterval> intervals = employmentIntervals == null
                ? List.of()
                : employmentIntervals.stream().sorted(Comparator.comparing(EmploymentInterval::start)).toList();
        if (intervals.isEmpty()) {
            return Calculation.missingEmploymentHistory(policy, policyYear, accrualPeriod);
        }
        for (int i = 1; i < intervals.size(); i++) {
            if (intervals.get(i).start().isBefore(intervals.get(i - 1).endExclusive())) {
                throw new IllegalArgumentException("Employment eligibility intervals overlap");
            }
        }
        if (joiningDate == null) {
            throw new IllegalArgumentException("Joining date is required when employment history exists");
        }

        LocalDate policyEffectiveEndExclusive = policy.getEffectiveTo() == null
                ? LocalDate.MAX : policy.getEffectiveTo().plusDays(1);
        LocalDate policyEffectiveStart = policy.getEffectiveFrom();
        boolean upfront = policy.getCreditMethod() == com.workmark.leave.entity.LeaveCreditMethod.UPFRONT;
        boolean periodDue = upfront
                ? !policy.getEffectiveFrom().isAfter(asOfDate)
                : !accrualPeriod.end().isAfter(asOfDate);
        LocalDate dueThrough = upfront && periodDue ? policyYear.end()
                : accrualPeriod.end().isAfter(asOfDate) ? asOfDate : accrualPeriod.end();
        LocalDate previewThrough = dueThrough.isBefore(policyYear.start().minusDays(1))
                ? policyYear.start().minusDays(1) : dueThrough;
        BigDecimal cumulativeEligibleDays = eligibleDayCount(policy, joiningDate, intervals, policyYear,
                policyEffectiveStart, policyEffectiveEndExclusive, previewThrough, asOfDate);
        BigDecimal targetToDate = entitlement(policy, cumulativeEligibleDays, policyYear.dayCount());
        BigDecimal earnedToDate = positiveDifference(targetToDate, previouslyEarnedDays);

        BigDecimal targetAtPeriodEnd = periodDue
                ? entitlement(policy, eligibleDayCount(policy, joiningDate, intervals, policyYear,
                        policyEffectiveStart, policyEffectiveEndExclusive,
                        upfront ? policyYear.end() : accrualPeriod.end(), asOfDate),
                        policyYear.dayCount())
                : targetToDate;
        BigDecimal earnedForPeriod = periodDue
                ? positiveDifference(targetAtPeriodEnd, previouslyEarnedDays) : ZERO.setScale(policy.getRoundingScale());
        boolean reconciliationRequired = targetAtPeriodEnd.compareTo(previouslyEarnedDays) < 0;
        BigDecimal balanceCapacity = policy.getMaximumBalanceDays() == null
                ? earnedForPeriod
                : policy.getMaximumBalanceDays().subtract(currentBalanceDays)
                        .max(ZERO).setScale(policy.getRoundingScale(), RoundingMode.DOWN);
        BigDecimal creditDue = earnedForPeriod.min(balanceCapacity)
                .setScale(policy.getRoundingScale(), RoundingMode.DOWN);
        BigDecimal cappedDays = earnedForPeriod.subtract(creditDue)
                .setScale(policy.getRoundingScale(), RoundingMode.UNNECESSARY);

        return new Calculation(policy.getId(), policyYear, accrualPeriod, cumulativeEligibleDays.intValueExact(),
                policyYear.dayCount(), targetAtPeriodEnd, targetToDate, previouslyEarnedDays, earnedForPeriod,
                earnedToDate, creditDue, cappedDays, periodDue, reconciliationRequired, ResultStatus.CALCULATED);
    }

    private BigDecimal eligibleDayCount(LeavePolicyVersion policy, LocalDate joiningDate,
                                        List<EmploymentInterval> intervals,
                                        LeavePolicyCalendar.PolicyYear year,
                                        LocalDate policyStart, LocalDate policyEndExclusive,
                                        LocalDate through, LocalDate asOfDate) {
        if (through.isBefore(year.start())) {
            return ZERO;
        }
        LocalDate endExclusive = min(year.end().plusDays(1), through.plusDays(1), policyEndExclusive);
        LocalDate start = max(year.start(), policyStart);
        if (!endExclusive.isAfter(start)) {
            return ZERO;
        }
        long days = 0;
        LocalDate firstEmploymentStart = intervals.get(0).start();
        int eligibilityDelayDays = Math.max(value(policy.getProbationPeriodDays()),
                value(policy.getWaitingPeriodDays()));
        LocalDate postWaitingStart = joiningDate.plusDays(eligibilityDelayDays);
        LocalDate noProrationEligibilityStart = eligibilityDelayDays > 0 ? postWaitingStart : start;
        boolean noProrationOnJoin = !policy.isProrateOnJoining()
                || policy.getJoiningDateRule() == LeaveJoiningDateRule.NO_PRORATION;
        LocalDate initialEligibleStart = max(firstEmploymentStart, joiningDate, postWaitingStart);
        if (policy.getJoiningDateRule() == LeaveJoiningDateRule.NEXT_ACCRUAL_PERIOD) {
            initialEligibleStart = LeavePolicyCalendar.nextPeriodStart(policy, year, initialEligibleStart);
        }
        LocalDate initialAccrualStart = initialEligibleStart;
        if (noProrationOnJoin) {
            if (policy.getCreditMethod() == com.workmark.leave.entity.LeaveCreditMethod.PERIODIC) {
                LocalDate eligibleStartForPeriod = initialEligibleStart;
                LocalDate firstPeriodStart = LeavePolicyCalendar.periods(policy, year).stream()
                        .filter(period -> !eligibleStartForPeriod.isBefore(period.start())
                                && !eligibleStartForPeriod.isAfter(period.end()))
                        .map(LeavePolicyCalendar.AccrualPeriod::start)
                        .findFirst()
                        .orElse(year.end().plusDays(1));
                initialAccrualStart = max(start, firstPeriodStart, noProrationEligibilityStart);
            } else {
                initialAccrualStart = max(start, noProrationEligibilityStart);
            }
        }
        for (int i = 0; i < intervals.size(); i++) {
            EmploymentInterval interval = intervals.get(i);
            if (interval.start().isAfter(asOfDate)) {
                continue;
            }
            LocalDate intervalStart = i == 0 && noProrationOnJoin
                    ? initialAccrualStart
                    : max(start, interval.start());
            if (i == 0 && !noProrationOnJoin) {
                intervalStart = max(intervalStart, initialEligibleStart);
            }
            LocalDate intervalEnd = min(endExclusive, interval.endExclusive());
            if (!intervalEnd.isAfter(intervalStart)) {
                continue;
            }
            days += intervalEnd.toEpochDay() - intervalStart.toEpochDay();
        }
        return BigDecimal.valueOf(Math.min(days, year.dayCount()));
    }

    private BigDecimal entitlement(LeavePolicyVersion policy, BigDecimal eligibleDays, int daysInYear) {
        if (eligibleDays.signum() <= 0) {
            return ZERO.setScale(policy.getRoundingScale());
        }
        BigDecimal prorated;
        if ((!policy.isProrateOnJoining()
                || policy.getJoiningDateRule() == LeaveJoiningDateRule.NO_PRORATION)
                && eligibleDays.compareTo(BigDecimal.valueOf(daysInYear)) >= 0) {
            prorated = policy.getAnnualEntitlementDays();
        } else {
            prorated = policy.getAnnualEntitlementDays()
                    .multiply(eligibleDays)
                    .divide(BigDecimal.valueOf(daysInYear), policy.getRoundingScale() + 12, RoundingMode.HALF_EVEN);
        }
        return prorated.setScale(policy.getRoundingScale(), roundingMode(policy.getRoundingMode()));
    }

    private RoundingMode roundingMode(LeavePolicyRoundingMode mode) {
        return switch (mode) {
            case UP -> RoundingMode.UP;
            case DOWN -> RoundingMode.DOWN;
            case HALF_UP -> RoundingMode.HALF_UP;
            case HALF_EVEN -> RoundingMode.HALF_EVEN;
        };
    }

    private BigDecimal positiveDifference(BigDecimal target, BigDecimal previous) {
        return target.subtract(previous).max(ZERO);
    }

    private int value(Integer number) {
        return number == null ? 0 : number;
    }

    private LocalDate min(LocalDate first, LocalDate second, LocalDate third) {
        return min(min(first, second), third);
    }

    private LocalDate min(LocalDate first, LocalDate second) {
        return first.isBefore(second) ? first : second;
    }

    private LocalDate max(LocalDate first, LocalDate second, LocalDate third) {
        return max(max(first, second), third);
    }

    private LocalDate max(LocalDate first, LocalDate second) {
        return first.isAfter(second) ? first : second;
    }

    private void validateWindow(LeavePolicyCalendar.PolicyYear year,
                                LeavePolicyCalendar.AccrualPeriod period) {
        if (period.start().isBefore(year.start()) || period.end().isAfter(year.end())) {
            throw new IllegalArgumentException("Accrual period must be within its policy year");
        }
    }

    public record EmploymentInterval(LocalDate start, LocalDate endExclusive) {
        public EmploymentInterval {
            Objects.requireNonNull(start, "start");
            if (endExclusive == null) {
                endExclusive = LocalDate.MAX;
            } else if (!endExclusive.isAfter(start)) {
                throw new IllegalArgumentException("Employment interval must be non-empty");
            }
        }
    }

    public record Calculation(UUID policyVersionId, LeavePolicyCalendar.PolicyYear policyYear,
                              LeavePolicyCalendar.AccrualPeriod accrualPeriod, int eligibleDays,
                              int policyYearDays, BigDecimal targetEntitlementDays,
                              BigDecimal targetToDateDays, BigDecimal previouslyEarnedDays,
                              BigDecimal earnedForPeriodDays, BigDecimal earnedToDateDays,
                              BigDecimal creditDueDays, BigDecimal cappedDays, boolean periodDue,
                              boolean reconciliationRequired, ResultStatus status) {
        private static Calculation unpaidExcluded(LeavePolicyVersion policy,
                                                   LeavePolicyCalendar.PolicyYear year,
                                                   LeavePolicyCalendar.AccrualPeriod period) {
            return new Calculation(policy.getId(), year, period, 0, year.dayCount(), ZERO, ZERO, ZERO, ZERO, ZERO,
                    ZERO, ZERO, false, false, ResultStatus.UNPAID_EXCLUDED);
        }

        private static Calculation missingEmploymentHistory(LeavePolicyVersion policy,
                                                             LeavePolicyCalendar.PolicyYear year,
                                                             LeavePolicyCalendar.AccrualPeriod period) {
            return new Calculation(policy.getId(), year, period, 0, year.dayCount(), ZERO, ZERO, ZERO, ZERO, ZERO,
                    ZERO, ZERO, false, true, ResultStatus.MISSING_EMPLOYMENT_HISTORY);
        }
    }

    public enum ResultStatus {
        CALCULATED,
        UNPAID_EXCLUDED,
        MISSING_EMPLOYMENT_HISTORY
    }
}
