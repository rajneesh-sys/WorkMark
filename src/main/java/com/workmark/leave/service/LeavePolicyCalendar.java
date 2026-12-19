package com.workmark.leave.service;

import com.workmark.leave.entity.LeaveAccrualFrequency;
import com.workmark.leave.entity.LeavePolicyYearType;
import com.workmark.leave.entity.LeavePolicyVersion;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

public final class LeavePolicyCalendar {
    private LeavePolicyCalendar() {}

    public static PolicyYear yearContaining(LeavePolicyVersion policy, LocalDate date) {
        LocalDate start = startForYear(policy, date.getYear());
        if (date.isBefore(start)) {
            start = startForYear(policy, date.getYear() - 1);
        }
        LocalDate end = startForYear(policy, start.getYear() + 1).minusDays(1);
        return new PolicyYear(start, end);
    }

    public static List<AccrualPeriod> periods(LeavePolicyVersion policy, PolicyYear year) {
        int monthsPerPeriod = switch (policy.getAccrualFrequency()) {
            case MONTHLY -> 1;
            case QUARTERLY -> 3;
            case ANNUAL -> 12;
        };
        List<AccrualPeriod> periods = new ArrayList<>();
        LocalDate periodStart = year.start();
        int periodNumber = 1;
        while (!periodStart.isAfter(year.end())) {
            LocalDate nextStart = startPlusMonths(year.start(), (long) monthsPerPeriod * periodNumber);
            LocalDate periodEnd = nextStart.minusDays(1);
            if (periodEnd.isAfter(year.end())) {
                periodEnd = year.end();
            }
            periods.add(new AccrualPeriod(periodStart, periodEnd));
            periodStart = periodEnd.plusDays(1);
            periodNumber++;
        }
        return List.copyOf(periods);
    }

    public static LocalDate nextPeriodStart(LeavePolicyVersion policy, PolicyYear year, LocalDate date) {
        if (!date.isAfter(year.end())) {
            for (AccrualPeriod period : periods(policy, year)) {
                if (!date.isAfter(period.start())) {
                    return period.start();
                }
                if (!date.isAfter(period.end())) {
                    return period.end().plusDays(1);
                }
            }
        }
        return year.end().plusDays(1);
    }

    private static LocalDate startForYear(LeavePolicyVersion policy, int year) {
        if (policy.getPolicyYearType() == LeavePolicyYearType.CALENDAR) {
            return LocalDate.of(year, 1, 1);
        }
        YearMonth startMonth = YearMonth.of(year, policy.getPolicyYearStartMonth());
        return startMonth.atDay(Math.min(policy.getPolicyYearStartDay(), startMonth.lengthOfMonth()));
    }

    private static LocalDate startPlusMonths(LocalDate anchor, long months) {
        YearMonth targetMonth = YearMonth.from(anchor).plusMonths(months);
        return targetMonth.atDay(Math.min(anchor.getDayOfMonth(), targetMonth.lengthOfMonth()));
    }

    public record PolicyYear(LocalDate start, LocalDate end) {
        public PolicyYear {
            if (start == null || end == null || end.isBefore(start)) {
                throw new IllegalArgumentException("Invalid policy year");
            }
        }

        public int dayCount() {
            return Math.toIntExact(end.toEpochDay() - start.toEpochDay() + 1);
        }
    }

    public record AccrualPeriod(LocalDate start, LocalDate end) {
        public AccrualPeriod {
            if (start == null || end == null || end.isBefore(start)) {
                throw new IllegalArgumentException("Invalid accrual period");
            }
        }
    }
}
