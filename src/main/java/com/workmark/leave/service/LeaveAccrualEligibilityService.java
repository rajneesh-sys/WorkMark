package com.workmark.leave.service;

import com.workmark.common.exception.ApiException;
import com.workmark.company.service.CompanyTimeZoneResolver;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.repository.EmployeeRepository;
import com.workmark.leave.entity.LeaveAccrualEligibility;
import com.workmark.leave.entity.LeaveAccrualEligibilityEvent;
import com.workmark.leave.entity.LeaveAccrualEligibilitySource;
import com.workmark.leave.entity.LeaveAccrualEligibilityStatus;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeaveAccrualEligibilityEventRepository;
import com.workmark.leave.repository.LeaveAccrualEligibilityRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.sql.Timestamp;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class LeaveAccrualEligibilityService {
    private static final List<LeaveType> PAID_LEAVE_TYPES = List.of(
            LeaveType.CASUAL, LeaveType.SICK, LeaveType.EARNED);

    private final LeaveAccrualEligibilityRepository eligibility;
    private final LeaveAccrualEligibilityEventRepository events;
    private final EmployeeRepository employees;
    private final CompanyTimeZoneResolver timeZones;
    private final Clock clock;
    private final JdbcTemplate jdbc;

    public LeaveAccrualEligibilityService(LeaveAccrualEligibilityRepository eligibility,
                                          LeaveAccrualEligibilityEventRepository events,
                                          EmployeeRepository employees,
                                          CompanyTimeZoneResolver timeZones,
                                          Clock clock,
                                          JdbcTemplate jdbc) {
        this.eligibility = eligibility;
        this.events = events;
        this.employees = employees;
        this.timeZones = timeZones;
        this.clock = clock;
        this.jdbc = jdbc;
    }

    @Transactional
    public void registerIndividualHire(Employee employee, UUID actorId) {
        register(employee, actorId, false);
    }

    @Transactional
    public void registerBulkImport(Employee employee, UUID actorId) {
        register(employee, actorId, true);
    }

    @Transactional(readOnly = true)
    public LeaveAccrualEligibilityStatus status(UUID companyId, UUID employeeId, LeaveType leaveType) {
        return eligibility.findByCompanyIdAndEmployeeIdAndLeaveType(companyId, employeeId, leaveType)
                .map(LeaveAccrualEligibility::getStatus)
                .orElse(LeaveAccrualEligibilityStatus.PENDING);
    }

    @Transactional
    public LeaveAccrualEligibility markReconciled(UUID companyId, UUID employeeId, LeaveType leaveType,
                                                   UUID reviewerId, String reason) {
        LeaveAccrualEligibility row = eligibility.findForUpdate(companyId, employeeId, leaveType)
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,
                        "Employee accrual eligibility has not been initialized"));
        if (row.getStatus() != LeaveAccrualEligibilityStatus.PENDING) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Only pending employee eligibility can be reconciled");
        }
        row.transition(LeaveAccrualEligibilityStatus.RECONCILED, LeaveAccrualEligibilitySource.REVIEW,
                reason, reviewerId, clock.instant());
        LeaveAccrualEligibility saved = eligibility.saveAndFlush(row);
        events.save(new LeaveAccrualEligibilityEvent(companyId, employeeId, leaveType,
                LeaveAccrualEligibilityStatus.PENDING, LeaveAccrualEligibilityStatus.RECONCILED,
                LeaveAccrualEligibilitySource.REVIEW, reviewerId, reason));
        return saved;
    }

    @Transactional
    public void invalidateForEmployeeChange(UUID companyId, UUID employeeId, UUID actorId, String reason) {
        employees.findForUpdateByIdAndCompanyId(employeeId, companyId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Employee not found"));
        for (LeaveType leaveType : PAID_LEAVE_TYPES) {
            invalidate(companyId, employeeId, leaveType, actorId, reason);
        }
    }

    @Transactional
    public void invalidateForPolicyChange(UUID companyId, LeaveType leaveType, UUID actorId, String reason) {
        for (LeaveAccrualEligibility row : eligibility.findAllByCompanyIdAndLeaveTypeAndStatus(
                companyId, leaveType, LeaveAccrualEligibilityStatus.RECONCILED)) {
            invalidate(row.getCompanyId(), row.getEmployeeId(), row.getLeaveType(), actorId, reason);
        }
    }

    private void register(Employee employee, UUID actorId, boolean bulkImport) {
        Timestamp cutoverTimestamp = jdbc.queryForObject(
                "select cutover_at from leave_accrual_rollout_configuration where id = 1",
                Timestamp.class);
        Instant cutover = Objects.requireNonNull(cutoverTimestamp,
                "The leave accrual rollout cutover record is required").toInstant();
        LocalDate today = LocalDate.now(clock.withZone(timeZones.zoneFor(employee.getCompanyId())));
        boolean verifiedNewHire = !bulkImport
                && employee.getCreatedAt() != null
                && employee.getCreatedAt().isAfter(cutover)
                && !employee.getJoiningDate().isBefore(today);
        LeaveAccrualEligibilitySource source = bulkImport
                ? LeaveAccrualEligibilitySource.BULK_IMPORT
                : LeaveAccrualEligibilitySource.VERIFIED_HIRE;
        LeaveAccrualEligibilityStatus initialStatus = verifiedNewHire
                ? LeaveAccrualEligibilityStatus.VERIFIED_NEW_HIRE
                : LeaveAccrualEligibilityStatus.PENDING;
        String reason = bulkImport
                ? "Bulk-imported employees require explicit reconciliation regardless of joining date"
                : verifiedNewHire
                    ? "Created through the verified individual hire flow after accrual cutover"
                    : "Historical joining date requires authorized reconciliation";
        for (LeaveType leaveType : PAID_LEAVE_TYPES) {
            LeaveAccrualEligibility row = eligibility.saveAndFlush(new LeaveAccrualEligibility(
                    employee.getCompanyId(), employee.getId(), leaveType, initialStatus, source, reason));
            events.save(new LeaveAccrualEligibilityEvent(employee.getCompanyId(), employee.getId(), leaveType,
                    null, initialStatus, source, actorId, reason));
        }
    }

    private void invalidate(UUID companyId, UUID employeeId, LeaveType leaveType,
                            UUID actorId, String reason) {
        LeaveAccrualEligibility row = eligibility.findForUpdate(companyId, employeeId, leaveType).orElse(null);
        if (row == null || (row.getStatus() != LeaveAccrualEligibilityStatus.RECONCILED
                && row.getStatus() != LeaveAccrualEligibilityStatus.VERIFIED_NEW_HIRE)) {
            return;
        }
        LeaveAccrualEligibilityStatus previous = row.getStatus();
        row.transition(LeaveAccrualEligibilityStatus.PENDING, LeaveAccrualEligibilitySource.INVALIDATION,
                reason, null, null);
        eligibility.saveAndFlush(row);
        events.save(new LeaveAccrualEligibilityEvent(companyId, employeeId, leaveType, previous,
                LeaveAccrualEligibilityStatus.PENDING, LeaveAccrualEligibilitySource.INVALIDATION,
                actorId, reason));
    }
}
