package com.workmark.leave.scheduler;

import com.workmark.employee.entity.Employee;
import com.workmark.leave.entity.LeaveAccrualEligibility;
import com.workmark.leave.entity.LeaveAccrualEligibilitySource;
import com.workmark.leave.entity.LeaveAccrualEligibilityStatus;
import com.workmark.leave.entity.LeaveAccrualFrequency;
import com.workmark.leave.entity.LeaveBalanceOperationType;
import com.workmark.leave.entity.LeaveCreditMethod;
import com.workmark.leave.entity.LeaveEligibilityScope;
import com.workmark.leave.entity.LeaveExcessEntitlementTreatment;
import com.workmark.leave.entity.LeaveJoiningDateRule;
import com.workmark.leave.entity.LeavePolicyRoundingMode;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeavePolicyYearType;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeaveAccrualEligibilityRepository;
import com.workmark.leave.repository.LeaveBalanceEntryRepository;
import com.workmark.leave.repository.LeaveBalanceOperationRepository;
import com.workmark.leave.service.EmploymentEligibilityResolver;
import com.workmark.leave.service.EmploymentEligibilityResolver.EmploymentSnapshot;
import com.workmark.leave.service.LeaveAccrualLedgerService;
import com.workmark.leave.service.LeaveDeferredEntitlementService;
import com.workmark.leave.service.LeaveEntitlementCalculator;
import com.workmark.leave.service.LeaveEntitlementCalculator.EmploymentInterval;
import com.workmark.leave.service.LeavePolicyCalendar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LeaveAccrualEmployeeProcessorTest {
    @Test
    void dryRunAllowsDisabledAllocationAndSimulatesWithinEmployeeBudget() {
        UUID companyId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        LocalDate joiningDate = LocalDate.of(2024, 1, 15);
        LocalDate today = LocalDate.of(2024, 3, 31);
        Employee employee = new Employee(companyId, "E-1", "Test", "Employee",
                "test@example.com", null, null, null, null, joiningDate);
        LeavePolicyVersion policy = new LeavePolicyVersion(UUID.randomUUID(), companyId, LeaveType.CASUAL, 1,
                new BigDecimal("24.00"), LeaveAccrualFrequency.MONTHLY, LeaveCreditMethod.PERIODIC,
                true, LeavePolicyYearType.CALENDAR, 1, 1, LocalDate.of(2024, 1, 1), null,
                LeaveJoiningDateRule.PRORATE, null, null, LeavePolicyRoundingMode.HALF_UP, 2,
                null, BigDecimal.ZERO, 0, false, false, false, LeaveEligibilityScope.ALL_EMPLOYEES,
                LeaveExcessEntitlementTreatment.UNSPECIFIED, null, null, null, false, true, actorId);
        LeaveAccrualEligibilityRepository eligibility = mock(LeaveAccrualEligibilityRepository.class);
        for (LeaveType type : List.of(LeaveType.CASUAL, LeaveType.SICK, LeaveType.EARNED)) {
            when(eligibility.findByCompanyIdAndEmployeeIdAndLeaveType(companyId, employee.getId(), type))
                    .thenReturn(Optional.of(new LeaveAccrualEligibility(companyId, employee.getId(), type,
                            LeaveAccrualEligibilityStatus.RECONCILED,
                            LeaveAccrualEligibilitySource.REVIEW, "verified")));
        }
        EmploymentEligibilityResolver employmentResolver = mock(EmploymentEligibilityResolver.class);
        when(employmentResolver.snapshot(companyId, employee, today)).thenReturn(new EmploymentSnapshot(
                joiningDate, List.of(new EmploymentInterval(joiningDate, null)),
                EmploymentEligibilityResolver.Status.READY));
        LeaveBalanceOperationRepository operations = mock(LeaveBalanceOperationRepository.class);
        when(operations.findIdempotencyKeys(eq(companyId), eq(employee.getId()), eq(LeaveType.CASUAL),
                any())).thenReturn(List.of());
        when(operations.sumEarnedEntitlement(eq(companyId), eq(employee.getId()), eq(LeaveType.CASUAL),
                eq(policy.getId()), any(), any())).thenReturn(BigDecimal.ZERO);
        LeaveBalanceEntryRepository entries = mock(LeaveBalanceEntryRepository.class);
        when(entries.hasUntrackedEntries(companyId, employee.getId(), LeaveType.CASUAL.name())).thenReturn(false);
        when(entries.findUnretiredAccrualLotYears(companyId, employee.getId(), LeaveType.CASUAL.name()))
                .thenReturn(List.of());
        when(entries.balance(eq(companyId), eq(employee.getId()), eq(LeaveType.CASUAL.name()), any()))
                .thenReturn(BigDecimal.ZERO);
        LeaveAccrualLedgerService ledger = mock(LeaveAccrualLedgerService.class);
        when(ledger.previewExpiredEntitlements(companyId, employee.getId(), LeaveType.CASUAL, today))
                .thenReturn(List.of());
        LeaveDeferredEntitlementService deferred = mock(LeaveDeferredEntitlementService.class);
        when(deferred.previewLifecycle(companyId, employee.getId(), LeaveType.CASUAL, today, 2))
                .thenReturn(List.of());
        LeaveAccrualRunItemRecorder recorder = mock(LeaveAccrualRunItemRecorder.class);
        when(recorder.record(any(LeaveAccrualRunItem.class))).thenReturn(true);
        LeaveAccrualSchedulerProperties properties = new LeaveAccrualSchedulerProperties();
        properties.setMaxPostingsPerEmployeePerRun(2);
        LeaveAccrualEmployeeProcessor processor = new LeaveAccrualEmployeeProcessor(
                eligibility, employmentResolver, operations, entries, new LeaveEntitlementCalculator(),
                ledger, recorder, new LeaveAccrualDuePeriodDiscovery(), properties, deferred);
        Map<LeaveType, List<LeaveAccrualTenantContext.PolicyVersionScope>> policies =
                new EnumMap<>(LeaveType.class);
        policies.put(LeaveType.CASUAL, List.of(
                new LeaveAccrualTenantContext.PolicyVersionScope(policy, null, null)));
        policies.put(LeaveType.SICK, List.of());
        policies.put(LeaveType.EARNED, List.of());
        LeaveAccrualRunCounters counters = new LeaveAccrualRunCounters();
        LeaveAccrualTenantContext context = new LeaveAccrualTenantContext(
                UUID.randomUUID(), companyId, LeaveAccrualProcessingMode.DRY_RUN,
                LeaveAccrualProcessingMode.DRY_RUN, ZoneOffset.UTC, today,
                LocalDate.of(2024, 1, 1), null, policies, Map.of(policy.getId(), policy), List.of(), counters);

        processor.process(context, employee);

        var items = org.mockito.ArgumentCaptor.forClass(LeaveAccrualRunItem.class);
        org.mockito.Mockito.verify(recorder, org.mockito.Mockito.times(4)).record(items.capture());
        List<LeaveAccrualRunItem> proposals = items.getAllValues().stream()
                .filter(item -> item.getOutcome() == LeaveAccrualItemOutcome.PROPOSED)
                .toList();
        var year = LeavePolicyCalendar.yearContaining(policy, LocalDate.of(2024, 1, 1));
        var periods = LeavePolicyCalendar.periods(policy, year);
        LeaveEntitlementCalculator calculator = new LeaveEntitlementCalculator();
        var january = calculator.calculate(policy, joiningDate,
                List.of(new EmploymentInterval(joiningDate, null)), year, periods.get(0), today,
                BigDecimal.ZERO, BigDecimal.ZERO);
        var february = calculator.calculate(policy, joiningDate,
                List.of(new EmploymentInterval(joiningDate, null)), year, periods.get(1), today,
                january.earnedForPeriodDays(), january.creditDueDays());

        assertEquals(2, proposals.size());
        assertEquals(january.creditDueDays(), proposals.get(0).getProposedDeltaDays());
        assertEquals(february.creditDueDays(), proposals.get(1).getProposedDeltaDays());
        assertEquals(2, counters.proposedCredits());
    }
}
