package com.workmark.employee.service;

import com.workmark.employee.entity.Employee;
import com.workmark.employee.entity.EmployeeEmploymentEvent;
import com.workmark.employee.entity.EmployeeEmploymentPeriod;
import com.workmark.employee.entity.EmployeeStatus;
import com.workmark.employee.repository.EmployeeEmploymentEventRepository;
import com.workmark.employee.repository.EmployeeEmploymentPeriodRepository;
import com.workmark.company.service.CompanyTimeZoneResolver;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

@Service
public class EmployeeEmploymentService {
    private final EmployeeEmploymentPeriodRepository periods;
    private final EmployeeEmploymentEventRepository events;
    private final CompanyTimeZoneResolver timeZones;
    private final Clock clock;

    public EmployeeEmploymentService(EmployeeEmploymentPeriodRepository periods,
                                     EmployeeEmploymentEventRepository events,
                                     CompanyTimeZoneResolver timeZones, Clock clock) {
        this.periods = periods;
        this.events = events;
        this.timeZones = timeZones;
        this.clock = clock;
    }

    @Transactional
    public void registerHire(Employee employee, UUID actorId, String reason) {
        LocalDate joiningDate = employee.getJoiningDate();
        periods.save(new EmployeeEmploymentPeriod(employee.getCompanyId(), employee.getId(),
                joiningDate, actorId, reason));
        events.save(new EmployeeEmploymentEvent(employee.getCompanyId(), employee.getId(),
                EmployeeEmploymentEvent.EmploymentEventType.HIRED, joiningDate, null, EmployeeStatus.ACTIVE,
                null, joiningDate, actorId, reason));
    }

    @Transactional
    public void changeStatus(Employee employee, EmployeeStatus previousStatus, EmployeeStatus newStatus,
                             UUID actorId) {
        if (previousStatus == newStatus) {
            return;
        }
        LocalDate effectiveOn = LocalDate.now(clock.withZone(timeZones.zoneFor(employee.getCompanyId())));
        if (previousStatus == EmployeeStatus.ACTIVE) {
            periods.findOpenForUpdate(employee.getCompanyId(), employee.getId()).ifPresent(period ->
                    period.closeOn(effectiveOn.isBefore(period.getEffectiveFrom())
                            ? period.getEffectiveFrom() : effectiveOn));
        } else {
            LocalDate periodStart = effectiveOn.isBefore(employee.getJoiningDate())
                    ? employee.getJoiningDate() : effectiveOn;
            periods.save(new EmployeeEmploymentPeriod(employee.getCompanyId(), employee.getId(),
                    periodStart, actorId, "Employment reactivated by an authorized company staff member"));
        }
        EmployeeEmploymentEvent.EmploymentEventType eventType = newStatus == EmployeeStatus.INACTIVE
                ? EmployeeEmploymentEvent.EmploymentEventType.DEACTIVATED
                : EmployeeEmploymentEvent.EmploymentEventType.REACTIVATED;
        events.save(new EmployeeEmploymentEvent(employee.getCompanyId(), employee.getId(), eventType,
                effectiveOn, previousStatus, newStatus, null, null, actorId,
                newStatus == EmployeeStatus.INACTIVE
                        ? "Employment deactivated by an authorized company staff member"
                        : "Employment reactivated by an authorized company staff member"));
    }

    @Transactional
    public void correctJoiningDate(Employee employee, LocalDate newJoiningDate, UUID actorId, String reason) {
        LocalDate effectiveOn = LocalDate.now(clock.withZone(timeZones.zoneFor(employee.getCompanyId())));
        events.save(new EmployeeEmploymentEvent(employee.getCompanyId(), employee.getId(),
                EmployeeEmploymentEvent.EmploymentEventType.JOINING_DATE_CORRECTED, effectiveOn,
                null, null, employee.getJoiningDate(), newJoiningDate, actorId, reason.trim()));
    }
}
