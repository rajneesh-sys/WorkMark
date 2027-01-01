package com.workmark.leave.scheduler;

import com.workmark.company.entity.CompanyStatus;
import com.workmark.company.repository.CompanyRepository;
import com.workmark.company.service.CompanyTimeZoneResolver;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.repository.EmployeeRepository;
import com.workmark.leave.entity.LeaveAccrualEligibilityStatus;
import com.workmark.leave.entity.LeaveExcessEntitlementTreatment;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeaveAccrualEligibilityRepository;
import com.workmark.leave.repository.LeavePolicyVersionDepartmentRepository;
import com.workmark.leave.repository.LeavePolicyVersionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class LeaveAccrualTenantProcessor {
    private static final Logger log = LoggerFactory.getLogger(LeaveAccrualTenantProcessor.class);
    private final CompanyRepository companies;
    private final CompanyTimeZoneResolver timeZones;
    private final EmployeeRepository employees;
    private final LeavePolicyVersionRepository policies;
    private final LeavePolicyVersionDepartmentRepository policyDepartments;
    private final LeaveAccrualEligibilityRepository eligibility;
    private final LeaveAccrualEmployeeProcessor employeeProcessor;
    private final LeaveAccrualExecutionGate gate;
    private final LeaveAccrualTenantClaimService claims;
    private final LeaveAccrualRunItemRepository runItems;
    private final LeaveAccrualFailureClassifier classifier;
    private final LeaveAccrualSchedulerMetrics metrics;
    private final LeaveAccrualSchedulerProperties properties;
    private final TransactionTemplate transactions;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public LeaveAccrualTenantProcessor(CompanyRepository companies,
                                       CompanyTimeZoneResolver timeZones,
                                       EmployeeRepository employees,
                                       LeavePolicyVersionRepository policies,
                                       LeavePolicyVersionDepartmentRepository policyDepartments,
                                       LeaveAccrualEligibilityRepository eligibility,
                                       LeaveAccrualEmployeeProcessor employeeProcessor,
                                       LeaveAccrualExecutionGate gate,
                                       LeaveAccrualTenantClaimService claims,
                                       LeaveAccrualRunItemRepository runItems,
                                       LeaveAccrualFailureClassifier classifier,
                                       LeaveAccrualSchedulerMetrics metrics,
                                       LeaveAccrualSchedulerProperties properties,
                                       PlatformTransactionManager transactionManager,
                                       JdbcTemplate jdbc, Clock clock) {
        this.companies = companies;
        this.timeZones = timeZones;
        this.employees = employees;
        this.policies = policies;
        this.policyDepartments = policyDepartments;
        this.eligibility = eligibility;
        this.employeeProcessor = employeeProcessor;
        this.gate = gate;
        this.claims = claims;
        this.runItems = runItems;
        this.classifier = classifier;
        this.metrics = metrics;
        this.properties = properties;
        this.transactions = new TransactionTemplate(transactionManager);
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public void process(UUID runId, UUID companyId, LeaveAccrualProcessingMode configuredMode,
                        LeaveAccrualRunCounters counters) {
        try {
            LeaveAccrualExecutionGate.Decision decision = gate.evaluate(companyId, configuredMode);
            if (!decision.allowed()) {
                counters.skippedEmployee();
                runItems.saveAndFlush(new LeaveAccrualRunItem(
                        runId, companyId, null, null, null, null, null, null, null,
                        LeaveAccrualProcessingMode.DRY_RUN, LeaveAccrualItemEventType.TENANT,
                        LeaveAccrualItemOutcome.SKIPPED, decision.blockedReason(),
                        "Tenant processing was blocked by a fail-closed control", BigDecimal.ZERO,
                        null, null, null));
                metrics.tenant(configuredMode, "skipped");
                return;
            }

            var company = companies.findById(companyId).orElseThrow();
            if (company.getStatus() != com.workmark.company.entity.CompanyStatus.ACTIVE) {
                throw new LeaveAccrualProcessingException(
                        LeaveAccrualFailureClass.ELIGIBILITY,
                        LeaveAccrualReasonCode.COMPANY_NOT_ACTIVE,
                        "Company lifecycle status is not ACTIVE");
            }
            ZoneId zone = timeZones.zoneFor(companyId);
            LocalDate today = LocalDate.now(clock.withZone(zone));
            LocalDate lookbackFloor = today.minusDays(properties.getMaxLookbackDays());

            List<LeavePolicyVersion> effective = policies.findAllByCompanyIdOrderByLeaveTypeAscEffectiveFromAscVersionAsc(
                            companyId).stream()
                    .filter(version -> version.getLeaveType() != LeaveType.UNPAID)
                    .filter(version -> !version.getEffectiveFrom().isAfter(today))
                    .toList();

            Map<LeaveType, List<LeaveAccrualTenantContext.PolicyVersionScope>> byType =
                    new EnumMap<>(LeaveType.class);
            Map<UUID, LeavePolicyVersion> versionsById = new HashMap<>();
            for (LeaveType leaveType : List.of(LeaveType.CASUAL, LeaveType.SICK, LeaveType.EARNED)) {
                List<LeaveAccrualTenantContext.PolicyVersionScope> scopes = new ArrayList<>();
                for (LeavePolicyVersion version : effective) {
                    if (version.getLeaveType() != leaveType) {
                        continue;
                    }
                    versionsById.put(version.getId(), version);
                    Set<UUID> departmentIds = null;
                    if (version.getEligibilityScope() == com.workmark.leave.entity.LeaveEligibilityScope.DEPARTMENTS) {
                        departmentIds = new HashSet<>();
                        for (var scope : policyDepartments.findAllByCompanyIdAndPolicyVersionId(
                                companyId, version.getId())) {
                            departmentIds.add(scope.getDepartmentId());
                        }
                        departmentIds = Set.copyOf(departmentIds);
                        if (departmentIds.isEmpty()) {
                            departmentIds = Set.of();
                        }
                    }
                    LeaveAccrualReasonCode unsupported = unsupportedReason(version);
                    scopes.add(new LeaveAccrualTenantContext.PolicyVersionScope(
                            version, departmentIds, unsupported));
                }
                byType.put(leaveType, List.copyOf(scopes));
            }

            LeaveAccrualTenantContext context = new LeaveAccrualTenantContext(
                    runId, companyId, configuredMode, decision.mode(), zone, today, lookbackFloor,
                    decision.authorizedActor(), byType, Map.copyOf(versionsById),
                    List.of(), counters);

            UUID after = claims.cursor(companyId, decision.mode());
            int processed = 0;
            UUID nextCursor = after;
            boolean passCompleted = true;
            while (processed < properties.getMaxEmployeesPerTenantPerRun()) {
                List<Employee> batch = after == null
                        ? employees.findFirstBatch(companyId, properties.getEmployeeBatchSize())
                        : employees.findBatchAfter(companyId, after, properties.getEmployeeBatchSize());
                if (batch.isEmpty()) {
                    break;
                }
                for (Employee employee : batch) {
                    if (processed >= properties.getMaxEmployeesPerTenantPerRun()) {
                        passCompleted = false;
                        break;
                    }
                    transactions.executeWithoutResult(status -> employeeProcessor.process(context, employee));
                    processed++;
                    nextCursor = employee.getId();
                    if (!claims.renew(runId, companyId, clock.instant())) {
                        throw new LeaveAccrualProcessingException(
                                LeaveAccrualFailureClass.CONCURRENCY_CONFLICT,
                                LeaveAccrualReasonCode.CONCURRENCY_CONFLICT,
                                "Tenant lease expired during the employee batch");
                    }
                }
                after = nextCursor;
                if (batch.size() < properties.getEmployeeBatchSize()) {
                    break;
                }
            }
            if (processed >= properties.getMaxEmployeesPerTenantPerRun() && nextCursor != null) {
                passCompleted = employees.findBatchAfter(companyId, nextCursor, 1).isEmpty();
            }
            if (processed == 0) {
                passCompleted = true;
                nextCursor = null;
            } else if (passCompleted) {
                nextCursor = null;
            }
            claims.release(runId, companyId, decision.mode(), nextCursor, passCompleted, clock.instant());
            metrics.tenant(decision.mode(), passCompleted ? "completed" : "backlog");
        } catch (Throwable throwable) {
            LeaveAccrualFailureClass failureClass = classifier.classify(throwable);
            LeaveAccrualReasonCode reasonCode = classifier.reasonCode(throwable, failureClass);
            String detail = classifier.detail(throwable);
            runItems.saveAndFlush(new LeaveAccrualRunItem(
                    runId, companyId, null, null, null, null, null, null, null,
                    configuredMode == LeaveAccrualProcessingMode.EXECUTE
                            ? LeaveAccrualProcessingMode.EXECUTE
                            : LeaveAccrualProcessingMode.DRY_RUN,
                    LeaveAccrualItemEventType.TENANT, LeaveAccrualItemOutcome.FAILED,
                    reasonCode, detail, null, null, null, null));
            var failure = claims.recordFailure(runId, companyId, failureClass, detail, clock.instant());
            counters.tenantFailed();
            counters.failedItem();
            metrics.failure(failureClass, "tenant");
            if (failure.attempts() > 1) {
                counters.retryAttempt();
                metrics.retry(failureClass);
            }
            log.warn("Leave accrual tenant processing failed: companyHash={} class={} reason={} halted={}",
                    Integer.toUnsignedString(companyId.hashCode()), failureClass, reasonCode, failure.halted());
        }
    }

    private LeaveAccrualReasonCode unsupportedReason(LeavePolicyVersion version) {
        if (version.getLeaveType() == LeaveType.UNPAID) {
            return LeaveAccrualReasonCode.UNSUPPORTED_POLICY_UNPAID;
        }
        if (version.getMaximumBalanceDays() != null
                && version.getExcessEntitlementTreatment() == LeaveExcessEntitlementTreatment.DEFERRED) {
            return LeaveAccrualReasonCode.UNSUPPORTED_POLICY_DEFERRED_EXCESS;
        }
        if (version.getMaximumBalanceDays() != null
                && (version.getExcessEntitlementTreatment() != LeaveExcessEntitlementTreatment.FORFEIT
                    || version.getForfeitureApprovalReference() == null
                    || version.getForfeitureApprovalReference().isBlank())) {
            return LeaveAccrualReasonCode.UNSUPPORTED_POLICY_CAP_WITHOUT_RULE;
        }
        if (version.isAllowNegativeBalance()
                && (version.getNegativeBalanceFloorDays() == null
                    || version.getNegativeBalanceFloorDays().signum() >= 0
                    || version.getNegativeBalanceRecoveryTerms() == null
                    || version.getNegativeBalanceRecoveryTerms().isBlank())) {
            return LeaveAccrualReasonCode.UNSUPPORTED_POLICY_NEGATIVE_BALANCE;
        }
        return null;
    }
}
