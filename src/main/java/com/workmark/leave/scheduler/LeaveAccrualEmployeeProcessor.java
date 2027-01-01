package com.workmark.leave.scheduler;

import com.workmark.company.entity.CompanyStatus;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.entity.EmployeeStatus;
import com.workmark.leave.entity.LeaveAccrualEligibilityStatus;
import com.workmark.leave.entity.LeaveBalanceEntry;
import com.workmark.leave.entity.LeaveBalanceOperation;
import com.workmark.leave.entity.LeaveBalanceOperationType;
import com.workmark.leave.entity.LeaveDeferredEntitlement;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeaveAccrualEligibilityRepository;
import com.workmark.leave.repository.LeaveBalanceEntryRepository;
import com.workmark.leave.repository.LeaveBalanceOperationRepository;
import com.workmark.leave.service.EmploymentEligibilityResolver;
import com.workmark.leave.service.EmploymentEligibilityResolver.EmploymentSnapshot;
import com.workmark.leave.service.LeaveAccrualLedgerService;
import com.workmark.leave.service.LeaveDeferredEntitlementService;
import com.workmark.leave.service.LeaveEntitlementCalculator;
import com.workmark.leave.service.LeavePolicyCalendar;
import com.workmark.leave.service.LeavePolicyCalendar.AccrualPeriod;
import com.workmark.leave.service.LeavePolicyCalendar.PolicyYear;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class LeaveAccrualEmployeeProcessor {
    private static final List<LeaveBalanceOperationType> ENTITLEMENT_OPERATIONS =
            List.of(LeaveBalanceOperationType.INITIAL_ALLOCATION, LeaveBalanceOperationType.PERIODIC_ACCRUAL);

    private final LeaveAccrualEligibilityRepository eligibility;
    private final EmploymentEligibilityResolver employmentResolver;
    private final LeaveBalanceOperationRepository operations;
    private final LeaveBalanceEntryRepository entries;
    private final LeaveEntitlementCalculator calculator;
    private final LeaveAccrualLedgerService ledger;
    private final LeaveAccrualRunItemRecorder itemRecorder;
    private final LeaveAccrualDuePeriodDiscovery discovery;
    private final LeaveAccrualSchedulerProperties properties;
    private final LeaveDeferredEntitlementService deferred;

    public LeaveAccrualEmployeeProcessor(LeaveAccrualEligibilityRepository eligibility,
                                          EmploymentEligibilityResolver employmentResolver,
                                          LeaveBalanceOperationRepository operations,
                                          LeaveBalanceEntryRepository entries,
                                          LeaveEntitlementCalculator calculator,
                                          LeaveAccrualLedgerService ledger,
                                          LeaveAccrualRunItemRecorder itemRecorder,
                                          LeaveAccrualDuePeriodDiscovery discovery,
                                          LeaveAccrualSchedulerProperties properties,
                                          LeaveDeferredEntitlementService deferred) {
        this.eligibility = eligibility;
        this.employmentResolver = employmentResolver;
        this.operations = operations;
        this.entries = entries;
        this.calculator = calculator;
        this.ledger = ledger;
        this.itemRecorder = itemRecorder;
        this.discovery = discovery;
        this.properties = properties;
        this.deferred = deferred;
    }

    @Transactional
    public void process(LeaveAccrualTenantContext context, Employee employee) {
        context.counters().employeeEvaluated();
        if (employee.getStatus() != EmployeeStatus.ACTIVE) {
            for (LeaveType leaveType : paidTypes()) {
                record(context, employee, leaveType, null, null, null, null,
                        LeaveAccrualItemEventType.EMPLOYEE, LeaveAccrualItemOutcome.SKIPPED,
                        LeaveAccrualReasonCode.EMPLOYEE_INACTIVE, null,
                        BigDecimal.ZERO, null, null, null);
            }
            context.counters().skippedEmployee();
            return;
        }

        EmploymentSnapshot employment = employmentResolver.snapshot(
                context.companyId(), employee, context.today());
        if (employment.status() == EmploymentEligibilityResolver.Status.MISSING) {
            recordEmployeeFailure(context, employee, LeaveAccrualReasonCode.MISSING_EMPLOYMENT_HISTORY);
            context.counters().skippedEmployee();
            return;
        }
        if (employment.status() == EmploymentEligibilityResolver.Status.AMBIGUOUS) {
            recordEmployeeFailure(context, employee, LeaveAccrualReasonCode.AMBIGUOUS_EMPLOYMENT_HISTORY);
            context.counters().skippedEmployee();
            return;
        }

        boolean hasSupportedPolicy = false;
        Set<LeaveType> lifecycleProcessed = EnumSet.noneOf(LeaveType.class);
        RunBudget budget = new RunBudget(properties.getMaxPostingsPerEmployeePerRun());
        for (LeaveType leaveType : paidTypes()) {
            LeaveAccrualEligibilityStatus enrolled = eligibility
                    .findByCompanyIdAndEmployeeIdAndLeaveType(context.companyId(), employee.getId(), leaveType)
                    .map(value -> value.getStatus())
                    .orElse(LeaveAccrualEligibilityStatus.PENDING);
            if (enrolled != LeaveAccrualEligibilityStatus.VERIFIED_NEW_HIRE
                    && enrolled != LeaveAccrualEligibilityStatus.RECONCILED) {
                context.counters().incrementPendingReconciliation();
                record(context, employee, leaveType, null, null, null, null,
                        LeaveAccrualItemEventType.EMPLOYEE, LeaveAccrualItemOutcome.SKIPPED,
                        LeaveAccrualReasonCode.PENDING_RECONCILIATION, null,
                        BigDecimal.ZERO, null, null, null);
                continue;
            }

            List<LeaveAccrualTenantContext.PolicyVersionScope> scopes = context.policies(leaveType);
            if (scopes.isEmpty()) {
                record(context, employee, leaveType, null, null, null, null,
                        LeaveAccrualItemEventType.EMPLOYEE, LeaveAccrualItemOutcome.SKIPPED,
                        LeaveAccrualReasonCode.NO_EFFECTIVE_POLICY, null,
                        BigDecimal.ZERO, null, null, null);
                continue;
            }

            for (LeaveAccrualTenantContext.PolicyVersionScope scope : scopes) {
                if (!scope.supported()) {
                    record(context, employee, leaveType, scope.version().getId(), null, null, null,
                            LeaveAccrualItemEventType.PERIODIC_ACCRUAL,
                            LeaveAccrualItemOutcome.SKIPPED,
                            scope.unsupportedReason(), null, BigDecimal.ZERO, null, null, null);
                    context.counters().unsupportedPolicy();
                    continue;
                }
                if (!scope.appliesTo(employee.getDepartmentId())) {
                    record(context, employee, leaveType, scope.version().getId(), null, null, null,
                            LeaveAccrualItemEventType.EMPLOYEE, LeaveAccrualItemOutcome.SKIPPED,
                            LeaveAccrualReasonCode.DEPARTMENT_NOT_ELIGIBLE, null,
                            BigDecimal.ZERO, null, null, null);
                    continue;
                }
                if (!scope.version().isActive() || !scope.version().isEligibilityFinalized()
                        || (context.mode() == LeaveAccrualProcessingMode.EXECUTE
                            && !scope.version().isAutomaticAllocationEnabled())) {
                    record(context, employee, leaveType, scope.version().getId(), null, null, null,
                            LeaveAccrualItemEventType.EMPLOYEE, LeaveAccrualItemOutcome.SKIPPED,
                            LeaveAccrualReasonCode.ALLOCATION_NOT_ENABLED, null,
                            BigDecimal.ZERO, null, null, null);
                    continue;
                }
                hasSupportedPolicy = true;
                if (lifecycleProcessed.add(leaveType)) {
                    processLifecycle(context, employee, scope.version(), budget);
                }
                processPolicy(context, employee, employment, scope.version(), budget);
            }
        }
        if (hasSupportedPolicy) {
            context.counters().eligibleEmployee();
        }
    }

    private void processLifecycle(LeaveAccrualTenantContext context, Employee employee,
                                  LeavePolicyVersion policy, RunBudget budget) {
        if (policy.getLeaveType() == LeaveType.UNPAID) {
            return;
        }
        if (entries.hasUntrackedEntries(context.companyId(), employee.getId(),
                policy.getLeaveType().name())) {
            record(context, employee, policy.getLeaveType(), policy.getId(), null, null, null,
                    LeaveAccrualItemEventType.EMPLOYEE, LeaveAccrualItemOutcome.FLAGGED,
                    LeaveAccrualReasonCode.HISTORICAL_LEDGER_REQUIRES_RECONCILIATION,
                    "Historical or untracked ledger provenance blocks lifecycle carry/expiry",
                    BigDecimal.ZERO, null, null, null);
            context.counters().flaggedItem();
            return;
        }

        if (context.mode() == LeaveAccrualProcessingMode.DRY_RUN) {
            ZoneId zone = context.zone();
            for (LeaveDeferredEntitlementService.LifecyclePreview preview : deferred.previewLifecycle(
                    context.companyId(), employee.getId(), policy.getLeaveType(),
                    context.today(), budget.remaining())) {
                if (!budget.consume()) {
                    return;
                }
                LeaveDeferredEntitlement lot = preview.lot();
                record(context, employee, policy.getLeaveType(), lot.getPolicyVersionId(),
                        lot.getPolicyYearStart(), lot.getAccrualPeriodStart(), lot.getAccrualPeriodEnd(),
                        preview.effectiveDate(),
                        preview.expiry() ? LeaveAccrualItemEventType.EXPIRY
                                : LeaveAccrualItemEventType.PERIODIC_ACCRUAL,
                        LeaveAccrualItemOutcome.PROPOSED,
                        preview.expiry() ? LeaveAccrualReasonCode.CARRY_FORWARD_EXPIRY_DUE
                                : LeaveAccrualReasonCode.CREDIT_DUE,
                        "Dry-run deferred entitlement lifecycle proposal",
                        preview.amount(), null, null, null);
            }
            for (LeaveBalanceEntry expired : ledger.previewExpiredEntitlements(
                    context.companyId(), employee.getId(), policy.getLeaveType(), context.today())) {
                if (!budget.consume()) {
                    return;
                }
                record(context, employee, policy.getLeaveType(), expired.getPolicyVersionId(),
                        expired.getPolicyYearStart(), expired.getAccrualPeriodStart(),
                        expired.getAccrualPeriodEnd(), expired.getExpiresAt().atZone(zone).toLocalDate(),
                        LeaveAccrualItemEventType.EXPIRY, LeaveAccrualItemOutcome.PROPOSED,
                        LeaveAccrualReasonCode.CARRY_FORWARD_EXPIRY_DUE,
                        "Dry-run expiry proposal for an expired entitlement lot",
                        ledger.remainingEntitlement(expired), null, null, null);
            }
            for (LeaveBalanceEntryRepository.UnretiredPolicyYear unretired
                    : entries.findUnretiredAccrualLotYears(
                            context.companyId(), employee.getId(), policy.getLeaveType().name())) {
                LeavePolicyVersion sourcePolicy = context.allVersionsById().get(unretired.getPolicyVersionId());
                if (sourcePolicy == null) {
                    continue;
                }
                PolicyYear year = LeavePolicyCalendar.yearContaining(
                        sourcePolicy, unretired.getPolicyYearStart());
                if (!year.start().equals(unretired.getPolicyYearStart())
                        || !year.end().isBefore(context.today())) {
                    continue;
                }
                for (LeaveAccrualLedgerService.CarryForwardPreview preview
                        : ledger.previewCarryForward(context.companyId(), employee.getId(),
                                policy.getLeaveType(), year)) {
                    if (!budget.consume()) {
                        return;
                    }
                    LeaveBalanceEntry source = preview.source();
                    record(context, employee, policy.getLeaveType(), source.getPolicyVersionId(),
                            source.getPolicyYearStart(), source.getAccrualPeriodStart(),
                            source.getAccrualPeriodEnd(), preview.effectiveDate(),
                            preview.expiry() ? LeaveAccrualItemEventType.EXPIRY
                                    : LeaveAccrualItemEventType.CARRY_FORWARD,
                            LeaveAccrualItemOutcome.PROPOSED,
                            preview.expiry() ? LeaveAccrualReasonCode.CARRY_FORWARD_EXPIRY_DUE
                                    : LeaveAccrualReasonCode.YEAR_END_CARRY_FORWARD_DUE,
                            "Dry-run policy-year entitlement lifecycle proposal",
                            preview.amount(), null, null, null);
                }
            }
            return;
        }

        int deferredExpired = deferred.expireEligible(
                context.companyId(), employee.getId(), policy.getLeaveType(),
                context.runId(), context.today(), context.authorizedActor());
        int deferredReleased = deferred.releaseEligible(
                context.companyId(), employee.getId(), policy.getLeaveType(),
                context.runId(), context.today(), context.authorizedActor());
        if (deferredExpired > 0) {
            context.counters().flaggedItem();
        }
        if (deferredReleased > 0) {
            context.counters().postedOperation();
        }

        ledger.requireSchedulerLease(context.companyId(), context.runId());
        List<LeaveBalanceEntry> expiryEntries = ledger.expireDueCarryForwardBeforeMutation(
                context.companyId(), employee.getId(), policy.getLeaveType(), context.today(),
                context.authorizedActor(), context.runId());
        for (LeaveBalanceEntry expiry : expiryEntries) {
            record(context, employee, policy.getLeaveType(), expiry.getPolicyVersionId(),
                    expiry.getPolicyYearStart(), expiry.getAccrualPeriodStart(),
                    expiry.getAccrualPeriodEnd(), expiry.getEffectiveAt().atZone(context.zone()).toLocalDate(),
                    LeaveAccrualItemEventType.EXPIRY, LeaveAccrualItemOutcome.POSTED,
                    LeaveAccrualReasonCode.CARRY_FORWARD_EXPIRY_DUE,
                    "Due carry-forward entitlement expired",
                    expiry.getDeltaDays().abs(), expiry.getDeltaDays(),
                    null, expiry.getOperationId());
            context.counters().postedOperation();
        }

        Set<LocalDate> processedYears = new HashSet<>();
        for (LeaveBalanceEntryRepository.UnretiredPolicyYear unretired
                : entries.findUnretiredAccrualLotYears(
                        context.companyId(), employee.getId(), policy.getLeaveType().name())) {
            LeavePolicyVersion sourcePolicy = context.allVersionsById().get(unretired.getPolicyVersionId());
            if (sourcePolicy == null) {
                continue;
            }
            PolicyYear year = LeavePolicyCalendar.yearContaining(sourcePolicy, unretired.getPolicyYearStart());
            if (!year.start().equals(unretired.getPolicyYearStart())
                    || !year.end().isBefore(context.today())
                    || !processedYears.add(year.start())) {
                continue;
            }
            ledger.requireSchedulerLease(context.companyId(), context.runId());
            List<LeaveBalanceEntry> carryEntries = ledger.carryForward(
                    context.companyId(), employee.getId(), policy.getLeaveType(), year,
                    context.authorizedActor(), "Policy-year carry-forward and unused-entitlement expiry",
                    context.runId());
            for (LeaveBalanceEntry carry : carryEntries) {
                boolean previouslyPosted = itemRecorder.wasPosted(carry.getOperationId());
                LeaveAccrualItemEventType eventType =
                        carry.getTransactionType() == com.workmark.leave.entity.LeaveTransactionType.CARRY_FORWARD
                                ? LeaveAccrualItemEventType.CARRY_FORWARD
                                : LeaveAccrualItemEventType.EXPIRY;
                LeaveAccrualItemOutcome outcome = previouslyPosted
                        ? LeaveAccrualItemOutcome.DUPLICATE_PREVENTED : LeaveAccrualItemOutcome.POSTED;
                record(context, employee, policy.getLeaveType(), carry.getPolicyVersionId(),
                        carry.getPolicyYearStart(), carry.getAccrualPeriodStart(),
                        carry.getAccrualPeriodEnd(), carry.getEffectiveAt().atZone(context.zone()).toLocalDate(),
                        eventType, outcome,
                        eventType == LeaveAccrualItemEventType.CARRY_FORWARD
                                ? LeaveAccrualReasonCode.YEAR_END_CARRY_FORWARD_DUE
                                : LeaveAccrualReasonCode.CARRY_FORWARD_EXPIRY_DUE,
                        "Policy-year entitlement lifecycle operation",
                        carry.getDeltaDays().abs(),
                        outcome == LeaveAccrualItemOutcome.POSTED ? carry.getDeltaDays() : null,
                        null, carry.getOperationId());
                if (outcome == LeaveAccrualItemOutcome.POSTED) {
                    context.counters().postedOperation();
                } else {
                    context.counters().duplicatePrevented();
                }
            }
        }
    }

    private void processPolicy(LeaveAccrualTenantContext context, Employee employee,
                               EmploymentSnapshot employment, LeavePolicyVersion policy, RunBudget budget) {
        Set<String> existingKeys = Set.copyOf(operations.findIdempotencyKeys(
                context.companyId(), employee.getId(), policy.getLeaveType(),
                ENTITLEMENT_OPERATIONS));
        List<LeavePolicyVersion> policyVersions = context.policies(policy.getLeaveType()).stream()
                .map(LeaveAccrualTenantContext.PolicyVersionScope::version)
                .filter(LeaveAccrualDuePeriodDiscovery::supportedPolicyVersion)
                .filter(version -> EmploymentEligibilityResolver.samePolicyYearRules(policy, version))
                .toList();
        LeaveAccrualDuePeriodDiscovery.Discovery discoveryResult = discovery.discover(
                policyVersions, employment.intervals(), context.today(), context.lookbackFloor(), existingKeys);
        if (discoveryResult.flagged()) {
            record(context, employee, policy.getLeaveType(), policy.getId(), null, null,
                    null, context.today(), LeaveAccrualItemEventType.PERIODIC_ACCRUAL,
                    LeaveAccrualItemOutcome.FLAGGED, discoveryResult.flaggedReason(),
                    discoveryResult.flaggedDetail(), BigDecimal.ZERO, null, null, null);
            context.counters().flaggedItem();
            return;
        }

        for (LeaveAccrualDuePeriodDiscovery.DueEvent due : discoveryResult.events()) {
            if (!due.versionId().equals(policy.getId())) {
                continue;
            }
            if (!budget.consume()) {
                break;
            }
            context.counters().duePeriodDiscovered();
            if (due.catchUp()) {
                context.counters().catchUpPeriod();
            }

            PolicyYear year = due.year();
            AccrualPeriod period = due.period();
            LeavePolicyVersion duePolicy = due.version();
            BigDecimal earned = operations.sumEarnedEntitlement(
                    context.companyId(), employee.getId(), policy.getLeaveType(),
                    duePolicy.getId(), year.start(), ENTITLEMENT_OPERATIONS);
            BigDecimal previousEarnedFromLedger = earned == null ? BigDecimal.ZERO : earned;
            AccrualYear accrualYear = new AccrualYear(duePolicy.getId(), year.start());
            BigDecimal previouslyEarned = context.mode() == LeaveAccrualProcessingMode.DRY_RUN
                    ? budget.simulatedEarned.computeIfAbsent(accrualYear, ignored -> previousEarnedFromLedger)
                    : previousEarnedFromLedger;
            BigDecimal balance = entries.balance(context.companyId(), employee.getId(),
                    policy.getLeaveType().name(), Instant.now());
            BigDecimal ledgerBalance = balance == null ? BigDecimal.ZERO : balance;
            BigDecimal currentBalance = context.mode() == LeaveAccrualProcessingMode.DRY_RUN
                    ? budget.simulatedBalances.computeIfAbsent(policy.getLeaveType(), ignored -> ledgerBalance)
                    : ledgerBalance;
            LeaveEntitlementCalculator.Calculation calculation = calculator.calculate(
                    duePolicy, employment.joiningDate(), employment.intervals(), year, period,
                    context.today(), previouslyEarned, currentBalance);
            if (context.mode() == LeaveAccrualProcessingMode.DRY_RUN
                    && calculation.status() == LeaveEntitlementCalculator.ResultStatus.CALCULATED
                    && calculation.periodDue()) {
                budget.simulatedEarned.put(accrualYear,
                        previouslyEarned.add(calculation.earnedForPeriodDays()));
                budget.simulatedBalances.put(policy.getLeaveType(),
                        currentBalance.add(calculation.creditDueDays()));
            }

            if (calculation.status() != LeaveEntitlementCalculator.ResultStatus.CALCULATED
                    || !calculation.periodDue()
                    || calculation.earnedForPeriodDays().signum() <= 0) {
                record(context, employee, policy.getLeaveType(), duePolicy.getId(), year.start(),
                        period.start(), period.end(), due.effectiveDate(),
                        due.eventType(), LeaveAccrualItemOutcome.SKIPPED,
                        LeaveAccrualReasonCode.NO_CREDIT_DUE, null,
                        calculation.earnedForPeriodDays(), null, null, null);
                continue;
            }

            BigDecimal capped = calculation.cappedDays();
            if (context.mode() == LeaveAccrualProcessingMode.DRY_RUN) {
                record(context, employee, policy.getLeaveType(), duePolicy.getId(), year.start(),
                        period.start(), period.end(), due.effectiveDate(),
                        due.eventType(), LeaveAccrualItemOutcome.PROPOSED,
                        LeaveAccrualReasonCode.CREDIT_DUE, null,
                        calculation.creditDueDays(), null, capped.signum() > 0 ? capped : null, null);
                context.counters().proposedCredit();
                continue;
            }

            ledger.postAutomaticAccrual(context.companyId(), employee.getId(), duePolicy, calculation,
                    context.runId())
                    .ifPresentOrElse(entry -> {
                        LeaveBalanceOperation operation = operations.findByCompanyIdAndEmployeeIdAndLeaveTypeAndIdempotencyKey(
                                context.companyId(), employee.getId(), policy.getLeaveType(), due.operationKey())
                                .orElse(entry.getOperationId() == null ? null
                                        : operations.findById(entry.getOperationId()).orElse(null));
                        UUID operationId = operation == null ? null : operation.getId();
                        record(context, employee, policy.getLeaveType(), duePolicy.getId(), year.start(),
                                period.start(), period.end(), due.effectiveDate(),
                                due.eventType(), LeaveAccrualItemOutcome.POSTED,
                                LeaveAccrualReasonCode.CREDIT_DUE, null,
                                entry.getDeltaDays(), entry.getDeltaDays(), capped.signum() > 0 ? capped : null,
                                operationId);
                        context.counters().postedOperation();
                    }, () -> {
                        record(context, employee, policy.getLeaveType(), duePolicy.getId(), year.start(),
                                period.start(), period.end(), due.effectiveDate(),
                                due.eventType(), LeaveAccrualItemOutcome.DUPLICATE_PREVENTED,
                                LeaveAccrualReasonCode.CREDIT_DUE, null,
                                calculation.creditDueDays(), null, capped.signum() > 0 ? capped : null, null);
                        context.counters().duplicatePrevented();
                    });
        }
    }

    private void recordEmployeeFailure(LeaveAccrualTenantContext context, Employee employee,
                                       LeaveAccrualReasonCode reason) {
        for (LeaveType leaveType : paidTypes()) {
            record(context, employee, leaveType, null, null, null, null,
                    LeaveAccrualItemEventType.EMPLOYEE,
                    LeaveAccrualItemOutcome.FLAGGED, reason, null,
                    BigDecimal.ZERO, null, null, null);
        }
        context.counters().flaggedItem();
    }

    private void record(LeaveAccrualTenantContext context, Employee employee, LeaveType leaveType,
                        UUID policyVersionId, LocalDate policyYearStart, LocalDate periodStart,
                        LocalDate periodEnd, LocalDate effectiveDate,
                        LeaveAccrualItemEventType eventType, LeaveAccrualItemOutcome outcome,
                        LeaveAccrualReasonCode reason, String detail,
                        BigDecimal proposed, BigDecimal posted, BigDecimal capped, UUID operationId) {
        itemRecorder.record(new LeaveAccrualRunItem(
                context.runId(), context.companyId(), employee.getId(), leaveType, policyVersionId,
                policyYearStart, periodStart, periodEnd, effectiveDate, context.mode(),
                eventType, outcome, reason, detail, proposed, posted, capped, operationId));
    }

    private void record(LeaveAccrualTenantContext context, Employee employee, LeaveType leaveType,
                        UUID policyVersionId, LocalDate policyYearStart, LocalDate periodStart,
                        LocalDate periodEnd, LeaveAccrualItemEventType eventType,
                        LeaveAccrualItemOutcome outcome, LeaveAccrualReasonCode reason, String detail,
                        BigDecimal proposed, BigDecimal posted, BigDecimal capped, UUID operationId) {
        record(context, employee, leaveType, policyVersionId, policyYearStart, periodStart, periodEnd,
                context.today(), eventType, outcome, reason, detail, proposed, posted, capped, operationId);
    }

    private static List<LeaveType> paidTypes() {
        return List.of(LeaveType.CASUAL, LeaveType.SICK, LeaveType.EARNED);
    }

    private record AccrualYear(UUID policyVersionId, LocalDate policyYearStart) {}

    private static final class RunBudget {
        private int remaining;
        private final Map<AccrualYear, BigDecimal> simulatedEarned = new HashMap<>();
        private final Map<LeaveType, BigDecimal> simulatedBalances = new EnumMap<>(LeaveType.class);

        private RunBudget(int limit) {
            remaining = limit;
        }

        private boolean consume() {
            if (remaining <= 0) {
                return false;
            }
            remaining--;
            return true;
        }

        private int remaining() {
            return remaining;
        }
    }
}
