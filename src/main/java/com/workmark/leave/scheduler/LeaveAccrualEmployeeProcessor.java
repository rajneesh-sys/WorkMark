package com.workmark.leave.scheduler;

import com.workmark.company.entity.CompanyStatus;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.entity.EmployeeStatus;
import com.workmark.leave.entity.LeaveAccrualEligibilityStatus;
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

    public LeaveAccrualEmployeeProcessor(LeaveAccrualEligibilityRepository eligibility,
                                          EmploymentEligibilityResolver employmentResolver,
                                          LeaveBalanceOperationRepository operations,
                                          LeaveBalanceEntryRepository entries,
                                          LeaveEntitlementCalculator calculator,
                                          LeaveAccrualLedgerService ledger,
                                          LeaveAccrualRunItemRepository runItems,
                                          LeaveAccrualDuePeriodDiscovery discovery,
                                          LeaveAccrualSchedulerProperties properties) {
        this.eligibility = eligibility;
        this.employmentResolver = employmentResolver;
        this.operations = operations;
        this.entries = entries;
        this.calculator = calculator;
        this.ledger = ledger;
        this.runItems = runItems;
        this.discovery = discovery;
        this.properties = properties;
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
                processPolicy(context, employee, employment, scope.version());
            }
        }
        if (hasSupportedPolicy) {
            context.counters().eligibleEmployee();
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

            ledger.postAutomaticAccrual(context.companyId(), employee.getId(), policy, calculation)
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
