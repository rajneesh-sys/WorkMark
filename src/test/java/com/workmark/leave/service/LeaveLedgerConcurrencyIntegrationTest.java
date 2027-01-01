package com.workmark.leave.service;

import com.workmark.testing.PostgresTestDatabase;
import com.workmark.auth.entity.UserAccount;
import com.workmark.auth.entity.UserRole;
import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.common.exception.ApiException;
import com.workmark.company.entity.Company;
import com.workmark.company.repository.CompanyRepository;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.entity.EmployeeEmploymentEvent;
import com.workmark.employee.entity.EmployeeEmploymentEvent.EmploymentEventType;
import com.workmark.employee.entity.EmployeeEmploymentPeriod;
import com.workmark.employee.repository.EmployeeRepository;
import com.workmark.employee.repository.EmployeeEmploymentEventRepository;
import com.workmark.employee.repository.EmployeeEmploymentPeriodRepository;
import com.workmark.leave.dto.LeaveActionRequest;
import com.workmark.leave.dto.LeaveBalanceTransactionRequest;
import com.workmark.leave.entity.LeaveBalanceEntry;
import com.workmark.leave.entity.LeaveBalanceOperation;
import com.workmark.leave.entity.LeaveBalanceOperationType;
import com.workmark.leave.entity.LeaveAccrualEligibility;
import com.workmark.leave.entity.LeaveAccrualEligibilitySource;
import com.workmark.leave.entity.LeaveAccrualEligibilityStatus;
import com.workmark.leave.entity.LeavePolicy;
import com.workmark.leave.entity.LeavePolicyRoundingMode;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeavePolicyYearType;
import com.workmark.leave.entity.LeaveJoiningDateRule;
import com.workmark.leave.entity.LeaveRequest;
import com.workmark.leave.entity.LeaveStatus;
import com.workmark.leave.entity.LeaveTransactionType;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeaveBalanceEntryRepository;
import com.workmark.leave.repository.LeaveBalanceOperationRepository;
import com.workmark.leave.repository.LeaveAccrualEligibilityRepository;
import com.workmark.leave.repository.LeavePolicyVersionRepository;
import com.workmark.leave.repository.LeavePolicyRepository;
import com.workmark.leave.repository.LeaveRequestRepository;
import com.workmark.security.CurrentUser;
import com.workmark.testing.CloseTestContextAfterClass;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.workmark.leave.entity.LeaveAccrualFrequency.ANNUAL;
import static com.workmark.leave.entity.LeaveCreditMethod.PERIODIC;
import static com.workmark.leave.entity.LeaveEligibilityScope.ALL_EMPLOYEES;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(properties = "app.jwt.secret=leave-concurrency-integration-secret-with-more-than-32-characters")
@CloseTestContextAfterClass
class LeaveLedgerConcurrencyIntegrationTest {
    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.registerProperties(registry, LeaveLedgerConcurrencyIntegrationTest.class);
    }

    @Autowired CompanyRepository companies;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeEmploymentEventRepository employmentEvents;
    @Autowired EmployeeEmploymentPeriodRepository employmentPeriods;
    @Autowired UserAccountRepository users;
    @Autowired LeavePolicyRepository policies;
    @Autowired LeavePolicyVersionRepository policyVersions;
    @Autowired LeaveBalanceEntryRepository entries;
    @Autowired LeaveBalanceOperationRepository operations;
    @Autowired LeaveAccrualEligibilityRepository accrualEligibility;
    @Autowired LeaveAccrualEligibilityService accrualEligibilityService;
    @Autowired LeaveRequestRepository requests;
    @Autowired JdbcTemplate jdbc;
    @Autowired LeaveLedgerService ledger;
    @Autowired LeaveAccrualLedgerService accrualLedger;
    @Autowired LeaveDeferredEntitlementService deferredEntitlement;
    @Autowired LeaveEntitlementPreviewService entitlementPreviews;
    @Autowired LeaveService leaveService;

    private Company company;
    private Employee employee;
    private UserAccount approver;
    private CurrentUser currentUser;
    private LeavePolicy basePolicy;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString();
        company = companies.save(new Company("Concurrency " + suffix, suffix + "@example.com", null, null));
        employee = employees.save(new Employee(company.getId(), "E-" + suffix, "Leave", "Person",
                "leave-" + suffix + "@example.com", null, null, null, null, LocalDate.now().minusYears(1)));
        approver = users.save(new UserAccount(company.getId(), "Approver", "approver-" + suffix + "@example.com",
                "stored-hash", UserRole.HR));
        currentUser = new CurrentUser(approver.getId(), company.getId(), null, approver.getEmail(),
                approver.getPasswordHash(), UserRole.HR, approver.getTokenVersion());
        basePolicy = policies.save(new LeavePolicy(company.getId(), LeaveType.CASUAL, BigDecimal.TEN,
                BigDecimal.ZERO, 0, false, true));
        entries.save(new LeaveBalanceEntry(company.getId(), employee.getId(), LeaveType.CASUAL,
                LeaveTransactionType.ALLOCATION, BigDecimal.valueOf(5), null, approver.getId(),
                "Initial allocation", Instant.now().minusSeconds(10), null));
    }

    @Test
    void concurrentApprovalsAndCancellationsConsumeAndRestoreExactlyOnce() throws Exception {
        LeaveRequest request = request(BigDecimal.valueOf(2));
        List<Boolean> approvalResults = concurrently(
                () -> leaveService.approve(company.getId(), currentUser, request.getId(),
                        new LeaveActionRequest("Approved")),
                () -> leaveService.approve(company.getId(), currentUser, request.getId(),
                        new LeaveActionRequest("Approved")));
        assertEquals(1, approvalResults.stream().filter(Boolean::booleanValue).count());
        assertEquals(LeaveStatus.APPROVED,
                requests.findByIdAndCompanyId(request.getId(), company.getId()).orElseThrow().getStatus());
        assertEquals(1, countTransaction(request.getId(), LeaveTransactionType.CONSUMPTION));
        assertEquals(BigDecimal.valueOf(3).setScale(2), balance());

        List<Boolean> cancellationResults = concurrently(
                () -> leaveService.cancel(company.getId(), currentUser, request.getId(),
                        new LeaveActionRequest("Cancelled")),
                () -> leaveService.cancel(company.getId(), currentUser, request.getId(),
                        new LeaveActionRequest("Cancelled")));
        assertEquals(1, cancellationResults.stream().filter(Boolean::booleanValue).count());
        assertEquals(LeaveStatus.CANCELLED,
                requests.findByIdAndCompanyId(request.getId(), company.getId()).orElseThrow().getStatus());
        assertEquals(1, countTransaction(request.getId(), LeaveTransactionType.RESTORATION));
        assertEquals(BigDecimal.valueOf(5).setScale(2), balance());
    }

    @Test
    void concurrentRejectionAndApprovalProduceOneConsistentTransition() throws Exception {
        LeaveRequest request = request(BigDecimal.valueOf(2));
        List<Boolean> results = concurrently(
                () -> leaveService.reject(company.getId(), currentUser, request.getId(),
                        new LeaveActionRequest("Rejected")),
                () -> leaveService.approve(company.getId(), currentUser, request.getId(),
                        new LeaveActionRequest("Approved")));

        assertEquals(1, results.stream().filter(Boolean::booleanValue).count());
        LeaveRequest persisted = requests.findByIdAndCompanyId(request.getId(), company.getId()).orElseThrow();
        if (persisted.getStatus() == LeaveStatus.REJECTED) {
            assertEquals(0, countTransaction(request.getId(), LeaveTransactionType.CONSUMPTION));
            assertEquals(BigDecimal.valueOf(5).setScale(2), balance());
        } else {
            assertEquals(LeaveStatus.APPROVED, persisted.getStatus());
            assertEquals(1, countTransaction(request.getId(), LeaveTransactionType.CONSUMPTION));
            assertEquals(BigDecimal.valueOf(3).setScale(2), balance());
        }
    }

    @Test
    void concurrentApprovalAndCancellationCannotLeaveUnbalancedLedgerState() throws Exception {
        LeaveRequest request = request(BigDecimal.valueOf(2));
        concurrently(
                () -> leaveService.approve(company.getId(), currentUser, request.getId(),
                        new LeaveActionRequest("Approved")),
                () -> leaveService.cancel(company.getId(), currentUser, request.getId(),
                        new LeaveActionRequest("Cancelled")));

        LeaveStatus status = requests.findByIdAndCompanyId(request.getId(), company.getId()).orElseThrow().getStatus();
        long consumptions = countTransaction(request.getId(), LeaveTransactionType.CONSUMPTION);
        long restorations = countTransaction(request.getId(), LeaveTransactionType.RESTORATION);
        if (status == LeaveStatus.APPROVED) {
            assertEquals(1, consumptions);
            assertEquals(0, restorations);
            assertEquals(BigDecimal.valueOf(3).setScale(2), balance());
        } else {
            assertEquals(LeaveStatus.CANCELLED, status);
            assertTrue(consumptions == restorations);
            assertEquals(BigDecimal.valueOf(5).setScale(2), balance());
        }
    }

    @Test
    void concurrentLedgerConsumptionCannotOverdrawBalanceOrDuplicateAnEntry() throws Exception {
        LeaveRequest request = request(BigDecimal.valueOf(4));
        List<Boolean> results = concurrently(
                () -> ledger.consume(company.getId(), employee.getId(), LeaveType.CASUAL,
                        BigDecimal.valueOf(4), request.getId(), currentUser, "Consume"),
                () -> ledger.consume(company.getId(), employee.getId(), LeaveType.CASUAL,
                        BigDecimal.valueOf(4), request.getId(), currentUser, "Consume"));

        assertEquals(1, results.stream().filter(Boolean::booleanValue).count());
        assertEquals(1, countTransaction(request.getId(), LeaveTransactionType.CONSUMPTION));
        assertEquals(BigDecimal.ONE.setScale(2), balance());
    }

    @Test
    void carryForwardExpiresTheEntireUnusedSourceLotAndIsIdempotent() {
        long operationsBefore = operations.count();
        Employee trackedEmployee = newEmployee();
        LeavePolicyVersion policy = versionWithCarryLimit(0);
        LeaveBalanceEntry source = trackedCredit(trackedEmployee, policy, BigDecimal.valueOf(5),
                LeaveTransactionType.ALLOCATION, LeaveBalanceOperationType.INITIAL_ALLOCATION,
                "initial-credit");

        List<LeaveBalanceEntry> first = accrualLedger.carryForward(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL, new LeavePolicyCalendar.PolicyYear(
                        LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31)),
                approver.getId(), "Year-end transfer");
        List<LeaveBalanceEntry> retry = accrualLedger.carryForward(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL, new LeavePolicyCalendar.PolicyYear(
                        LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31)),
                approver.getId(), "Year-end transfer");

        assertEquals(2, first.size());
        assertEquals(LeaveTransactionType.CARRY_FORWARD, first.get(0).getTransactionType());
        assertEquals(BigDecimal.valueOf(3).setScale(2), first.get(0).getDeltaDays());
        assertEquals(LeaveTransactionType.EXPIRY, first.get(1).getTransactionType());
        assertEquals(BigDecimal.valueOf(-5).setScale(2), first.get(1).getDeltaDays());
        assertEquals(source.getId(), first.get(1).getRelatedEntryId());
        assertEquals(BigDecimal.valueOf(3).setScale(2),
                entries.balance(company.getId(), trackedEmployee.getId(), LeaveType.CASUAL.name(), Instant.now()));
        assertEquals(1, countForOperation(first.get(0).getOperationId()));
        assertEquals(1, countForOperation(first.get(1).getOperationId()));
        assertTrue(retry.stream().anyMatch(entry -> entry.getOperationId().equals(first.get(0).getOperationId())));
        assertEquals(operationsBefore + 3, operations.count());
    }

    @Test
    void authorizedReversalIsIdempotentAndPreservesSourceLotProvenance() {
        Employee trackedEmployee = newEmployee();
        LeavePolicyVersion policy = versionWithCarryLimit(0);
        trackedCredit(trackedEmployee, policy, BigDecimal.valueOf(5),
                LeaveTransactionType.ALLOCATION, LeaveBalanceOperationType.INITIAL_ALLOCATION,
                "initial-credit");
        LeaveBalanceEntry carry = accrualLedger.carryForward(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL, new LeavePolicyCalendar.PolicyYear(
                        LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31)),
                approver.getId(), "Year-end transfer").get(0);

        LeaveBalanceEntry reversal = accrualLedger.reverseOperation(company.getId(), carry.getOperationId(),
                approver.getId(), "Correct carry-forward", "reversal:carry-forward").orElseThrow();
        LeaveBalanceEntry retry = accrualLedger.reverseOperation(company.getId(), carry.getOperationId(),
                approver.getId(), "Correct carry-forward", "reversal:carry-forward").orElseThrow();

        assertEquals(reversal.getId(), retry.getId());
        assertEquals(LeaveTransactionType.REVERSAL, reversal.getTransactionType());
        assertEquals(BigDecimal.valueOf(-3).setScale(2), reversal.getDeltaDays());
        assertEquals(carry.getId(), reversal.getRelatedEntryId());
        assertEquals(BigDecimal.ZERO.setScale(2),
                entries.balance(company.getId(), trackedEmployee.getId(), LeaveType.CASUAL.name(), Instant.now()));
    }

    @Test
    void fefoConsumesEqualExpiryLotsByEffectiveTimeThenSourceId() {
        Employee trackedEmployee = newEmployee();
        LeavePolicyVersion policy = versionWithCarryLimit(6);
        Instant effective = LocalDate.of(2025, 1, 1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
        Instant expires = LocalDate.of(2027, 6, 30).atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
        LeaveBalanceEntry older = trackedCarryLot(trackedEmployee, policy, "carry-old", effective,
                expires, BigDecimal.valueOf(3));
        LeaveBalanceEntry newer = trackedCarryLot(trackedEmployee, policy, "carry-new",
                effective.plusSeconds(1), expires, BigDecimal.valueOf(3));
        LeaveRequest request = request(trackedEmployee, BigDecimal.valueOf(4));

        accrualLedger.postConsumption(company.getId(), trackedEmployee.getId(), LeaveType.CASUAL,
                BigDecimal.valueOf(4), request.getId(), approver.getId(), "FEFO consumption",
                policy, false, BigDecimal.ZERO);

        BigDecimal olderApplied = jdbc.queryForObject("""
                select coalesce(sum(amount_days), 0)
                from leave_balance_entry_allocations
                where company_id = ? and source_entry_id = ? and application_type = 'CONSUMPTION'
                """, BigDecimal.class, company.getId(), older.getId());
        BigDecimal newerApplied = jdbc.queryForObject("""
                select coalesce(sum(amount_days), 0)
                from leave_balance_entry_allocations
                where company_id = ? and source_entry_id = ? and application_type = 'CONSUMPTION'
                """, BigDecimal.class, company.getId(), newer.getId());
        assertEquals(BigDecimal.valueOf(3).setScale(2), olderApplied.setScale(2));
        assertEquals(BigDecimal.ONE.setScale(2), newerApplied.setScale(2));
    }

    @Test
    void dueExpiryIsAppliedBeforeConsumptionEvenWhenSchedulerWasDelayed() {
        Employee trackedEmployee = newEmployee();
        LeavePolicyVersion policy = versionWithCarryLimit(6);
        trackedCredit(trackedEmployee, policy, BigDecimal.valueOf(5),
                LeaveTransactionType.ALLOCATION, LeaveBalanceOperationType.INITIAL_ALLOCATION,
                "initial-credit-before-delayed-expiry");
        accrualLedger.carryForward(company.getId(), trackedEmployee.getId(), LeaveType.CASUAL,
                new LeavePolicyCalendar.PolicyYear(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31)),
                approver.getId(), "Year-end transfer");

        List<LeaveBalanceEntry> expiry = accrualLedger.expireDueCarryForwardBeforeMutation(
                company.getId(), trackedEmployee.getId(), LeaveType.CASUAL,
                LocalDate.of(2025, 8, 1), approver.getId());

        assertEquals(1, expiry.size());
        assertEquals(LeaveTransactionType.EXPIRY, expiry.get(0).getTransactionType());
        assertEquals(0, entries.balance(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL.name(), LocalDate.of(2025, 8, 1)
                        .atStartOfDay(java.time.ZoneOffset.UTC).toInstant()).signum());
    }

    @Test
    void expiredCarryForwardRequiresAnAuditedExpiryTransaction() {
        Employee trackedEmployee = newEmployee();
        LeavePolicyVersion policy = versionWithCarryLimit(6);
        trackedCredit(trackedEmployee, policy, BigDecimal.valueOf(5),
                LeaveTransactionType.ALLOCATION, LeaveBalanceOperationType.INITIAL_ALLOCATION,
                "initial-credit");
        accrualLedger.carryForward(company.getId(), trackedEmployee.getId(), LeaveType.CASUAL,
                new LeavePolicyCalendar.PolicyYear(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31)),
                approver.getId(), "Year-end transfer");

        BigDecimal beforeExpiry = entries.balance(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL.name(), LocalDate.of(2025, 6, 30)
                        .atStartOfDay(java.time.ZoneOffset.UTC).toInstant());
        BigDecimal afterExpiryBeforePosting = entries.balance(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL.name(), LocalDate.of(2025, 8, 1)
                        .atStartOfDay(java.time.ZoneOffset.UTC).toInstant());
        List<LeaveBalanceEntry> expiry = accrualLedger.expireCarryForward(company.getId(),
                trackedEmployee.getId(), LeaveType.CASUAL, LocalDate.of(2025, 8, 1),
                approver.getId(), "Expire carry-forward");
        BigDecimal afterExpiry = entries.balance(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL.name(), Instant.now());

        assertEquals(BigDecimal.valueOf(3).setScale(2), beforeExpiry);
        assertEquals(BigDecimal.ZERO.setScale(2), afterExpiryBeforePosting);
        assertEquals(1, expiry.size());
        assertEquals(LeaveTransactionType.EXPIRY, expiry.get(0).getTransactionType());
        assertEquals(BigDecimal.valueOf(-3).setScale(2), expiry.get(0).getDeltaDays());
        assertEquals(BigDecimal.ZERO.setScale(2), afterExpiry);
    }

    @Test
    void concurrentRestorationIsRecordedOnce() throws Exception {
        LeaveRequest request = request(BigDecimal.valueOf(2));
        ledger.consume(company.getId(), employee.getId(), LeaveType.CASUAL, BigDecimal.valueOf(2),
                request.getId(), currentUser, "Consume");

        List<Boolean> results = concurrently(
                () -> ledger.restore(company.getId(), employee.getId(), LeaveType.CASUAL,
                        BigDecimal.valueOf(2), request.getId(), approver.getId(), "Restore"),
                () -> ledger.restore(company.getId(), employee.getId(), LeaveType.CASUAL,
                        BigDecimal.valueOf(2), request.getId(), approver.getId(), "Restore"));

        assertEquals(1, results.stream().filter(Boolean::booleanValue).count());
        assertEquals(1, countTransaction(request.getId(), LeaveTransactionType.RESTORATION));
        assertEquals(BigDecimal.valueOf(5).setScale(2), balance());
    }

    @Test
    void deferredEntitlementIsCreatedReleasedAndNeverDuplicatesAvailableBalance() throws Exception {
        Employee eligibleEmployee = newEmployee();
        addEmploymentHistory(eligibleEmployee, LocalDate.of(2024, 1, 1));
        reconcileEligibility(eligibleEmployee);
        LeavePolicyVersion policy = deferredPolicyVersion();
        LeavePolicyCalendar.PolicyYear year = new LeavePolicyCalendar.PolicyYear(
                LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31));
        LeavePolicyCalendar.AccrualPeriod period = new LeavePolicyCalendar.AccrualPeriod(
                LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 31));
        LeaveEntitlementCalculator.Calculation calculation =
                new LeaveEntitlementCalculator.Calculation(policy.getId(), year, period,
                        31, 366, new BigDecimal("15.00"), new BigDecimal("15.00"),
                        BigDecimal.ZERO, new BigDecimal("15.00"), new BigDecimal("15.00"),
                        new BigDecimal("15.00"), new BigDecimal("5.00"), true, false,
                        LeaveEntitlementCalculator.ResultStatus.CALCULATED);

        accrualLedger.postAutomaticAccrual(company.getId(), eligibleEmployee.getId(),
                policy, calculation);

        assertEquals(new BigDecimal("10.00"), entries.balance(company.getId(),
                eligibleEmployee.getId(), LeaveType.CASUAL.name(), Instant.now()));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from leave_deferred_entitlements
                where company_id = ? and employee_id = ? and leave_type = 'CASUAL'
                  and state = 'AVAILABLE' and remaining_amount = 5.00
                """, Integer.class, company.getId(), eligibleEmployee.getId()));

        LeaveRequest request = request(eligibleEmployee, BigDecimal.valueOf(2));
        accrualLedger.postConsumption(company.getId(), eligibleEmployee.getId(), LeaveType.CASUAL,
                BigDecimal.valueOf(2), request.getId(), approver.getId(), "Create capacity",
                policy, false, BigDecimal.ZERO);
        int released = deferredEntitlement.releaseEligible(company.getId(),
                eligibleEmployee.getId(), LeaveType.CASUAL, null,
                LocalDate.now(), approver.getId());

        assertEquals(1, released);
        assertEquals(new BigDecimal("10.00"), entries.balance(company.getId(),
                eligibleEmployee.getId(), LeaveType.CASUAL.name(), Instant.now()));
        assertEquals(new BigDecimal("3.00"), jdbc.queryForObject("""
                select remaining_amount from leave_deferred_entitlements
                where company_id = ? and employee_id = ? and leave_type = 'CASUAL'
                """, BigDecimal.class, company.getId(), eligibleEmployee.getId()));
    }

    @Test
    void concurrentDeferredReleaseCanOnlyPostOneDeterministicRelease() throws Exception {
        Employee eligibleEmployee = newEmployee();
        addEmploymentHistory(eligibleEmployee, LocalDate.of(2024, 1, 1));
        reconcileEligibility(eligibleEmployee);
        LeavePolicyVersion policy = deferredPolicyVersion();
        entries.saveAndFlush(new LeaveBalanceEntry(company.getId(), eligibleEmployee.getId(),
                LeaveType.CASUAL, LeaveTransactionType.ALLOCATION, BigDecimal.valueOf(2),
                null, approver.getId(), "Create available balance",
                Instant.now().minusSeconds(10), null));

        jdbc.update("""
                insert into leave_deferred_entitlements
                    (id, company_id, employee_id, leave_type, policy_version_id, policy_year_start,
                     effective_at, expires_at, earned_amount, remaining_amount, released_amount,
                     expired_amount, state, creation_operation_id, carry_forward_policy,
                     carry_forward_remaining, row_version, created_at, updated_at)
                values (?, ?, ?, 'CASUAL', ?, '2024-01-01', now(), null, 5.00, 5.00, 0.00,
                        0.00, 'AVAILABLE', ?, false, 0.00, 0, now(), now())
                """, UUID.randomUUID(), company.getId(), eligibleEmployee.getId(), policy.getId(),
                UUID.randomUUID());

        List<Boolean> results = concurrently(
                () -> deferredEntitlement.releaseEligible(company.getId(), eligibleEmployee.getId(),
                        LeaveType.CASUAL, null, LocalDate.now(), approver.getId()),
                () -> deferredEntitlement.releaseEligible(company.getId(), eligibleEmployee.getId(),
                        LeaveType.CASUAL, null, LocalDate.now(), approver.getId()));

        assertTrue(results.stream().allMatch(Boolean::booleanValue));
        long releases = jdbc.queryForObject("""
                select count(*) from leave_deferred_entitlement_operations
                where company_id = ? and employee_id = ? and operation_type = 'RELEASE'
                """, Integer.class, company.getId(), eligibleEmployee.getId());
        assertEquals(1L, releases);
    }

    @Test
    void staleSchedulerLeaseCannotPostAutomaticAccrualOrReleaseDeferredEntitlement() {
        Employee eligibleEmployee = newEmployee();
        addEmploymentHistory(eligibleEmployee, LocalDate.of(2024, 1, 1));
        reconcileEligibility(eligibleEmployee);
        LeavePolicyVersion policy = deferredPolicyVersion();
        LeavePolicyCalendar.PolicyYear year = new LeavePolicyCalendar.PolicyYear(
                LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31));
        LeavePolicyCalendar.AccrualPeriod period = new LeavePolicyCalendar.AccrualPeriod(
                LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 31));
        LeaveEntitlementCalculator.Calculation calculation =
                new LeaveEntitlementCalculator.Calculation(policy.getId(), year, period,
                        31, 366, new BigDecimal("5.00"), new BigDecimal("5.00"),
                        BigDecimal.ZERO, new BigDecimal("5.00"), new BigDecimal("5.00"),
                        new BigDecimal("5.00"), BigDecimal.ZERO, true, false,
                        LeaveEntitlementCalculator.ResultStatus.CALCULATED);

        UUID staleRun = UUID.randomUUID();
        assertThrows(ApiException.class, () -> accrualLedger.postAutomaticAccrual(
                company.getId(), eligibleEmployee.getId(), policy, calculation, staleRun));
        assertThrows(ApiException.class, () -> deferredEntitlement.releaseEligible(
                company.getId(), eligibleEmployee.getId(), LeaveType.CASUAL,
                staleRun, LocalDate.now(), approver.getId()));
    }

    @Test
    void staleAccrualCalculationsReconcileToCumulativeTargetEvenWhenPostedOutOfOrder() throws Exception {
        Employee eligibleEmployee = newEmployee();
        addEmploymentHistory(eligibleEmployee, LocalDate.of(2024, 1, 1));
        reconcileEligibility(eligibleEmployee);
        LeavePolicyVersion policy = automaticPolicyVersion();
        LeavePolicyCalendar.PolicyYear year = new LeavePolicyCalendar.PolicyYear(
                LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31));
        LeavePolicyCalendar.AccrualPeriod january = new LeavePolicyCalendar.AccrualPeriod(
                LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 31));
        LeavePolicyCalendar.AccrualPeriod february = new LeavePolicyCalendar.AccrualPeriod(
                LocalDate.of(2024, 2, 1), LocalDate.of(2024, 2, 29));
        LeaveEntitlementCalculator.Calculation staleJanuary = calculation(policy, year, january,
                new BigDecimal("1.00"), new BigDecimal("1.00"));
        LeaveEntitlementCalculator.Calculation staleFebruary = calculation(policy, year, february,
                new BigDecimal("2.00"), new BigDecimal("1.00"));

        List<Boolean> results = concurrently(
                () -> accrualLedger.postAutomaticAccrual(company.getId(), eligibleEmployee.getId(),
                        policy, staleFebruary),
                () -> accrualLedger.postAutomaticAccrual(company.getId(), eligibleEmployee.getId(),
                        policy, staleJanuary));

        assertTrue(results.stream().allMatch(Boolean::booleanValue));
        assertEquals(new BigDecimal("2.00"), entries.balance(company.getId(), eligibleEmployee.getId(),
                LeaveType.CASUAL.name(), Instant.now()));
        assertEquals(new BigDecimal("2.00"), operations.sumEarnedEntitlement(company.getId(),
                eligibleEmployee.getId(), LeaveType.CASUAL, policy.getId(), year.start(),
                List.of(LeaveBalanceOperationType.INITIAL_ALLOCATION,
                        LeaveBalanceOperationType.PERIODIC_ACCRUAL)));
    }

    @Test
    void automaticAccrualIsBlockedForHistoricalEmployeePendingReconciliation() {
        Employee historicalEmployee = newEmployee();
        addEmploymentHistory(historicalEmployee, LocalDate.of(2024, 1, 1));
        LeavePolicyVersion policy = automaticPolicyVersion();
        LeavePolicyCalendar.PolicyYear year = new LeavePolicyCalendar.PolicyYear(
                LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31));
        LeavePolicyCalendar.AccrualPeriod period = new LeavePolicyCalendar.AccrualPeriod(
                LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 31));

        ApiException error = assertThrows(ApiException.class, () -> accrualLedger.postAutomaticAccrual(
                company.getId(), historicalEmployee.getId(), policy,
                calculation(policy, year, period, BigDecimal.ONE, BigDecimal.ONE)));

        assertEquals(409, error.getStatus().value());
        assertEquals(BigDecimal.ZERO.setScale(2), entries.balance(company.getId(), historicalEmployee.getId(),
                LeaveType.CASUAL.name(), Instant.now()));
    }

    @Test
    void restorationAfterUnprocessedExpiryDoesNotReturnExpiredLeaveToAvailableBalance() {
        Employee trackedEmployee = newEmployee();
        LeavePolicyVersion policy = versionWithCarryLimit(6);
        trackedCredit(trackedEmployee, policy, BigDecimal.valueOf(5),
                LeaveTransactionType.ALLOCATION, LeaveBalanceOperationType.INITIAL_ALLOCATION,
                "initial-credit");
        LocalDate leaveStart = LocalDate.now().plusDays(30);
        LeaveRequest leaveRequest = requests.save(new LeaveRequest(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL, leaveStart, leaveStart.plusDays(1), BigDecimal.valueOf(2),
                "Leave cancelled after expiry"));
        ledger.consume(company.getId(), trackedEmployee.getId(), LeaveType.CASUAL, BigDecimal.valueOf(2),
                leaveRequest.getId(), currentUser, "Consume before year end");
        accrualLedger.carryForward(company.getId(), trackedEmployee.getId(), LeaveType.CASUAL,
                new LeavePolicyCalendar.PolicyYear(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31)),
                approver.getId(), "Year-end transfer");
        BigDecimal balanceAfterCarryForward = entries.balance(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL.name(), Instant.now());

        ledger.restore(company.getId(), trackedEmployee.getId(), LeaveType.CASUAL, BigDecimal.valueOf(2),
                leaveRequest.getId(), approver.getId(), "Restore after cancellation");

        assertEquals(new BigDecimal("0.00"), balanceAfterCarryForward);
        assertEquals(new BigDecimal("0.00"), entries.balance(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL.name(), Instant.now()));
        assertTrue(operations.findAll().stream()
                .anyMatch(operation -> operation.getCompanyId().equals(company.getId())
                        && operation.getEmployeeId().equals(trackedEmployee.getId())
                        && operation.getOperationType() == LeaveBalanceOperationType.EXPIRY
                        && operation.getIdempotencyKey().startsWith("restoration-expiry:")));
    }

    @Test
    void automaticCreditOffsetsExistingDebtAndRestorationPreservesTheCreditLot() {
        Employee trackedEmployee = newEmployee();
        LocalDate joiningDate = LocalDate.now().minusYears(1);
        addEmploymentHistory(trackedEmployee, joiningDate);
        reconcileEligibility(trackedEmployee);
        LeavePolicyVersion policy = automaticPolicyVersion(true);
        LeaveRequest leaveRequest = request(trackedEmployee, BigDecimal.valueOf(2));
        accrualLedger.postConsumption(company.getId(), trackedEmployee.getId(), LeaveType.CASUAL,
                BigDecimal.valueOf(2), leaveRequest.getId(), approver.getId(), "Create eligible debt",
                policy, true, new BigDecimal("-2.00"));

        LocalDate today = LocalDate.now();
        LeavePolicyCalendar.PolicyYear year = LeavePolicyCalendar.yearContaining(policy, today);
        LeavePolicyCalendar.AccrualPeriod period = LeavePolicyCalendar.periods(policy, year).stream()
                .filter(value -> !today.isBefore(value.start()) && !today.isAfter(value.end()))
                .findFirst().orElseThrow();
        LeaveBalanceEntry credit = accrualLedger.postAutomaticAccrual(company.getId(), trackedEmployee.getId(),
                policy, calculation(policy, year, period, new BigDecimal("5.00"), new BigDecimal("5.00")))
                .orElseThrow();

        assertEquals(new BigDecimal("3.00"), entries.balance(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL.name(), Instant.now()));
        assertEquals(new BigDecimal("3.00"), entries.remainingCreditLot(company.getId(), credit.getId()));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from leave_balance_entry_allocations
                where company_id = ? and application_entry_id = ? and application_type = 'DEBT_OFFSET'
                  and amount_days = 2.00
                """, Integer.class, company.getId(), entries.findByLeaveRequestIdAndTransactionType(
                leaveRequest.getId(), LeaveTransactionType.CONSUMPTION).orElseThrow().getId()));

        accrualLedger.postRestoration(company.getId(), trackedEmployee.getId(), LeaveType.CASUAL,
                BigDecimal.valueOf(2), leaveRequest.getId(), approver.getId(), "Restore canceled leave", policy);

        assertEquals(new BigDecimal("5.00"), entries.balance(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL.name(), Instant.now()));
        assertEquals(new BigDecimal("5.00"), entries.remainingCreditLot(company.getId(), credit.getId()));
    }

    @Test
    void authorizedAdjustmentRetryDoesNotRepeatProvenanceWrites() {
        Employee trackedEmployee = newEmployee();
        LeavePolicyVersion policy = versionWithCarryLimit(0);
        LeaveBalanceEntry source = trackedCredit(trackedEmployee, policy, BigDecimal.valueOf(5),
                LeaveTransactionType.ALLOCATION, LeaveBalanceOperationType.INITIAL_ALLOCATION,
                "adjustment-retry-source");
        LocalDate yearStart = LocalDate.of(2024, 1, 1);
        String key = "adjustment-retry:" + UUID.randomUUID();

        LeaveBalanceEntry first = accrualLedger.postAuthorizedAdjustment(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL, LeaveBalanceOperationType.POLICY_ADJUSTMENT, BigDecimal.valueOf(-2),
                approver.getId(), "Authorized adjustment", key, policy.getId(), yearStart,
                yearStart, LocalDate.of(2024, 12, 31));
        LeaveBalanceEntry retry = accrualLedger.postAuthorizedAdjustment(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL, LeaveBalanceOperationType.POLICY_ADJUSTMENT, BigDecimal.valueOf(-2),
                approver.getId(), "Authorized adjustment", key, policy.getId(), yearStart,
                yearStart, LocalDate.of(2024, 12, 31));

        assertEquals(first.getId(), retry.getId());
        assertEquals(new BigDecimal("3.00"), entries.balance(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL.name(), Instant.now()));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from leave_balance_entry_allocations
                where company_id = ? and source_entry_id = ? and application_entry_id = ?
                  and application_type = 'DEBT_OFFSET'
                """, Integer.class, company.getId(), source.getId(), first.getId()));
    }

    @Test
    void legacyNegativeBalancePolicyOverridesMissingOrStaleVersionSnapshots() {
        basePolicy.update(BigDecimal.TEN, BigDecimal.ZERO, 0, true,
                new BigDecimal("-2.00"), "Recover approved negative leave through future accrual", true);
        policies.saveAndFlush(basePolicy);
        automaticPolicyVersion();
        LeaveRequest leaveRequest = request(BigDecimal.valueOf(6));

        ledger.consume(company.getId(), employee.getId(), LeaveType.CASUAL, BigDecimal.valueOf(6),
                leaveRequest.getId(), currentUser, "Use configured negative balance");
        ledger.addTransaction(company.getId(), currentUser, new LeaveBalanceTransactionRequest(
                employee.getId(), LeaveType.CASUAL, LeaveTransactionType.MANUAL_ADJUSTMENT,
                BigDecimal.valueOf(-1), "Manual debit under configured negative balance policy"));

        assertEquals(new BigDecimal("-2.00"), balance());
    }

    @Test
    void historicalBalanceIgnoresRestorationsEffectiveAfterTheQueryDate() {
        Employee trackedEmployee = newEmployee();
        LeavePolicyVersion policy = versionWithCarryLimit(6);
        LocalDate policyYearStart = LocalDate.of(2024, 1, 1);
        Instant sourceEffectiveAt = LocalDate.of(2025, 1, 1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
        Instant expiresAt = LocalDate.of(2025, 7, 1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
        LeaveBalanceOperation sourceOperation = operations.saveAndFlush(new LeaveBalanceOperation(
                company.getId(), trackedEmployee.getId(), LeaveType.CASUAL,
                LeaveBalanceOperationType.CARRY_FORWARD, "historical-expiring-source", policy.getId(),
                policyYearStart, policyYearStart, LocalDate.of(2024, 12, 31),
                BigDecimal.valueOf(5), BigDecimal.valueOf(5), BigDecimal.valueOf(5),
                null, approver.getId(), "Historical carry-forward"));
        LeaveBalanceEntry source = entries.saveAndFlush(new LeaveBalanceEntry(
                company.getId(), trackedEmployee.getId(), LeaveType.CASUAL, LeaveTransactionType.CARRY_FORWARD,
                BigDecimal.valueOf(5), null, approver.getId(), "Historical carry-forward", sourceEffectiveAt,
                expiresAt, sourceOperation.getId(), policy.getId(), policyYearStart, policyYearStart,
                LocalDate.of(2024, 12, 31), null));
        LeaveRequest leaveRequest = request(trackedEmployee, BigDecimal.valueOf(2));
        Instant consumptionAt = LocalDate.of(2025, 6, 1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
        LeaveBalanceEntry consumption = trackedConsumption(trackedEmployee, policy, leaveRequest,
                source, BigDecimal.valueOf(2), consumptionAt, "historical-consumption");
        Instant restorationAt = LocalDate.of(2025, 8, 1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
        LeaveBalanceOperation restorationOperation = operations.saveAndFlush(new LeaveBalanceOperation(
                company.getId(), trackedEmployee.getId(), LeaveType.CASUAL,
                LeaveBalanceOperationType.RESTORATION, "historical-restoration", policy.getId(),
                null, null, null, BigDecimal.ZERO, BigDecimal.valueOf(2), BigDecimal.valueOf(2),
                consumption.getId(), approver.getId(), "Later restoration"));
        LeaveBalanceEntry restoration = entries.saveAndFlush(new LeaveBalanceEntry(
                company.getId(), trackedEmployee.getId(), LeaveType.CASUAL, LeaveTransactionType.RESTORATION,
                BigDecimal.valueOf(2), leaveRequest.getId(), approver.getId(), "Later restoration",
                restorationAt, null, restorationOperation.getId(), policy.getId(), null, null, null,
                consumption.getId()));
        insertAllocation(source, restoration, "RESTORATION", BigDecimal.valueOf(2), restorationAt);

        Instant historicalQuery = LocalDate.of(2025, 7, 15).atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
        assertEquals(BigDecimal.ZERO.setScale(2), entries.balance(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL.name(), historicalQuery));
    }

    @Test
    void reversingFullyConsumedExpiredSourceCannotRestoreSpendableLeave() {
        Employee trackedEmployee = newEmployee();
        LeavePolicyVersion policy = versionWithCarryLimit(0);
        LeaveBalanceEntry source = trackedCredit(trackedEmployee, policy, BigDecimal.valueOf(5),
                LeaveTransactionType.ALLOCATION, LeaveBalanceOperationType.INITIAL_ALLOCATION,
                "fully-consumed-expiring-source");
        LeaveRequest leaveRequest = request(trackedEmployee, BigDecimal.valueOf(5));
        Instant consumedAt = LocalDate.of(2024, 6, 1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
        LeaveBalanceEntry consumption = trackedConsumption(trackedEmployee, policy, leaveRequest, source,
                BigDecimal.valueOf(5), consumedAt, "fully-consumed-expiring-debit");

        accrualLedger.carryForward(company.getId(), trackedEmployee.getId(), LeaveType.CASUAL,
                new LeavePolicyCalendar.PolicyYear(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31)),
                approver.getId(), "Retire fully consumed year-end source");
        accrualLedger.reverseOperation(company.getId(), consumption.getOperationId(), approver.getId(),
                "Reverse old consumption", "reverse-expired-consumption:" + UUID.randomUUID()).orElseThrow();

        assertEquals(BigDecimal.ZERO.setScale(2), entries.balance(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL.name(), Instant.now()));
        assertEquals(new BigDecimal("-5.00"), entries.findAllByCompanyIdAndEmployeeIdOrderByEffectiveAtDesc(
                company.getId(), trackedEmployee.getId(), org.springframework.data.domain.PageRequest.of(0, 100))
                .stream().filter(entry -> entry.getTransactionType() == LeaveTransactionType.EXPIRY)
                .map(LeaveBalanceEntry::getDeltaDays).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    @Test
    void historicalPreviewUsesOnlyEarnedOperationsEffectiveByAsOfAndTheContainingPeriod() {
        Employee trackedEmployee = newEmployee();
        LocalDate joiningDate = LocalDate.of(2024, 1, 1);
        addEmploymentHistory(trackedEmployee, joiningDate);
        LeavePolicyVersion policy = monthlyAutomaticPolicyVersion();
        trackedAccrual(trackedEmployee, policy, LocalDate.of(2025, 1, 1),
                LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 31),
                new BigDecimal("0.85"), "preview-january");
        trackedAccrual(trackedEmployee, policy, LocalDate.of(2025, 1, 1),
                LocalDate.of(2025, 12, 1), LocalDate.of(2025, 12, 31),
                new BigDecimal("9.00"), "preview-december");

        LeaveEntitlementPreviewService.EntitlementPreview preview = entitlementPreviews.previewEmployee(
                company.getId(), trackedEmployee.getId(), LeaveType.CASUAL, LocalDate.of(2025, 2, 15));
        LeaveEntitlementCalculator.Calculation calculation = preview.policyCalculations().get(0).calculation();

        assertEquals(LeaveEntitlementPreviewService.PreviewStatus.READY, preview.status());
        assertEquals(new LeavePolicyCalendar.AccrualPeriod(
                LocalDate.of(2025, 2, 1), LocalDate.of(2025, 2, 28)), calculation.accrualPeriod());
        assertEquals(new BigDecimal("0.85"), calculation.previouslyEarnedDays());
        assertEquals(new BigDecimal("1.26"), calculation.targetToDateDays());
        assertEquals(false, calculation.reconciliationRequired());
    }

    private LeaveRequest request(BigDecimal days) {
        LocalDate start = LocalDate.now().plusDays(30);
        return requests.save(new LeaveRequest(company.getId(), employee.getId(), LeaveType.CASUAL,
                start, start.plusDays(days.intValue() - 1), days, "Concurrent leave"));
    }

    private LeaveRequest request(Employee target, BigDecimal days) {
        LocalDate start = LocalDate.now().plusDays(30);
        return requests.save(new LeaveRequest(company.getId(), target.getId(), LeaveType.CASUAL,
                start, start.plusDays(days.intValue() - 1), days, "Tracked leave"));
    }

    private LeaveBalanceEntry trackedConsumption(Employee target, LeavePolicyVersion policy,
                                                 LeaveRequest leaveRequest, LeaveBalanceEntry source,
                                                 BigDecimal days, Instant effectiveAt, String key) {
        LeaveBalanceOperation operation = operations.saveAndFlush(new LeaveBalanceOperation(
                company.getId(), target.getId(), LeaveType.CASUAL, LeaveBalanceOperationType.CONSUMPTION,
                key, policy.getId(), null, null, null, BigDecimal.ZERO.setScale(2), days.negate(),
                days.negate(), null, approver.getId(), "Test historical consumption"));
        LeaveBalanceEntry entry = entries.saveAndFlush(new LeaveBalanceEntry(
                company.getId(), target.getId(), LeaveType.CASUAL, LeaveTransactionType.CONSUMPTION,
                days.negate(), leaveRequest.getId(), approver.getId(), "Test historical consumption",
                effectiveAt, null, operation.getId(), policy.getId(), null, null, null, null));
        insertAllocation(source, entry, "CONSUMPTION", days, effectiveAt);
        return entry;
    }

    private void insertAllocation(LeaveBalanceEntry source, LeaveBalanceEntry application, String type,
                                  BigDecimal amount, Instant createdAt) {
        jdbc.update("""
                insert into leave_balance_entry_allocations
                    (id, company_id, employee_id, leave_type, source_entry_id,
                     application_entry_id, application_type, amount_days, created_at, updated_at)
                values (gen_random_uuid(), ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, company.getId(), source.getEmployeeId(), source.getLeaveType().name(), source.getId(),
                application.getId(), type, amount, java.sql.Timestamp.from(createdAt),
                java.sql.Timestamp.from(createdAt));
    }

    private LeaveBalanceEntry trackedAccrual(Employee target, LeavePolicyVersion policy, LocalDate policyYearStart,
                                             LocalDate periodStart, LocalDate periodEnd, BigDecimal amount,
                                             String key) {
        LeaveBalanceOperation operation = operations.saveAndFlush(new LeaveBalanceOperation(
                company.getId(), target.getId(), LeaveType.CASUAL, LeaveBalanceOperationType.PERIODIC_ACCRUAL,
                key, policy.getId(), policyYearStart, periodStart, periodEnd, amount, amount, amount,
                null, approver.getId(), "Test historical accrual"));
        Instant effectiveAt = periodEnd.atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
        return entries.saveAndFlush(new LeaveBalanceEntry(company.getId(), target.getId(), LeaveType.CASUAL,
                LeaveTransactionType.ACCRUAL, amount, null, approver.getId(), "Test historical accrual",
                effectiveAt, null, operation.getId(), policy.getId(), policyYearStart, periodStart, periodEnd, null));
    }

    private long countTransaction(UUID requestId, LeaveTransactionType type) {
        return entries.countByLeaveRequestIdAndTransactionType(requestId, type);
    }

    private BigDecimal balance() {
        return entries.balance(company.getId(), employee.getId(), LeaveType.CASUAL.name(), Instant.now());
    }

    private Employee newEmployee() {
        String suffix = UUID.randomUUID().toString();
        Employee created = employees.save(new Employee(company.getId(), "E-" + suffix, "Tracked", "Person",
                "tracked-" + suffix + "@example.com", null, null, null, null, LocalDate.of(2024, 1, 1)));
        for (LeaveType leaveType : List.of(LeaveType.CASUAL, LeaveType.SICK, LeaveType.EARNED)) {
            accrualEligibility.saveAndFlush(new LeaveAccrualEligibility(company.getId(), created.getId(), leaveType,
                    LeaveAccrualEligibilityStatus.PENDING, LeaveAccrualEligibilitySource.LEGACY_BACKFILL,
                    "Historical employee requires authorized reconciliation"));
        }
        return created;
    }

    private void reconcileEligibility(Employee target) {
        accrualEligibilityService.markReconciled(company.getId(), target.getId(), LeaveType.CASUAL,
                approver.getId(), "Integration test explicitly authorizes eligible accrual");
    }

    private LeavePolicyVersion versionWithCarryLimit(int expiryMonths) {
        return policyVersions.saveAndFlush(new LeavePolicyVersion(basePolicy.getId(), company.getId(),
                LeaveType.CASUAL, 1, BigDecimal.TEN, ANNUAL, PERIODIC, true,
                LeavePolicyYearType.CALENDAR, 1, 1, LocalDate.of(2024, 1, 1), null,
                LeaveJoiningDateRule.PRORATE, null, null, LeavePolicyRoundingMode.HALF_UP, 2,
                null, BigDecimal.valueOf(3), expiryMonths, false, false, false,
                ALL_EMPLOYEES, false, true, approver.getId()));
    }

    private LeavePolicyVersion automaticPolicyVersion() {
        return automaticPolicyVersion(false);
    }

    private LeavePolicyVersion automaticPolicyVersion(boolean allowNegativeBalance) {
        return policyVersions.saveAndFlush(new LeavePolicyVersion(basePolicy.getId(), company.getId(),
                LeaveType.CASUAL, 1, BigDecimal.TEN, ANNUAL, PERIODIC, true,
                LeavePolicyYearType.CALENDAR, 1, 1, LocalDate.of(2024, 1, 1), null,
                LeaveJoiningDateRule.PRORATE, null, null, LeavePolicyRoundingMode.HALF_UP, 2,
                null, BigDecimal.ZERO, 0, allowNegativeBalance, false, false, ALL_EMPLOYEES,
                com.workmark.leave.entity.LeaveExcessEntitlementTreatment.UNSPECIFIED, null,
                allowNegativeBalance ? new BigDecimal("-2.00") : null,
                allowNegativeBalance ? "Recover approved negative leave through future accrual" : null,
                true, true, approver.getId()));
    }

    private LeavePolicyVersion deferredPolicyVersion() {
        return policyVersions.saveAndFlush(new LeavePolicyVersion(basePolicy.getId(), company.getId(),
                LeaveType.CASUAL, 1, BigDecimal.valueOf(15), ANNUAL, PERIODIC, true,
                LeavePolicyYearType.CALENDAR, 1, 1, LocalDate.of(2024, 1, 1), null,
                LeaveJoiningDateRule.PRORATE, null, null, LeavePolicyRoundingMode.HALF_UP, 2,
                BigDecimal.valueOf(10), BigDecimal.valueOf(5), 0, false, false, false,
                ALL_EMPLOYEES,
                com.workmark.leave.entity.LeaveExcessEntitlementTreatment.DEFERRED,
                null, null, null, true, true, approver.getId()));
    }

    private LeavePolicyVersion monthlyAutomaticPolicyVersion() {
        return policyVersions.saveAndFlush(new LeavePolicyVersion(basePolicy.getId(), company.getId(),
                LeaveType.CASUAL, 1, BigDecimal.TEN, com.workmark.leave.entity.LeaveAccrualFrequency.MONTHLY,
                PERIODIC, true, LeavePolicyYearType.CALENDAR, 1, 1, LocalDate.of(2024, 1, 1), null,
                LeaveJoiningDateRule.PRORATE, null, null, LeavePolicyRoundingMode.HALF_UP, 2,
                null, BigDecimal.ZERO, 0, false, false, false,
                ALL_EMPLOYEES, true, true, approver.getId()));
    }

    private void addEmploymentHistory(Employee target, LocalDate joiningDate) {
        employmentEvents.saveAndFlush(new EmployeeEmploymentEvent(company.getId(), target.getId(),
                EmploymentEventType.HIRED, joiningDate, null,
                com.workmark.employee.entity.EmployeeStatus.ACTIVE, null, joiningDate, approver.getId(),
                "Test employment history"));
        employmentPeriods.saveAndFlush(new EmployeeEmploymentPeriod(company.getId(), target.getId(),
                joiningDate, approver.getId(), "Test eligible period"));
    }

    private LeaveEntitlementCalculator.Calculation calculation(LeavePolicyVersion policy,
                                                               LeavePolicyCalendar.PolicyYear year,
                                                               LeavePolicyCalendar.AccrualPeriod period,
                                                               BigDecimal target, BigDecimal periodEarned) {
        return new LeaveEntitlementCalculator.Calculation(policy.getId(), year, period,
                31, year.dayCount(), target, target, BigDecimal.ZERO, periodEarned, target,
                periodEarned, BigDecimal.ZERO, true, false,
                LeaveEntitlementCalculator.ResultStatus.CALCULATED);
    }

    private LeaveBalanceEntry trackedCarryLot(Employee trackedEmployee, LeavePolicyVersion policy,
                                              String key, Instant effectiveAt, Instant expiresAt,
                                              BigDecimal amount) {
        LeaveBalanceOperation operation = operations.saveAndFlush(new LeaveBalanceOperation(
                company.getId(), trackedEmployee.getId(), LeaveType.CASUAL,
                LeaveBalanceOperationType.CARRY_FORWARD, key, policy.getId(),
                LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 1),
                LocalDate.of(2024, 12, 31), BigDecimal.ZERO.setScale(2),
                amount, amount, null, approver.getId(), "Test carry-forward lot"));
        return entries.saveAndFlush(new LeaveBalanceEntry(
                company.getId(), trackedEmployee.getId(), LeaveType.CASUAL,
                LeaveTransactionType.CARRY_FORWARD, amount, null, approver.getId(),
                "Test carry-forward lot", effectiveAt, expiresAt, operation.getId(),
                policy.getId(), LocalDate.of(2024, 1, 1),
                LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31), null));
    }

    private LeaveBalanceEntry trackedCredit(Employee trackedEmployee, LeavePolicyVersion policy,
                                            BigDecimal amount, LeaveTransactionType transactionType,
                                            LeaveBalanceOperationType operationType, String key) {
        LocalDate yearStart = LocalDate.of(2024, 1, 1);
        LeaveBalanceOperation operation = operations.saveAndFlush(new LeaveBalanceOperation(
                company.getId(), trackedEmployee.getId(), LeaveType.CASUAL, operationType, key,
                policy.getId(), yearStart, yearStart, LocalDate.of(2024, 12, 31),
                amount, amount, amount, null, approver.getId(), "Test tracked credit"));
        return entries.saveAndFlush(new LeaveBalanceEntry(company.getId(), trackedEmployee.getId(),
                LeaveType.CASUAL, transactionType, amount, null, approver.getId(), "Test tracked credit",
                LocalDate.of(2024, 1, 1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant(), null,
                operation.getId(), policy.getId(), yearStart, yearStart, LocalDate.of(2024, 12, 31), null));
    }

    private long countForOperation(UUID operationId) {
        return entries.findByOperationId(operationId).stream().count();
    }

    private List<Boolean> concurrently(CheckedRunnable first, CheckedRunnable second) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try {
            for (CheckedRunnable operation : List.of(first, second)) {
                results.add(executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    try {
                        operation.run();
                        return true;
                    } catch (ApiException | org.springframework.dao.DataIntegrityViolationException exception) {
                        return false;
                    }
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            return List.of(results.get(0).get(30, TimeUnit.SECONDS), results.get(1).get(30, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface CheckedRunnable {
        void run() throws Exception;
    }
}
