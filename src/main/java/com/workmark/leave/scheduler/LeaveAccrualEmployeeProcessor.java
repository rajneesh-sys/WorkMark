package com.workmark.leave.scheduler;

import com.workmark.company.entity.CompanyStatus;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.entity.EmployeeStatus;
import com.workmark.leave.entity.LeaveAccrualEligibilityStatus;
import com.workmark.leave.entity.LeaveBalanceEntry;
import com.workmark.leave.entity.LeaveBalanceOperation;
import com.workmark.leave.entity.LeaveBalanceOperationType;
import com.workmark.leave.entity.LeaveExcessEntitlementTreatment;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class LeaveAccrualEmployeeProcessor {
    private static final Logger log = LoggerFactory.getLogger(LeaveAccrualEmployeeProcessor.class);
    private static final List<LeaveBalanceOperationType> ENTITLEMENT_OPERATIONS =
            List.of(LeaveBalanceOperationType.INITIAL_ALLOCATION, LeaveBalanceOperationType.PERIODIC_ACCRUAL);

    private final LeaveAccrualEligibilityRepository eligibility;
    private final EmploymentEligibilityResolver employmentResolver;
    private final LeaveBalanceOperationRepository operations;
    private final LeaveBalanceEntryRepository entries;
    private final LeaveEntitlementCalculator calculator;
    private final LeaveAccrualLedgerService ledger;
    private final LeaveAccrualRunItemRepository runItems;
    private final LeaveAccrualDuePeriodDiscovery discovery;
    private final LeaveAccrualSchedulerProperties properties;
    private final LeaveDeferredEntitlementService deferred;

    public LeaveAccrualEmployeeProcessor(LeaveAccrualEligibilityRepository eligibility,
                                          EmploymentEligibilityResolver employmentResolver,
                                          LeaveBalanceOperationRepository operations,
                                          LeaveBalanceEntryRepository entries,
                                          LeaveEntitlementCalculator calculator,
                                          LeaveAccrualLedgerService ledger,
                                          LeaveAccrualRunItemRepository runItems,
                                          LeaveAccrualDuePeriodDiscovery discovery,
                                          LeaveAccrualSchedulerProperties properties,
                                          LeaveDeferredEntitlementService deferred) {
        this.eligibility = eligibility;
        this.employmentResolver = employmentResolver;
        this.operations = operations;
        this.entries = entries;
        this.calculator = calculator;
        this.ledger = ledger;
        this.runItems = runItems;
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
                        || !scope.version().isAutomaticAllocationEnabled()) {
                    record(context, employee, leaveType, scope.version().getId(), null, null, null,
                            LeaveAccrualItemEventType.EMPLOYEE, LeaveAccrualItemOutcome.SKIPPED,
                            LeaveAccrualReasonCode.ALLOCATION_NOT_ENABLED, null,
                            BigDecimal.ZERO, null, null, null);
                    continue;
                }
                hasSupportedPolicy = true;
                processLifecycle(context, employee, scope.version());
                processPolicy(context, employee, employment, scope.version());
            }
        }
        if (hasSupportedPolicy) {
            context.counters().eligibleEmployee();
        }
    }

    private void processLifecycle(LeaveAccrualTenantContext context, Employee employee,
                                  LeavePolicyVersion policy) {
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
            record(context, employee, policy.getLeaveType(), policy.getId(), null, null, null,
                    LeaveAccrualItemEventType.EXPIRY, LeaveAccrualItemOutcome.PROPOSED,
                    LeaveAccrualReasonCode.CARRY_FORWARD_EXPIRY_DUE,
                    "Dry-run expiry proposal only; no ledger mutation", BigDecimal.ZERO,
                    null, null, null);
            record(context, employee, policy.getLeaveType(), policy.getId(), null, null, null,
                    LeaveAccrualItemEventType.PERIODIC_ACCRUAL,
                    LeaveAccrualItemOutcome.PROPOSED,
                    LeaveAccrualReasonCode.CREDIT_DUE,
                    "Deferred-entitlement release proposed only; no ledger mutation",
                    BigDecimal.ZERO, null, null, null);
            record(context, employee, policy.getLeaveType(), policy.getId(), null, null, null,
                    LeaveAccrualItemEventType.CARRY_FORWARD, LeaveAccrualItemOutcome.PROPOSED,
                    LeaveAccrualReasonCode.YEAR_END_CARRY_FORWARD_DUE,
                    "Dry-run policy-year carry-forward proposal only; no ledger mutation",
                    BigDecimal.ZERO, null, null, null);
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
                context.authorizedActor());
        for (LeaveBalanceEntry expiry : expiryEntries) {
            record(context, employee, policy.getLeaveType(), policy.getId(),
                    expiry.getPolicyYearStart(), expiry.getAccrualPeriodStart(),
                    expiry.getAccrualPeriodEnd(), expiry.getEffectiveAt().atZone(context.zone()).toLocalDate(),
                    LeaveAccrualItemEventType.EXPIRY, LeaveAccrualItemOutcome.POSTED,
                    LeaveAccrualReasonCode.CARRY_FORWARD_EXPIRY_DUE,
                    "Due carry-forward entitlement expired",
                    expiry.getDeltaDays().abs(), expiry.getDeltaDays(),
                    null, expiry.getOperationId());
        }

        PolicyYear policyYearBeforeToday = LeavePolicyCalendar.yearContaining(policy,
                context.today().minusDays(1));
        if (policyYearBeforeToday.end().isBefore(context.lookbackFloor())) {
            return;
        }
        LocalDate firstDueDate = policyYearBeforeToday.end().plusDays(1);
        if (firstDueDate.isAfter(context.today())) {
            return;
        }
        try {
            ledger.requireSchedulerLease(context.companyId(), context.runId());
            List<com.workmark.leave.entity.LeaveBalanceEntry> carryEntries =
                    ledger.carryForward(context.companyId(), employee.getId(), policy.getLeaveType(),
                            policyYearBeforeToday, context.authorizedActor(),
                            "Policy-year carry-forward and unused-entitlement expiry");
            for (com.workmark.leave.entity.LeaveBalanceEntry carry : carryEntries) {
                LeaveAccrualItemEventType eventType =
                        carry.getTransactionType() == com.workmark.leave.entity.LeaveTransactionType.CARRY_FORWARD
                                ? LeaveAccrualItemEventType.CARRY_FORWARD
                                : LeaveAccrualItemEventType.EXPIRY;
                record(context, employee, policy.getLeaveType(), policy.getId(),
                        carry.getPolicyYearStart(), carry.getAccrualPeriodStart(),
                        carry.getAccrualPeriodEnd(),
                        carry.getEffectiveAt().atZone(context.zone()).toLocalDate(),
                        eventType, LeaveAccrualItemOutcome.POSTED,
                        eventType == LeaveAccrualItemEventType.CARRY_FORWARD
                                ? LeaveAccrualReasonCode.YEAR_END_CARRY_FORWARD_DUE
                                : LeaveAccrualReasonCode.CARRY_FORWARD_EXPIRY_DUE,
                        "Policy-year entitlement lifecycle operation",
                        carry.getDeltaDays().abs(), carry.getDeltaDays(), null,
                        carry.getOperationId());
            }
        } catch (RuntimeException exception) {
            throw new LeaveAccrualProcessingException(
                    LeaveAccrualFailureClass.ELIGIBILITY,
                    LeaveAccrualReasonCode.POLICY_YEAR_CHANGE_REQUIRES_RECONCILIATION,
                    "Carry-forward lifecycle is blocked: " + exception.getClass().getSimpleName());
        }
    }

    private void processPolicy(LeaveAccrualTenantContext context, Employee employee,
                               EmploymentSnapshot employment, LeavePolicyVersion policy) {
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
                    context.today(), LeaveAccrualItemEventType.PERIODIC_ACCRUAL,
                    LeaveAccrualItemOutcome.FLAGGED, discoveryResult.flaggedReason(),
                    discoveryResult.flaggedDetail(), BigDecimal.ZERO, null, null, null);
            context.counters().flaggedItem();
            return;
        }

        int postings = 0;
        for (LeaveAccrualDuePeriodDiscovery.DueEvent due : discoveryResult.events()) {
            if (postings >= properties.getMaxPostingsPerEmployeePerRun()) {
                break;
            }
            context.counters().duePeriodDiscovered();
            if (due.catchUp()) {
                context.counters().catchUpPeriod();
            }

            PolicyYear year = due.year();
            AccrualPeriod period = due.period();
            BigDecimal earned = operations.sumEarnedEntitlement(
                    context.companyId(), employee.getId(), policy.getLeaveType(),
                    policy.getId(), year.start(), ENTITLEMENT_OPERATIONS);
            BigDecimal previouslyEarned = earned == null ? BigDecimal.ZERO : earned;
            BigDecimal balance = entries.balance(context.companyId(), employee.getId(),
                    policy.getLeaveType().name(), java.time.Instant.now())
                    ;
            BigDecimal currentBalance = balance == null ? BigDecimal.ZERO : balance;
            LeaveEntitlementCalculator.Calculation calculation = calculator.calculate(
                    policy, employment.joiningDate(), employment.intervals(), year, period,
                    context.today(), previouslyEarned, currentBalance);

            if (calculation.status() != LeaveEntitlementCalculator.ResultStatus.CALCULATED
                    || !calculation.periodDue()
                    || calculation.earnedForPeriodDays().signum() <= 0) {
                record(context, employee, policy.getLeaveType(), policy.getId(), year.start(),
                        period.start(), period.end(), due.effectiveDate(),
                        due.eventType(), LeaveAccrualItemOutcome.SKIPPED,
                        LeaveAccrualReasonCode.NO_CREDIT_DUE, null,
                        calculation.earnedForPeriodDays(), null, null, null);
                continue;
            }

            BigDecimal capped = calculation.cappedDays();
            if (context.mode() == LeaveAccrualProcessingMode.DRY_RUN) {
                record(context, employee, policy.getLeaveType(), policy.getId(), year.start(),
                        period.start(), period.end(), due.effectiveDate(),
                        due.eventType(), LeaveAccrualItemOutcome.PROPOSED,
                        LeaveAccrualReasonCode.CREDIT_DUE, null,
                        calculation.creditDueDays(), null, capped.signum() > 0 ? capped : null, null);
                context.counters().proposedCredit();
                continue;
            }

            ledger.postAutomaticAccrual(context.companyId(), employee.getId(), policy, calculation,
                    context.runId())
                    .ifPresentOrElse(entry -> {
                        LeaveBalanceOperation operation = operations.findByCompanyIdAndEmployeeIdAndLeaveTypeAndIdempotencyKey(
                                context.companyId(), employee.getId(), policy.getLeaveType(), due.operationKey())
                                .orElse(entry.getOperationId() == null ? null
                                        : operations.findById(entry.getOperationId()).orElse(null));
                        UUID operationId = operation == null ? null : operation.getId();
                        record(context, employee, policy.getLeaveType(), policy.getId(), year.start(),
                                period.start(), period.end(), due.effectiveDate(),
                                due.eventType(), LeaveAccrualItemOutcome.POSTED,
                                LeaveAccrualReasonCode.CREDIT_DUE, null,
                                entry.getDeltaDays(), entry.getDeltaDays(), capped.signum() > 0 ? capped : null,
                                operationId);
                        context.counters().postedOperation();
                    }, () -> {
                        record(context, employee, policy.getLeaveType(), policy.getId(), year.start(),
                                period.start(), period.end(), due.effectiveDate(),
                                due.eventType(), LeaveAccrualItemOutcome.DUPLICATE_PREVENTED,
                                LeaveAccrualReasonCode.CREDIT_DUE, null,
                                calculation.creditDueDays(), null, capped.signum() > 0 ? capped : null, null);
                        context.counters().duplicatePrevented();
                    });
            postings++;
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
        runItems.saveAndFlush(new LeaveAccrualRunItem(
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
}
