package com.workmark.leave.service;

import com.workmark.common.exception.ApiException;
import com.workmark.company.service.CompanyTimeZoneResolver;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.entity.EmployeeEmploymentEvent;
import com.workmark.employee.entity.EmployeeEmploymentEvent.EmploymentEventType;
import com.workmark.employee.entity.EmployeeEmploymentPeriod;
import com.workmark.employee.entity.EmployeeStatus;
import com.workmark.employee.repository.EmployeeEmploymentEventRepository;
import com.workmark.employee.repository.EmployeeEmploymentPeriodRepository;
import com.workmark.employee.repository.EmployeeRepository;
import com.workmark.leave.entity.LeaveBalanceOperationType;
import com.workmark.leave.entity.LeaveEligibilityScope;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeaveBalanceEntryRepository;
import com.workmark.leave.repository.LeaveBalanceOperationRepository;
import com.workmark.leave.repository.LeavePolicyVersionDepartmentRepository;
import com.workmark.leave.repository.LeavePolicyVersionRepository;
import com.workmark.leave.service.LeaveEntitlementCalculator.Calculation;
import com.workmark.leave.service.LeaveEntitlementCalculator.EmploymentInterval;
import com.workmark.leave.service.LeavePolicyCalendar.AccrualPeriod;
import com.workmark.leave.service.LeavePolicyCalendar.PolicyYear;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class LeaveEntitlementPreviewService {
    private static final List<LeaveBalanceOperationType> ENTITLEMENT_OPERATIONS = List.of(
            LeaveBalanceOperationType.INITIAL_ALLOCATION,
            LeaveBalanceOperationType.PERIODIC_ACCRUAL);

    private final EmployeeRepository employees;
    private final EmployeeEmploymentPeriodRepository employmentPeriods;
    private final EmployeeEmploymentEventRepository employmentEvents;
    private final LeavePolicyVersionRepository policies;
    private final LeavePolicyVersionDepartmentRepository policyDepartments;
    private final LeaveBalanceEntryRepository entries;
    private final LeaveBalanceOperationRepository operations;
    private final LeaveEntitlementCalculator calculator;
    private final CompanyTimeZoneResolver timeZones;
    private final Clock clock;

    public LeaveEntitlementPreviewService(EmployeeRepository employees,
                                          EmployeeEmploymentPeriodRepository employmentPeriods,
                                          EmployeeEmploymentEventRepository employmentEvents,
                                          LeavePolicyVersionRepository policies,
                                          LeavePolicyVersionDepartmentRepository policyDepartments,
                                          LeaveBalanceEntryRepository entries,
                                          LeaveBalanceOperationRepository operations,
                                          LeaveEntitlementCalculator calculator,
                                          CompanyTimeZoneResolver timeZones, Clock clock) {
        this.employees = employees;
        this.employmentPeriods = employmentPeriods;
        this.employmentEvents = employmentEvents;
        this.policies = policies;
        this.policyDepartments = policyDepartments;
        this.entries = entries;
        this.operations = operations;
        this.calculator = calculator;
        this.timeZones = timeZones;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public EntitlementPreview previewEmployee(UUID companyId, UUID employeeId, LeaveType leaveType) {
        ZoneId zone = timeZones.zoneFor(companyId);
        return previewEmployee(companyId, employeeId, leaveType, LocalDate.now(clock.withZone(zone)));
    }

    @Transactional(readOnly = true)
    public EntitlementPreview previewEmployee(UUID companyId, UUID employeeId, LeaveType leaveType,
                                              LocalDate asOfDate) {
        Employee employee = employees.findByIdAndCompanyId(employeeId, companyId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Employee not found"));
        List<LeavePolicyVersion> versions = policies
                .findAllByCompanyIdAndLeaveTypeOrderByVersionDesc(companyId, leaveType).stream()
                .filter(LeavePolicyVersion::isActive)
                .filter(LeavePolicyVersion::isEligibilityFinalized)
                .filter(policy -> !policy.getEffectiveFrom().isAfter(asOfDate))
                .filter(policy -> policy.getEffectiveTo() == null || !policy.getEffectiveTo().isBefore(asOfDate))
                .sorted(Comparator.comparing(LeavePolicyVersion::getEffectiveFrom))
                .toList();
        if (leaveType == LeaveType.UNPAID) {
            return emptyPreview(companyId, employeeId, leaveType, asOfDate, PreviewStatus.UNPAID_EXCLUDED);
        }
        Optional<LeavePolicyVersion> anchor = versions.stream()
                .max(Comparator.comparing(LeavePolicyVersion::getEffectiveFrom)
                        .thenComparingInt(LeavePolicyVersion::getVersion));
        if (anchor.isEmpty()) {
            return emptyPreview(companyId, employeeId, leaveType, asOfDate, PreviewStatus.NO_EFFECTIVE_POLICY);
        }
        PolicyYear year = LeavePolicyCalendar.yearContaining(anchor.get(), asOfDate);
        List<LeavePolicyVersion> yearVersions = policies
                .findAllByCompanyIdAndLeaveTypeOrderByVersionDesc(companyId, leaveType).stream()
                .filter(LeavePolicyVersion::isActive)
                .filter(LeavePolicyVersion::isEligibilityFinalized)
                .filter(policy -> !policy.getEffectiveFrom().isAfter(asOfDate))
                .filter(policy -> !policy.getEffectiveFrom().isAfter(year.end()))
                .filter(policy -> policy.getEffectiveTo() == null || !policy.getEffectiveTo().isBefore(year.start()))
                .sorted(Comparator.comparing(LeavePolicyVersion::getEffectiveFrom))
                .toList();
        if (yearVersions.stream().anyMatch(version -> !samePolicyYearRules(anchor.get(), version))) {
            return new EntitlementPreview(companyId, employeeId, leaveType, asOfDate, year,
                    PreviewStatus.POLICY_YEAR_CHANGE_REQUIRES_RECONCILIATION, List.of(),
                    availableBalance(companyId, employeeId, leaveType, clock.instant()),
                    legacyNetBalance(companyId, employeeId, leaveType),
                    nextExpectedAccrualDate(anchor.get(), year, asOfDate));
        }
        EmploymentSnapshot employment = employmentSnapshot(companyId, employee, asOfDate);
        if (employment.status() != PreviewStatus.READY) {
            return new EntitlementPreview(companyId, employeeId, leaveType, asOfDate, year,
                    employment.status(), List.of(),
                    availableBalance(companyId, employeeId, leaveType, asOfInstant(companyId, asOfDate)),
                    legacyNetBalance(companyId, employeeId, leaveType),
                    nextExpectedAccrualDate(anchor.get(), year, asOfDate));
        }
        BigDecimal currentBalance = availableBalance(companyId, employeeId, leaveType,
                asOfInstant(companyId, asOfDate));
        List<PolicyCalculation> calculations = new ArrayList<>();
        for (LeavePolicyVersion policy : yearVersions) {
            if (!eligibleForPolicy(companyId, employee, policy)) {
                continue;
            }
            AccrualPeriod period = selectedPeriod(policy, year, asOfDate);
            BigDecimal earned = operations.sumEarnedEntitlementAsOf(companyId, employeeId, leaveType,
                    policy.getId(), year.start(), ENTITLEMENT_OPERATIONS, asOfInstant(companyId, asOfDate));
            if (earned == null) {
                earned = BigDecimal.ZERO;
            }
            Calculation calculation = calculator.calculate(policy, employment.joiningDate(),
                    employment.intervals(), year, period, asOfDate, earned, currentBalance);
            calculations.add(new PolicyCalculation(policy.getId(), policy.getVersion(), calculation));
        }
        PreviewStatus status = calculations.isEmpty() ? PreviewStatus.NOT_ELIGIBLE : PreviewStatus.READY;
        return new EntitlementPreview(companyId, employeeId, leaveType, asOfDate, year, status,
                List.copyOf(calculations), currentBalance, legacyNetBalance(companyId, employeeId, leaveType),
                nextExpectedAccrualDate(anchor.get(), year, asOfDate));
    }

    @Transactional(readOnly = true)
    public Page<EntitlementPreview> previewCompany(UUID companyId, LeaveType leaveType, int page, int size,
                                                  LocalDate asOfDate) {
        if (page < 0 || size < 1) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Page must be non-negative and size must be positive");
        }
        Page<Employee> employeesPage = employees.findAllByCompanyId(companyId,
                PageRequest.of(page, Math.min(size, 100)));
        return employeesPage.map(employee -> previewEmployee(
                companyId, employee.getId(), leaveType, asOfDate));
    }

    @Transactional(readOnly = true)
    public ReconciliationAssessment dryRunReconciliation(UUID companyId, UUID employeeId, LeaveType leaveType) {
        EntitlementPreview preview = previewEmployee(companyId, employeeId, leaveType);
        BigDecimal legacyNet = preview.legacyUntrackedNetBalance();
        boolean hasUntrackedHistory = entries.hasUntrackedEntries(companyId, employeeId, leaveType.name());
        boolean hasManualAdjustments = operations.existsByCompanyIdAndEmployeeIdAndLeaveTypeAndOperationTypeIn(
                companyId, employeeId, leaveType, List.of(
                        LeaveBalanceOperationType.MANUAL_ADJUSTMENT,
                        LeaveBalanceOperationType.POLICY_ADJUSTMENT,
                        LeaveBalanceOperationType.ELIGIBILITY_ADJUSTMENT));
        return new ReconciliationAssessment(companyId, employeeId, leaveType, preview.status(),
                preview.policyYear(), preview.policyCalculations(), legacyNet, hasUntrackedHistory,
                hasManualAdjustments,
                hasUntrackedHistory || hasManualAdjustments
                        || preview.status() == PreviewStatus.MISSING_EMPLOYMENT_HISTORY
                        || preview.status() == PreviewStatus.AMBIGUOUS_EMPLOYMENT_HISTORY
                        || preview.status() == PreviewStatus.POLICY_YEAR_CHANGE_REQUIRES_RECONCILIATION);
    }

    private EmploymentSnapshot employmentSnapshot(UUID companyId, Employee employee, LocalDate asOfDate) {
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
        if (eventStatus != null && employee.getStatus() != eventStatus
                && !LocalDate.now(clock.withZone(timeZones.zoneFor(companyId))).isAfter(asOfDate)) {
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
        return new EmploymentSnapshot(joiningDate, List.copyOf(intervals), PreviewStatus.READY);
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

    private boolean eligibleForPolicy(UUID companyId, Employee employee, LeavePolicyVersion policy) {
        if (policy.getEligibilityScope() == LeaveEligibilityScope.ALL_EMPLOYEES) {
            return true;
        }
        if (employee.getDepartmentId() == null) {
            return false;
        }
        return policyDepartments.findAllByCompanyIdAndPolicyVersionId(companyId, policy.getId()).stream()
                .anyMatch(scope -> scope.getDepartmentId().equals(employee.getDepartmentId()));
    }

    private AccrualPeriod selectedPeriod(LeavePolicyVersion policy, PolicyYear year, LocalDate asOfDate) {
        if (policy.getCreditMethod() == com.workmark.leave.entity.LeaveCreditMethod.UPFRONT) {
            return new AccrualPeriod(year.start(), year.end());
        }
        List<AccrualPeriod> periods = LeavePolicyCalendar.periods(policy, year);
        return periods.stream()
                .filter(period -> !period.start().isAfter(asOfDate) && !period.end().isBefore(asOfDate))
                .findFirst()
                .orElseGet(() -> LeavePolicyCalendar.periods(policy, year).stream()
                        .filter(period -> !period.end().isAfter(asOfDate))
                        .reduce((first, second) -> second)
                        .orElseGet(() -> LeavePolicyCalendar.periods(policy, year).get(0)));
    }

    private LocalDate nextExpectedAccrualDate(LeavePolicyVersion policy, PolicyYear year, LocalDate asOfDate) {
        if (policy.getCreditMethod() == com.workmark.leave.entity.LeaveCreditMethod.UPFRONT) {
            return year.end().plusDays(1);
        }
        return LeavePolicyCalendar.periods(policy, year).stream()
                .filter(period -> period.end().isAfter(asOfDate))
                .map(AccrualPeriod::end)
                .findFirst()
                .orElseGet(() -> LeavePolicyCalendar.yearContaining(policy, year.end().plusDays(1)).start());
    }

    private boolean samePolicyYearRules(LeavePolicyVersion first, LeavePolicyVersion second) {
        return first.getPolicyYearType() == second.getPolicyYearType()
                && first.getPolicyYearStartMonth() == second.getPolicyYearStartMonth()
                && first.getPolicyYearStartDay() == second.getPolicyYearStartDay();
    }

    private BigDecimal availableBalance(UUID companyId, UUID employeeId, LeaveType leaveType, java.time.Instant asOf) {
        BigDecimal balance = entries.balance(companyId, employeeId, leaveType.name(), asOf);
        return balance == null ? BigDecimal.ZERO : balance;
    }

    private java.time.Instant asOfInstant(UUID companyId, LocalDate asOfDate) {
        ZoneId zone = timeZones.zoneFor(companyId);
        LocalDate today = LocalDate.now(clock.withZone(zone));
        if (today.equals(asOfDate)) {
            return clock.instant();
        }
        return asOfDate.plusDays(1).atStartOfDay(zone).minusNanos(1).toInstant();
    }

    private BigDecimal legacyNetBalance(UUID companyId, UUID employeeId, LeaveType leaveType) {
        BigDecimal balance = entries.untrackedBalance(companyId, employeeId, leaveType.name());
        return balance == null ? BigDecimal.ZERO : balance;
    }

    private EntitlementPreview emptyPreview(UUID companyId, UUID employeeId, LeaveType leaveType,
                                            LocalDate asOfDate, PreviewStatus status) {
        return new EntitlementPreview(companyId, employeeId, leaveType, asOfDate, null, status,
                List.of(), availableBalance(companyId, employeeId, leaveType, asOfInstant(companyId, asOfDate)),
                legacyNetBalance(companyId, employeeId, leaveType), null);
    }

    public record PolicyCalculation(UUID policyVersionId, int policyVersion, Calculation calculation) {}

    public record EntitlementPreview(UUID companyId, UUID employeeId, LeaveType leaveType, LocalDate asOfDate,
                                     PolicyYear policyYear, PreviewStatus status,
                                     List<PolicyCalculation> policyCalculations, BigDecimal availableBalanceDays,
                                     BigDecimal legacyUntrackedNetBalance, LocalDate nextExpectedAccrualDate) {}

    public record ReconciliationAssessment(UUID companyId, UUID employeeId, LeaveType leaveType,
                                           PreviewStatus status, PolicyYear policyYear,
                                           List<PolicyCalculation> policyCalculations,
                                           BigDecimal legacyUntrackedNetBalance,
                                           boolean hasUntrackedLedgerHistory, boolean hasManualAdjustments,
                                           boolean requiresManualReview) {}

    public enum PreviewStatus {
        READY,
        NO_EFFECTIVE_POLICY,
        UNPAID_EXCLUDED,
        NOT_ELIGIBLE,
        MISSING_EMPLOYMENT_HISTORY,
        AMBIGUOUS_EMPLOYMENT_HISTORY,
        POLICY_YEAR_CHANGE_REQUIRES_RECONCILIATION
    }

    private record EmploymentSnapshot(LocalDate joiningDate, List<EmploymentInterval> intervals,
                                      PreviewStatus status) {
        private static EmploymentSnapshot missing() {
            return new EmploymentSnapshot(null, List.of(), PreviewStatus.MISSING_EMPLOYMENT_HISTORY);
        }

        private static EmploymentSnapshot ambiguous() {
            return new EmploymentSnapshot(null, List.of(), PreviewStatus.AMBIGUOUS_EMPLOYMENT_HISTORY);
        }
    }
}
