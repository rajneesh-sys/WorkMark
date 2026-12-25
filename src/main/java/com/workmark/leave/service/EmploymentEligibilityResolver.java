package com.workmark.leave.service;

import com.workmark.company.service.CompanyTimeZoneResolver;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.entity.EmployeeEmploymentEvent;
import com.workmark.employee.entity.EmployeeEmploymentEvent.EmploymentEventType;
import com.workmark.employee.entity.EmployeeEmploymentPeriod;
import com.workmark.employee.entity.EmployeeStatus;
import com.workmark.employee.repository.EmployeeEmploymentEventRepository;
import com.workmark.employee.repository.EmployeeEmploymentPeriodRepository;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.service.LeaveEntitlementCalculator.EmploymentInterval;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Resolves the audited employment history of an employee into calculator intervals. Shared by the
 * read-only preview and the Phase 3 scheduler so both apply identical missing/ambiguous rules and
 * never infer intervals from current account or employee state.
 */
@Component
public class EmploymentEligibilityResolver {
    private final EmployeeEmploymentPeriodRepository employmentPeriods;
    private final EmployeeEmploymentEventRepository employmentEvents;
    private final CompanyTimeZoneResolver timeZones;
    private final Clock clock;

    public EmploymentEligibilityResolver(EmployeeEmploymentPeriodRepository employmentPeriods,
                                         EmployeeEmploymentEventRepository employmentEvents,
                                         CompanyTimeZoneResolver timeZones, Clock clock) {
        this.employmentPeriods = employmentPeriods;
        this.employmentEvents = employmentEvents;
        this.timeZones = timeZones;
        this.clock = clock;
    }

    public EmploymentSnapshot snapshot(UUID companyId, Employee employee, LocalDate asOfDate) {
        return snapshot(companyId, employee, asOfDate, LocalDate.now(clock.withZone(timeZones.zoneFor(companyId))));
    }

    public EmploymentSnapshot snapshot(UUID companyId, Employee employee, LocalDate asOfDate, LocalDate today) {
        List<EmployeeEmploymentEvent> events = employmentEvents
                .findAllByCompanyIdAndEmployeeIdOrderByEffectiveOnAscCreatedAtAsc(companyId, employee.getId());
        Optional<EmployeeEmploymentEvent> hire = events.stream()
                .filter(event -> event.getEventType() == EmploymentEventType.HIRED)
                .min(Comparator.comparing(EmployeeEmploymentEvent::getEffectiveOn));
        if (hire.isEmpty()) {
            return EmploymentSnapshot.missing();
        }
        List<EmployeeEmploymentPeriod> persisted = employmentPeriods
                .findAllByCompanyIdAndEmployeeIdOrderByEffectiveFromAsc(companyId, employee.getId());
        if (persisted.isEmpty()) {
            return EmploymentSnapshot.missing();
        }
        LocalDate joiningDate = hire.get().getNewJoiningDate() == null
                ? employee.getJoiningDate() : hire.get().getNewJoiningDate();
        for (EmployeeEmploymentEvent event : events) {
            if (event.getEventType() == EmploymentEventType.JOINING_DATE_CORRECTED
                    && !event.getEffectiveOn().isAfter(asOfDate)) {
                joiningDate = event.getNewJoiningDate();
            }
        }
        List<EmploymentInterval> intervals = new ArrayList<>();
        for (int i = 0; i < persisted.size(); i++) {
            EmployeeEmploymentPeriod period = persisted.get(i);
            LocalDate start = i == 0 ? joiningDate : period.getEffectiveFrom();
            LocalDate endExclusive = period.getEffectiveTo();
            if (endExclusive != null && !endExclusive.isAfter(start)) {
                if (endExclusive.equals(start)) {
                    continue;
                }
                return EmploymentSnapshot.ambiguous();
            }
            intervals.add(new EmploymentInterval(start, endExclusive));
        }
        EmployeeStatus eventStatus = statusAt(events, asOfDate);
        if (eventStatus != null && employee.getStatus() != eventStatus && !today.isAfter(asOfDate)) {
            return EmploymentSnapshot.ambiguous();
        }
        try {
            for (int i = 1; i < intervals.size(); i++) {
                LocalDate previousEnd = intervals.get(i - 1).endExclusive();
                if (intervals.get(i).start().isBefore(previousEnd)) {
                    return EmploymentSnapshot.ambiguous();
                }
            }
        } catch (IllegalArgumentException exception) {
            return EmploymentSnapshot.ambiguous();
        }
        return new EmploymentSnapshot(joiningDate, List.copyOf(intervals), Status.READY);
    }

    public static boolean samePolicyYearRules(LeavePolicyVersion first, LeavePolicyVersion second) {
        return first.getPolicyYearType() == second.getPolicyYearType()
                && first.getPolicyYearStartMonth() == second.getPolicyYearStartMonth()
                && first.getPolicyYearStartDay() == second.getPolicyYearStartDay();
    }

    private EmployeeStatus statusAt(List<EmployeeEmploymentEvent> events, LocalDate asOfDate) {
        EmployeeStatus status = null;
        for (EmployeeEmploymentEvent event : events) {
            if (event.getEffectiveOn().isAfter(asOfDate)) {
                break;
            }
            if (event.getEventType() == EmploymentEventType.HIRED
                    || event.getEventType() == EmploymentEventType.DEACTIVATED
                    || event.getEventType() == EmploymentEventType.REACTIVATED) {
                status = event.getNewStatus();
            }
        }
        return status;
    }

    public enum Status { READY, MISSING, AMBIGUOUS }

    public record EmploymentSnapshot(LocalDate joiningDate, List<EmploymentInterval> intervals, Status status) {
        static EmploymentSnapshot missing() {
            return new EmploymentSnapshot(null, List.of(), Status.MISSING);
        }

        static EmploymentSnapshot ambiguous() {
            return new EmploymentSnapshot(null, List.of(), Status.AMBIGUOUS);
        }

        public boolean ready() {
            return status == Status.READY;
        }
    }
}
