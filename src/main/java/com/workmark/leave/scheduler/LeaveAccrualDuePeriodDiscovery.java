package com.workmark.leave.scheduler;

import com.workmark.leave.entity.LeaveBalanceOperationType;
import com.workmark.leave.entity.LeaveCreditMethod;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.service.EmploymentEligibilityResolver;
import com.workmark.leave.service.LeaveAccrualLedgerService;
import com.workmark.leave.service.LeaveEntitlementCalculator.EmploymentInterval;
import com.workmark.leave.service.LeavePolicyCalendar;
import com.workmark.leave.service.LeavePolicyCalendar.AccrualPeriod;
import com.workmark.leave.service.LeavePolicyCalendar.PolicyYear;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Enumerates every due, unprocessed accrual period for one employee and leave type in chronological
 * order. Period boundaries come from {@link LeavePolicyCalendar}; the business identity of each period
 * comes from {@link LeaveAccrualLedgerService#accrualOperationKey}. The scan is bounded by the policy
 * effective window, the employee's first eligibility date and the configured lookback floor; an
 * unprocessed period older than the floor fails closed with a flag instead of being skipped or credited.
 */
@Component
public class LeaveAccrualDuePeriodDiscovery {
    private static final int MAX_POLICY_YEARS = 60;

    public Discovery discover(List<LeavePolicyVersion> versions, List<EmploymentInterval> employment,
                              LocalDate today, LocalDate lookbackFloor, Set<String> existingKeys) {
        if (versions.isEmpty() || employment.isEmpty()) {
            return Discovery.empty();
        }
        LocalDate employmentStart = employment.stream().map(EmploymentInterval::start)
                .min(Comparator.naturalOrder()).orElseThrow();
        List<LeavePolicyVersion> ordered = versions.stream()
                .filter(version -> !version.getEffectiveFrom().isAfter(today))
                .sorted(Comparator.comparing(LeavePolicyVersion::getEffectiveFrom)
                        .thenComparingInt(LeavePolicyVersion::getVersion))
                .toList();
        List<DueEvent> events = new ArrayList<>();
        for (LeavePolicyVersion version : ordered) {
            LocalDate windowStart = max(version.getEffectiveFrom(), employmentStart);
            LocalDate windowEnd = version.getEffectiveTo() == null ? today : min(version.getEffectiveTo(), today);
            if (windowStart.isAfter(windowEnd)) {
                continue;
            }
            PolicyYear year = LeavePolicyCalendar.yearContaining(version, windowStart);
            for (int iteration = 0; !year.start().isAfter(windowEnd) && iteration < MAX_POLICY_YEARS; iteration++) {
                if (yearRulesChangeWithin(version, year, ordered)) {
                    return Discovery.flagged(LeaveAccrualReasonCode.POLICY_YEAR_CHANGE_REQUIRES_RECONCILIATION,
                            "Policy versions effective within the policy year starting " + year.start()
                                    + " use different policy-year rules");
                }
                Discovery flagged = version.getCreditMethod() == LeaveCreditMethod.UPFRONT
                        ? addUpfront(events, version, year, today, lookbackFloor, existingKeys)
                        : addPeriodic(events, version, year, today, lookbackFloor, employmentStart, existingKeys);
                if (flagged != null) {
                    return flagged;
                }
                year = LeavePolicyCalendar.yearContaining(version, year.end().plusDays(1));
            }
        }
        events.sort(Comparator.comparing(DueEvent::effectiveDate)
                .thenComparing(event -> event.period().start())
                .thenComparing(event -> event.version().getVersion()));
        return new Discovery(List.copyOf(events), null, null);
    }

    /** Centralized fail-open/fail-closed switch for policy versions the scheduler can safely process. */
    public static boolean supportedPolicyVersion(LeavePolicyVersion version) {
        if (version == null || version.getLeaveType() == com.workmark.leave.entity.LeaveType.UNPAID) {
            return false;
        }
        if (!version.isEligibilityFinalized() || !version.isActive()) {
            return false;
        }
        if (version.getCreditMethod() == null || version.getAccrualFrequency() == null
                || version.getPolicyYearType() == null) {
            return false;
        }
        if (version.isAllowNegativeBalance()
                && (version.getNegativeBalanceFloorDays() == null
                    || version.getNegativeBalanceFloorDays().signum() >= 0
                    || version.getNegativeBalanceRecoveryTerms() == null
                    || version.getNegativeBalanceRecoveryTerms().isBlank())) {
            return false;
        }
        if (version.getMaximumBalanceDays() != null
                && version.getExcessEntitlementTreatment() == com.workmark.leave.entity.LeaveExcessEntitlementTreatment.DEFERRED) {
            return false;
        }
        return true;
    }

    private Discovery addUpfront(List<DueEvent> events, LeavePolicyVersion version, PolicyYear year,
                                 LocalDate today, LocalDate lookbackFloor, Set<String> existingKeys) {
        LocalDate dueDate = max(year.start(), version.getEffectiveFrom());
        if (dueDate.isAfter(today) || year.end().isBefore(version.getEffectiveFrom())
                || (version.getEffectiveTo() != null && year.start().isAfter(version.getEffectiveTo()))) {
            return null;
        }
        AccrualPeriod period = new AccrualPeriod(year.start(), year.end());
        String key = LeaveAccrualLedgerService.accrualOperationKey(
                LeaveBalanceOperationType.INITIAL_ALLOCATION, version.getId(), year, period);
        if (existingKeys.contains(key)) {
            return null;
        }
        if (dueDate.isBefore(lookbackFloor)) {
            return Discovery.flagged(LeaveAccrualReasonCode.BACKLOG_EXCEEDS_LOOKBACK_WINDOW,
                    "Unprocessed upfront allocation due " + dueDate + " precedes the lookback floor " + lookbackFloor);
        }
        events.add(new DueEvent(version, year, period, dueDate, key, LeaveAccrualItemEventType.INITIAL_ALLOCATION,
                dueDate.isBefore(today.minusDays(1))));
        return null;
    }

    private Discovery addPeriodic(List<DueEvent> events, LeavePolicyVersion version, PolicyYear year,
                                  LocalDate today, LocalDate lookbackFloor, LocalDate employmentStart,
                                  Set<String> existingKeys) {
        for (AccrualPeriod period : LeavePolicyCalendar.periods(version, year)) {
            if (period.end().isAfter(today)) {
                break;
            }
            if (period.end().isBefore(version.getEffectiveFrom()) || period.end().isBefore(employmentStart)) {
                continue;
            }
            if (version.getEffectiveTo() != null && period.start().isAfter(version.getEffectiveTo())) {
                break;
            }
            String key = LeaveAccrualLedgerService.accrualOperationKey(
                    LeaveBalanceOperationType.PERIODIC_ACCRUAL, version.getId(), year, period);
            if (existingKeys.contains(key)) {
                continue;
            }
            if (period.end().isBefore(lookbackFloor)) {
                return Discovery.flagged(LeaveAccrualReasonCode.BACKLOG_EXCEEDS_LOOKBACK_WINDOW,
                        "Unprocessed accrual period ending " + period.end() + " precedes the lookback floor "
                                + lookbackFloor);
            }
            events.add(new DueEvent(version, year, period, period.end(), key,
                    LeaveAccrualItemEventType.PERIODIC_ACCRUAL, period.end().isBefore(today.minusDays(1))));
        }
        return null;
    }

    private boolean yearRulesChangeWithin(LeavePolicyVersion version, PolicyYear year,
                                          List<LeavePolicyVersion> versions) {
        for (LeavePolicyVersion other : versions) {
            if (other.getId().equals(version.getId())) {
                continue;
            }
            boolean overlapsYear = !other.getEffectiveFrom().isAfter(year.end())
                    && (other.getEffectiveTo() == null || !other.getEffectiveTo().isBefore(year.start()));
            if (overlapsYear && !EmploymentEligibilityResolver.samePolicyYearRules(version, other)) {
                return true;
            }
        }
        return false;
    }

    private static LocalDate max(LocalDate first, LocalDate second) {
        return first.isAfter(second) ? first : second;
    }

    private static LocalDate min(LocalDate first, LocalDate second) {
        return first.isBefore(second) ? first : second;
    }

    public record DueEvent(LeavePolicyVersion version, PolicyYear year, AccrualPeriod period,
                           LocalDate effectiveDate, String operationKey, LeaveAccrualItemEventType eventType,
                           boolean catchUp) {
        public UUID versionId() {
            return version.getId();
        }
    }

    public record Discovery(List<DueEvent> events, LeaveAccrualReasonCode flaggedReason, String flaggedDetail) {
        static Discovery empty() {
            return new Discovery(List.of(), null, null);
        }

        static Discovery flagged(LeaveAccrualReasonCode reason, String detail) {
            return new Discovery(List.of(), reason, detail);
        }

        public boolean flagged() {
            return flaggedReason != null;
        }
    }
}
