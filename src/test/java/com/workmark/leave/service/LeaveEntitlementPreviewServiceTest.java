package com.workmark.leave.service;

import com.workmark.employee.entity.Employee;
import com.workmark.employee.entity.EmployeeEmploymentEvent;
import com.workmark.employee.entity.EmployeeEmploymentEvent.EmploymentEventType;
import com.workmark.employee.entity.EmployeeEmploymentPeriod;
import com.workmark.employee.entity.EmployeeStatus;
import com.workmark.employee.repository.EmployeeEmploymentEventRepository;
import com.workmark.employee.repository.EmployeeEmploymentPeriodRepository;
import com.workmark.employee.repository.EmployeeRepository;
import com.workmark.leave.entity.LeaveAccrualFrequency;
import com.workmark.leave.entity.LeaveCreditMethod;
import com.workmark.leave.entity.LeaveEligibilityScope;
import com.workmark.leave.entity.LeaveJoiningDateRule;
import com.workmark.leave.entity.LeavePolicyRoundingMode;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeavePolicyYearType;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeaveBalanceEntryRepository;
import com.workmark.leave.repository.LeaveBalanceOperationRepository;
import com.workmark.leave.repository.LeavePolicyVersionDepartmentRepository;
import com.workmark.leave.repository.LeavePolicyVersionRepository;
import com.workmark.company.service.CompanyTimeZoneResolver;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LeaveEntitlementPreviewServiceTest {
    private final EmployeeRepository employees = mock(EmployeeRepository.class);
    private final EmployeeEmploymentPeriodRepository employmentPeriods =
            mock(EmployeeEmploymentPeriodRepository.class);
    private final EmployeeEmploymentEventRepository employmentEvents =
            mock(EmployeeEmploymentEventRepository.class);
    private final LeavePolicyVersionRepository policies = mock(LeavePolicyVersionRepository.class);
    private final LeavePolicyVersionDepartmentRepository policyDepartments =
            mock(LeavePolicyVersionDepartmentRepository.class);
    private final LeaveBalanceEntryRepository entries = mock(LeaveBalanceEntryRepository.class);
    private final LeaveBalanceOperationRepository operations = mock(LeaveBalanceOperationRepository.class);
    private final CompanyTimeZoneResolver timeZones = mock(CompanyTimeZoneResolver.class);
    private final LeaveEntitlementCalculator calculator = new LeaveEntitlementCalculator();
    private final Clock clock = Clock.fixed(Instant.parse("2025-01-31T12:00:00Z"), ZoneOffset.UTC);

    @Test
    void previewCalculatesEntitlementWithoutWritingLedgerOrHistory() {
        UUID companyId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        LocalDate joiningDate = LocalDate.of(2025, 1, 1);
        LocalDate asOfDate = LocalDate.of(2025, 1, 31);
        Employee employee = new Employee(companyId, "E-1", "Preview", "Employee",
                "preview@example.com", null, null, null, null, joiningDate);
        UUID employeeId = employee.getId();
        LeavePolicyVersion policy = new LeavePolicyVersion(UUID.randomUUID(), companyId, LeaveType.CASUAL, 1,
                BigDecimal.valueOf(24), LeaveAccrualFrequency.MONTHLY, LeaveCreditMethod.PERIODIC, true,
                LeavePolicyYearType.CALENDAR, 1, 1, LocalDate.of(2025, 1, 1), null,
                LeaveJoiningDateRule.PRORATE, null, null, LeavePolicyRoundingMode.HALF_UP, 2,
                null, BigDecimal.ZERO, 0, false, true, false,
                LeaveEligibilityScope.ALL_EMPLOYEES, false, true, actorId);
        when(employees.findByIdAndCompanyId(employeeId, companyId)).thenReturn(
                java.util.Optional.of(employee));
        when(policies.findAllByCompanyIdAndLeaveTypeOrderByVersionDesc(companyId, LeaveType.CASUAL))
                .thenReturn(List.of(policy));
        when(employmentEvents.findAllByCompanyIdAndEmployeeIdOrderByEffectiveOnAscCreatedAtAsc(
                companyId, employeeId)).thenReturn(List.of(new EmployeeEmploymentEvent(companyId, employeeId,
                EmploymentEventType.HIRED, joiningDate, null, EmployeeStatus.ACTIVE,
                null, joiningDate, actorId, "Hire")));
        when(employmentPeriods.findAllByCompanyIdAndEmployeeIdOrderByEffectiveFromAsc(companyId, employeeId))
                .thenReturn(List.of(new EmployeeEmploymentPeriod(companyId, employeeId, joiningDate,
                        actorId, "Hire")));
        when(operations.sumEarnedEntitlement(companyId, employeeId, LeaveType.CASUAL,
                policy.getId(), LocalDate.of(2025, 1, 1), List.of(
                        com.workmark.leave.entity.LeaveBalanceOperationType.INITIAL_ALLOCATION,
                        com.workmark.leave.entity.LeaveBalanceOperationType.PERIODIC_ACCRUAL)))
                .thenReturn(BigDecimal.ZERO);
        when(entries.balance(companyId, employeeId, LeaveType.CASUAL.name(),
                LocalDate.of(2025, 2, 1).atStartOfDay(ZoneOffset.UTC).minusNanos(1).toInstant()))
                .thenReturn(BigDecimal.ZERO);
        when(entries.untrackedBalance(companyId, employeeId, LeaveType.CASUAL.name()))
                .thenReturn(BigDecimal.ZERO);
        when(timeZones.zoneFor(companyId)).thenReturn(ZoneOffset.UTC);
        LeaveEntitlementPreviewService service = new LeaveEntitlementPreviewService(employees,
                policies, policyDepartments, entries, operations, calculator, timeZones, clock,
                new EmploymentEligibilityResolver(employmentPeriods, employmentEvents, timeZones, clock));

        LeaveEntitlementPreviewService.EntitlementPreview preview = service.previewEmployee(
                companyId, employeeId, LeaveType.CASUAL, asOfDate);

        assertEquals(LeaveEntitlementPreviewService.PreviewStatus.READY, preview.status());
        assertEquals(new BigDecimal("2.04"),
                preview.policyCalculations().get(0).calculation().creditDueDays());
        verify(entries, never()).save(any());
        verify(operations, never()).save(any());
        verify(employmentEvents, never()).save(any());
        verify(employmentPeriods, never()).save(any());
    }
}
