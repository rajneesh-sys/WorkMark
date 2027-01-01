package com.workmark.leave.service;

import com.workmark.common.exception.ApiException;
import com.workmark.company.service.CompanyTimeZoneResolver;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.entity.EmployeeEmploymentEvent.EmploymentEventType;
import com.workmark.employee.entity.EmployeeStatus;
import com.workmark.employee.repository.EmployeeEmploymentEventRepository;
import com.workmark.employee.repository.EmployeeEmploymentPeriodRepository;
import com.workmark.employee.repository.EmployeeRepository;
import com.workmark.leave.entity.LeaveBalanceEntry;
import com.workmark.leave.entity.LeaveBalanceOperation;
import com.workmark.leave.entity.LeaveBalanceOperationType;
import com.workmark.leave.entity.LeaveAccrualEligibilityStatus;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeaveTransactionType;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeaveBalanceEntryRepository;
import com.workmark.leave.repository.LeaveBalanceOperationRepository;
import com.workmark.leave.repository.LeavePolicyVersionRepository;
import com.workmark.leave.service.LeaveEntitlementCalculator.Calculation;
import com.workmark.leave.service.LeavePolicyCalendar.PolicyYear;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class LeaveAccrualLedgerService {
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private final EmployeeRepository employees;
    private final EmployeeEmploymentEventRepository employmentEvents;
    private final EmployeeEmploymentPeriodRepository employmentPeriods;
    private final LeavePolicyVersionRepository policies;
    private final LeaveBalanceEntryRepository entries;
    private final LeaveBalanceOperationRepository operations;
    private final CompanyTimeZoneResolver timeZones;
    private final Clock clock;
    private final JdbcTemplate jdbc;
    private final LeaveAccrualEligibilityService accrualEligibility;

    public LeaveAccrualLedgerService(EmployeeRepository employees,
                                     EmployeeEmploymentEventRepository employmentEvents,
                                     EmployeeEmploymentPeriodRepository employmentPeriods,
                                     LeavePolicyVersionRepository policies,
                                     LeaveBalanceEntryRepository entries,
                                     LeaveBalanceOperationRepository operations,
                                     CompanyTimeZoneResolver timeZones, Clock clock, JdbcTemplate jdbc,
                                     LeaveAccrualEligibilityService accrualEligibility) {
        this.employees = employees;
        this.employmentEvents = employmentEvents;
        this.employmentPeriods = employmentPeriods;
        this.policies = policies;
        this.entries = entries;
        this.operations = operations;
        this.timeZones = timeZones;
        this.clock = clock;
        this.jdbc = jdbc;
        this.accrualEligibility = accrualEligibility;
    }

    @Transactional
    public Optional<LeaveBalanceEntry> postAutomaticAccrual(UUID companyId, UUID employeeId,
                                                             LeavePolicyVersion policy,
                                                             Calculation calculation) {
        return postAutomaticAccrual(companyId, employeeId, policy, calculation, null);
    }

    @Transactional
    public Optional<LeaveBalanceEntry> postAutomaticAccrual(UUID companyId, UUID employeeId,
                                                             LeavePolicyVersion policy,
                                                             Calculation calculation, UUID schedulerRunId) {
        if (schedulerRunId != null) {
            requireSchedulerLease(companyId, schedulerRunId);
        }
        LeavePolicyVersion persistedPolicy = requirePaidPolicy(companyId, policy);
        if (!persistedPolicy.isActive() || !persistedPolicy.isEligibilityFinalized()
                || !persistedPolicy.isAutomaticAllocationEnabled()) {
            throw conflict("Automatic allocation is not enabled for this finalized policy version");
        }
        if (calculation.status() != LeaveEntitlementCalculator.ResultStatus.CALCULATED
                || !calculation.periodDue() || calculation.earnedForPeriodDays().signum() <= 0) {
            return Optional.empty();
        }
        if (!persistedPolicy.getId().equals(calculation.policyVersionId())) {
            throw conflict("Entitlement calculation does not match the policy version");
        }
        Employee employee = lockEmployee(companyId, employeeId);
        if (schedulerRunId != null) {
            requireSchedulerLease(companyId, schedulerRunId);
        }
        validateNewEmployeeAutomaticEligibility(companyId, employee, persistedPolicy.getLeaveType());
        expireDueCarryForwardBeforeMutation(companyId, employeeId, persistedPolicy.getLeaveType(),
                LocalDate.now(clock.withZone(timeZones.zoneFor(companyId))), null);

        BigDecimal earnedSoFar = operations.sumEarnedEntitlement(companyId, employeeId,
                persistedPolicy.getLeaveType(), persistedPolicy.getId(), calculation.policyYear().start(),
                List.of(LeaveBalanceOperationType.INITIAL_ALLOCATION, LeaveBalanceOperationType.PERIODIC_ACCRUAL));
        if (earnedSoFar == null) {
            earnedSoFar = ZERO;
        }
        BigDecimal remainingEntitlement = calculation.targetEntitlementDays().subtract(earnedSoFar)
                .max(ZERO).setScale(2, RoundingMode.DOWN);
        BigDecimal requested = remainingEntitlement.setScale(2, RoundingMode.UNNECESSARY);
        if (requested.signum() <= 0) {
            return Optional.empty();
        }
        Instant postedAt = clock.instant();
        BigDecimal balanceBefore = balance(companyId, employeeId, persistedPolicy.getLeaveType(), postedAt);
        BigDecimal posted = capCredit(companyId, employeeId, persistedPolicy, requested, postedAt);
        LeaveBalanceOperationType operationType = accrualOperationType(persistedPolicy);
        LeaveTransactionType transactionType = operationType == LeaveBalanceOperationType.INITIAL_ALLOCATION
                ? LeaveTransactionType.ALLOCATION : LeaveTransactionType.ACCRUAL;
        String key = accrualKey(operationType, persistedPolicy.getId(), calculation);
        String reason = operationType == LeaveBalanceOperationType.INITIAL_ALLOCATION
                ? "Prorated initial allocation under leave policy version " + persistedPolicy.getVersion()
                    + " for policy year starting " + calculation.policyYear().start()
                : "Automatic accrual under leave policy version " + persistedPolicy.getVersion()
                    + " for accrual period " + calculation.accrualPeriod().start()
                    + " through " + calculation.accrualPeriod().end();
        Optional<LeaveBalanceEntry> entry = record(companyId, employeeId, persistedPolicy.getLeaveType(),
                operationType, transactionType, key,
                persistedPolicy.getId(), calculation.policyYear().start(), calculation.accrualPeriod().start(),
                calculation.accrualPeriod().end(),
                requested, requested, posted, null, null, reason,
                creditEffectiveAt(companyId, calculation));
        entry.ifPresent(credit -> applyDebtOffsets(companyId, employeeId, persistedPolicy.getLeaveType(),
                credit, balanceBefore, postedAt));
        BigDecimal deferredAmount = requested.subtract(posted).max(ZERO);
        if (deferredAmount.signum() > 0
                && persistedPolicy.getExcessEntitlementTreatment()
                == com.workmark.leave.entity.LeaveExcessEntitlementTreatment.DEFERRED) {
            UUID sourceOperationId = entry.map(LeaveBalanceEntry::getOperationId)
                    .orElseGet(() -> operations
                            .findByCompanyIdAndEmployeeIdAndLeaveTypeAndIdempotencyKey(
                                    companyId, employeeId, persistedPolicy.getLeaveType(), key)
                            .orElseThrow(() -> conflict("Deferred entitlement source operation is missing"))
                            .getId());
            createDeferredLot(companyId, employeeId, persistedPolicy, calculation,
                    deferredAmount, sourceOperationId);
        }
        return entry;
    }

    @Transactional
    public LeaveBalanceEntry postManualTransaction(UUID companyId, UUID employeeId, LeaveType leaveType,
                                                    LeaveTransactionType transactionType, BigDecimal deltaDays,
                                                    UUID leaveRequestId, UUID actorId, String reason,
                                                    LeavePolicyVersion policyVersion,
                                                    boolean allowNegativeBalance,
                                                    BigDecimal negativeBalanceFloorDays) {
        if (leaveType == LeaveType.UNPAID) {
            throw conflict("Unpaid leave does not use a paid balance ledger");
        }
        if (deltaDays == null || deltaDays.signum() == 0) {
            throw new IllegalArgumentException("Leave ledger transaction must have a non-zero delta");
        }
        Employee employee = lockEmployee(companyId, employeeId);
        expireDueCarryForwardBeforeMutation(companyId, employeeId, leaveType,
                LocalDate.now(clock.withZone(timeZones.zoneFor(companyId))), actorId);
        BigDecimal currentBalance = balance(companyId, employeeId, leaveType, clock.instant());
        validateNegativeBalance(currentBalance.add(deltaDays), allowNegativeBalance,
                negativeBalanceFloorDays);
        BigDecimal posted = deltaDays.signum() > 0 && policyVersion != null
                ? capCredit(companyId, employeeId, policyVersion, deltaDays, clock.instant()) : deltaDays;
        if (posted.compareTo(deltaDays) != 0) {
            throw conflict("The manual transaction would exceed the configured maximum balance");
        }
        String key = "manual:" + UUID.randomUUID();
        LeaveBalanceOperationType operationType = switch (transactionType) {
            case POLICY_ADJUSTMENT -> LeaveBalanceOperationType.POLICY_ADJUSTMENT;
            case ELIGIBILITY_ADJUSTMENT -> LeaveBalanceOperationType.ELIGIBILITY_ADJUSTMENT;
            case EXPIRY -> LeaveBalanceOperationType.EXPIRY;
            default -> LeaveBalanceOperationType.MANUAL_ADJUSTMENT;
        };
        LeaveBalanceEntry entry = record(companyId, employee.getId(), leaveType, operationType,
                transactionType, key, policyVersion == null ? null : policyVersion.getId(),
                null, null, null, BigDecimal.ZERO.setScale(2), deltaDays, posted, null, actorId,
                reason, clock.instant()).orElse(null);
        accrualEligibility.invalidateForEmployeeChange(companyId, employee.getId(), actorId,
                "A manual leave balance transaction requires renewed entitlement reconciliation");
        if (posted.signum() > 0) {
            applyDebtOffsets(companyId, employeeId, leaveType, entry, currentBalance, clock.instant());
        } else if (posted.signum() < 0) {
            BigDecimal unallocated = allocateDebit(companyId, employeeId, leaveType, entry,
                    transactionType == LeaveTransactionType.EXPIRY ? "EXPIRY" : "DEBT_OFFSET",
                    clock.instant());
            if (transactionType == LeaveTransactionType.EXPIRY && unallocated.signum() > 0) {
                throw conflict("Expiry must be tied to a traceable leave credit lot");
            }
        }
        return entry;
    }

    @Transactional
    public LeaveBalanceEntry postConsumption(UUID companyId, UUID employeeId, LeaveType leaveType,
                                             BigDecimal days, UUID requestId, UUID actorId, String reason,
                                             LeavePolicyVersion policyVersion,
                                             boolean allowNegativeBalance,
                                             BigDecimal negativeBalanceFloorDays) {
        Employee employee = lockEmployee(companyId, employeeId);
        expireDueCarryForwardBeforeMutation(companyId, employeeId, leaveType,
                LocalDate.now(clock.withZone(timeZones.zoneFor(companyId))), actorId);
        BigDecimal currentBalance = balance(companyId, employeeId, leaveType, clock.instant());
        validateNegativeBalance(currentBalance.subtract(days), allowNegativeBalance,
                negativeBalanceFloorDays);
        String key = "leave-request:" + requestId + ":CONSUMPTION";
        LeaveBalanceEntry entry = record(companyId, employee.getId(), leaveType,
                LeaveBalanceOperationType.CONSUMPTION, LeaveTransactionType.CONSUMPTION, key,
                policyVersion == null ? null : policyVersion.getId(), null, null, null,
                BigDecimal.ZERO.setScale(2), days.negate(), days.negate(), requestId, actorId, reason,
                clock.instant()).orElseThrow(() -> conflict("A leave consumption operation already exists"));
        allocateDebit(companyId, employeeId, leaveType, entry, "CONSUMPTION", clock.instant());
        return entry;
    }

    @Transactional
    public LeaveBalanceEntry postRestoration(UUID companyId, UUID employeeId, LeaveType leaveType,
                                             BigDecimal days, UUID requestId, UUID actorId, String reason,
                                             LeavePolicyVersion policyVersion) {
        Employee employee = lockEmployee(companyId, employeeId);
        expireDueCarryForwardBeforeMutation(companyId, employeeId, leaveType,
                LocalDate.now(clock.withZone(timeZones.zoneFor(companyId))), actorId);
        LeaveBalanceEntry consumption = entries.findByCompanyIdAndEmployeeIdAndLeaveRequestIdAndTransactionType(
                companyId, employeeId, requestId, LeaveTransactionType.CONSUMPTION)
                .orElseThrow(() -> conflict("The original leave consumption could not be found"));
        String key = "leave-request:" + requestId + ":RESTORATION";
        LeaveBalanceEntry restoration = record(companyId, employee.getId(), leaveType,
                LeaveBalanceOperationType.RESTORATION, LeaveTransactionType.RESTORATION, key,
                policyVersion == null ? null : policyVersion.getId(), null, null, null,
                BigDecimal.ZERO.setScale(2), days, days, requestId, actorId, reason,
                clock.instant(), null, consumption.getId()).orElseThrow(
                () -> conflict("A leave restoration operation already exists"));
        if (!entries.hasUntrackedEntries(companyId, employeeId, leaveType.name())) {
            Instant restoredAt = clock.instant();
            List<RestoredSource> restoredSources = jdbc.query("""
                    select source_entry_id, sum(amount_days) as amount_days
                    from leave_balance_entry_allocations
                    where company_id = ? and application_entry_id = ?
                      and application_type in ('CONSUMPTION', 'DEBT_OFFSET')
                    group by source_entry_id
                    """, (rs, row) -> new RestoredSource(
                    rs.getObject("source_entry_id", UUID.class), rs.getBigDecimal("amount_days")),
                    companyId, consumption.getId());
            for (RestoredSource restoredSource : restoredSources) {
                int inserted = jdbc.update("""
                        insert into leave_balance_entry_allocations
                            (id, company_id, employee_id, leave_type, source_entry_id,
                             application_entry_id, application_type, amount_days, created_at, updated_at)
                        values (gen_random_uuid(), ?, ?, ?, ?, ?, 'RESTORATION', ?, ?, ?)
                        on conflict (source_entry_id, application_entry_id, application_type) do nothing
                        """, companyId, employeeId, leaveType.name(), restoredSource.sourceEntryId(),
                        restoration.getId(), restoredSource.amountDays(), Timestamp.from(restoredAt),
                        Timestamp.from(restoredAt));
                if (inserted == 0) {
                    continue;
                }
                expireRestoredSource(companyId, employeeId, leaveType, actorId, restoration.getId(),
                        restoredSource.sourceEntryId(), restoredSource.amountDays(), restoredAt,
                        "restoration-expiry", "Restored leave was already expired from its source lot");
            }
        }
        return restoration;
    }

    @Transactional
    public LeaveBalanceEntry postAuthorizedAdjustment(UUID companyId, UUID employeeId, LeaveType leaveType,
                                                       LeaveBalanceOperationType operationType,
                                                       BigDecimal deltaDays, UUID actorId, String reason,
                                                       String idempotencyKey, UUID policyVersionId,
                                                       LocalDate policyYearStart, LocalDate accrualPeriodStart,
                                                       LocalDate accrualPeriodEnd) {
        return postAuthorizedAdjustment(companyId, employeeId, leaveType, operationType, deltaDays, actorId,
                reason, idempotencyKey, policyVersionId, policyYearStart, accrualPeriodStart,
                accrualPeriodEnd, null, null);
    }

    public LeaveBalanceEntry postDeferredEntitlementRelease(UUID companyId, UUID employeeId, LeaveType leaveType,
                                                             BigDecimal deltaDays, UUID actorId, String reason,
                                                             String idempotencyKey, UUID policyVersionId,
                                                             LocalDate policyYearStart, LocalDate accrualPeriodStart,
                                                             LocalDate accrualPeriodEnd, Instant expiresAt,
                                                             UUID deferredEntitlementId) {
        return postAuthorizedAdjustment(companyId, employeeId, leaveType,
                LeaveBalanceOperationType.POLICY_ADJUSTMENT, deltaDays, actorId, reason, idempotencyKey,
                policyVersionId, policyYearStart, accrualPeriodStart, accrualPeriodEnd,
                expiresAt, deferredEntitlementId);
    }

    private LeaveBalanceEntry postAuthorizedAdjustment(UUID companyId, UUID employeeId, LeaveType leaveType,
                                                        LeaveBalanceOperationType operationType,
                                                        BigDecimal deltaDays, UUID actorId, String reason,
                                                        String idempotencyKey, UUID policyVersionId,
                                                        LocalDate policyYearStart, LocalDate accrualPeriodStart,
                                                        LocalDate accrualPeriodEnd, Instant expiresAt,
                                                        UUID deferredEntitlementId) {
        if (operationType != LeaveBalanceOperationType.POLICY_ADJUSTMENT
                && operationType != LeaveBalanceOperationType.ELIGIBILITY_ADJUSTMENT) {
            throw new IllegalArgumentException("Only policy or eligibility adjustments are supported here");
        }
        if (actorId == null || reason == null || reason.isBlank() || idempotencyKey == null
                || idempotencyKey.isBlank() || deltaDays == null || deltaDays.signum() == 0) {
            throw new IllegalArgumentException("Authorized adjustment requires an actor, reason, key and non-zero delta");
        }
        if (leaveType == LeaveType.UNPAID) {
            throw conflict("Unpaid leave does not use a paid balance ledger");
        }
        Employee employee = lockEmployee(companyId, employeeId);
        LeavePolicyVersion policy = policyVersionId == null ? null
                : policies.findById(policyVersionId).filter(value -> value.getCompanyId().equals(companyId)
                        && value.getLeaveType() == leaveType)
                        .orElseThrow(() -> conflict("Leave policy version does not belong to this employee tenant"));
        Optional<LeaveBalanceOperation> existing = operations
                .findByCompanyIdAndEmployeeIdAndLeaveTypeAndIdempotencyKey(
                        companyId, employeeId, leaveType, idempotencyKey);
        if (existing.isPresent()) {
            LeaveBalanceOperation operation = existing.get();
            if (!operationMatches(operation, operationType, policyVersionId, policyYearStart,
                    accrualPeriodStart, accrualPeriodEnd, BigDecimal.ZERO.setScale(2), deltaDays, null)) {
                throw conflict("The idempotency key was already used for a different leave operation");
            }
            LeaveBalanceEntry prior = entries.findByOperationId(operation.getId()).orElse(null);
            if (prior != null && (!java.util.Objects.equals(prior.getExpiresAt(), expiresAt)
                    || !java.util.Objects.equals(prior.getDeferredEntitlementId(), deferredEntitlementId))) {
                throw conflict("The idempotency key was already used for different deferred entitlement");
            }
            return prior;
        }
        BigDecimal current = balance(companyId, employeeId, leaveType, clock.instant());
        validateNegativeBalance(companyId, leaveType, policy, current.add(deltaDays));
        BigDecimal posted = deltaDays.signum() > 0 && policy != null
                ? capCredit(companyId, employeeId, policy, deltaDays, clock.instant()) : deltaDays;
        LeaveTransactionType transactionType = operationType == LeaveBalanceOperationType.POLICY_ADJUSTMENT
                ? LeaveTransactionType.POLICY_ADJUSTMENT : LeaveTransactionType.ELIGIBILITY_ADJUSTMENT;
        LeaveBalanceEntry entry = record(companyId, employee.getId(), leaveType, operationType,
                transactionType, idempotencyKey, policyVersionId, policyYearStart, accrualPeriodStart,
                accrualPeriodEnd, BigDecimal.ZERO.setScale(2), deltaDays, posted, null, actorId,
                reason.trim(), clock.instant(), expiresAt, null, deferredEntitlementId).orElse(null);
        if (entry != null && posted.signum() > 0) {
            applyDebtOffsets(companyId, employeeId, leaveType, entry, current, clock.instant());
        } else if (entry != null && posted.signum() < 0) {
            allocateDebit(companyId, employeeId, leaveType, entry, "DEBT_OFFSET", clock.instant());
        }
        return entry;
    }

    @Transactional
    public Optional<LeaveBalanceEntry> reverseOperation(UUID companyId, UUID operationId, UUID actorId,
                                                        String reason, String idempotencyKey) {
        if (actorId == null || reason == null || reason.isBlank()
                || idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("An authorized reversal requires an actor, reason and idempotency key");
        }
        LeaveBalanceOperation originalOperation = operations.findById(operationId)
                .filter(operation -> operation.getCompanyId().equals(companyId))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Leave operation not found"));
        if (originalOperation.getOperationType() == LeaveBalanceOperationType.REVERSAL) {
            throw conflict("A reversal cannot reverse another reversal");
        }
        LeaveBalanceEntry original = entries.findByOperationId(originalOperation.getId())
                .orElseThrow(() -> conflict("The original operation has no ledger entry to reverse"));
        lockEmployee(companyId, original.getEmployeeId());
        requireTrackedHistory(companyId, original.getEmployeeId(), original.getLeaveType());
        Optional<LeaveBalanceOperation> sameKey = operations
                .findByCompanyIdAndEmployeeIdAndLeaveTypeAndIdempotencyKey(
                        companyId, original.getEmployeeId(), original.getLeaveType(), idempotencyKey);
        if (sameKey.isPresent()) {
            LeaveBalanceOperation existing = sameKey.get();
            if (existing.getOperationType() != LeaveBalanceOperationType.REVERSAL
                    || !original.getId().equals(existing.getRelatedEntryId())
                    || !actorId.equals(existing.getActorId())
                    || !reason.trim().equals(existing.getReason())) {
                throw conflict("The idempotency key was already used for a different leave operation");
            }
            return entries.findByOperationId(existing.getId());
        }
        if (operations.existsByCompanyIdAndEmployeeIdAndLeaveTypeAndOperationTypeAndRelatedEntryId(
                companyId, original.getEmployeeId(), original.getLeaveType(),
                LeaveBalanceOperationType.REVERSAL, original.getId())) {
            throw conflict("The original leave operation has already been reversed");
        }
        if (original.getDeltaDays().signum() > 0
                && original.getTransactionType() == LeaveTransactionType.RESTORATION) {
            throw conflict("A restoration credit cannot be reversed without source-lot provenance");
        }

        BigDecimal requested = original.getDeltaDays().negate();
        BigDecimal posted = requested;
        if (posted.signum() > 0) {
            LeavePolicyVersion policy = original.getPolicyVersionId() == null ? null
                    : policies.findById(original.getPolicyVersionId())
                            .filter(value -> value.getCompanyId().equals(companyId)
                                    && value.getLeaveType() == original.getLeaveType())
                            .orElseThrow(() -> conflict("The original policy version is outside this tenant"));
            if (policy != null && policy.getMaximumBalanceDays() != null
                    && capCredit(companyId, original.getEmployeeId(), policy, posted, clock.instant())
                            .compareTo(posted) < 0) {
                throw conflict("The reversal would exceed the configured maximum balance");
            }
        } else {
            BigDecimal available = remainingLot(companyId, original.getId()).max(ZERO);
            posted = posted.abs().min(available).negate();
            if (posted.signum() == 0) {
                throw conflict("The original credit has already been consumed or reversed");
            }
            LeavePolicyVersion policy = original.getPolicyVersionId() == null ? null
                    : policies.findById(original.getPolicyVersionId())
                            .filter(value -> value.getCompanyId().equals(companyId)
                                    && value.getLeaveType() == original.getLeaveType())
                            .orElseThrow(() -> conflict("The original policy version is outside this tenant"));
            validateNegativeBalance(companyId, original.getLeaveType(), policy,
                    balance(companyId, original.getEmployeeId(), original.getLeaveType(), clock.instant())
                            .add(posted));
        }
        LeaveBalanceEntry reversal = record(companyId, original.getEmployeeId(), original.getLeaveType(),
                LeaveBalanceOperationType.REVERSAL, LeaveTransactionType.REVERSAL, idempotencyKey,
                original.getPolicyVersionId(), original.getPolicyYearStart(), original.getAccrualPeriodStart(),
                original.getAccrualPeriodEnd(), BigDecimal.ZERO.setScale(2), requested, posted,
                null, actorId, reason.trim(), clock.instant(), null, original.getId()).orElse(null);
        if (reversal == null) {
            return Optional.empty();
        }
        if (posted.signum() < 0) {
            addAllocation(original, reversal, "REVERSAL", posted.abs());
        } else {
            jdbc.update("""
                    insert into leave_balance_entry_allocations
                        (id, company_id, employee_id, leave_type, source_entry_id,
                         application_entry_id, application_type, amount_days, created_at, updated_at)
                    select gen_random_uuid(), company_id, employee_id, leave_type, source_entry_id,
                           ?, 'RESTORATION', amount_days, ?, ?
                    from leave_balance_entry_allocations
                    where company_id = ? and application_entry_id = ?
                      and application_type in ('CONSUMPTION', 'EXPIRY', 'DEBT_OFFSET', 'REVERSAL')
                    on conflict (source_entry_id, application_entry_id, application_type) do nothing
                    """, reversal.getId(), Timestamp.from(clock.instant()), Timestamp.from(clock.instant()),
                    companyId, original.getId());
            if (original.getTransactionType() != LeaveTransactionType.EXPIRY) {
                Instant restoredAt = clock.instant();
                List<RestoredSource> restoredSources = jdbc.query("""
                        select source_entry_id, sum(amount_days) as amount_days
                        from leave_balance_entry_allocations
                        where company_id = ? and application_entry_id = ?
                          and application_type = 'RESTORATION'
                        group by source_entry_id
                        """, (rs, row) -> new RestoredSource(
                        rs.getObject("source_entry_id", UUID.class), rs.getBigDecimal("amount_days")),
                        companyId, reversal.getId());
                for (RestoredSource restoredSource : restoredSources) {
                    expireRestoredSource(companyId, original.getEmployeeId(), original.getLeaveType(), actorId,
                            reversal.getId(), restoredSource.sourceEntryId(), restoredSource.amountDays(),
                            restoredAt, "reversal-expiry", "Reversed leave was already expired from its source lot");
                }
            }
        }
        return Optional.of(reversal);
    }

    @Transactional
    public List<LeaveBalanceEntry> carryForward(UUID companyId, UUID employeeId, LeaveType leaveType,
                                                PolicyYear previousYear, UUID actorId, String reason) {
        return carryForward(companyId, employeeId, leaveType, previousYear, actorId, reason, null);
    }

    @Transactional
    public List<LeaveBalanceEntry> carryForward(UUID companyId, UUID employeeId, LeaveType leaveType,
                                                PolicyYear previousYear, UUID actorId, String reason,
                                                UUID schedulerRunId) {
        if (leaveType == LeaveType.UNPAID) {
            return List.of();
        }
        if (actorId == null || reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Carry-forward requires an authorized actor and reason");
        }
        if (schedulerRunId != null) {
            requireSchedulerLease(companyId, schedulerRunId);
        }
        lockEmployee(companyId, employeeId);
        if (schedulerRunId != null) {
            requireSchedulerLease(companyId, schedulerRunId);
        }
        requireTrackedHistory(companyId, employeeId, leaveType);
        LeavePolicyVersion policy = policies.findEffective(companyId, leaveType, previousYear.end()).stream()
                .filter(LeavePolicyVersion::isActive)
                .filter(LeavePolicyVersion::isEligibilityFinalized)
                .findFirst().orElseThrow(() -> conflict("No active policy applies at the end of the leave year"));
        BigDecimal remainingLimit = policy.getCarryForwardLimitDays().setScale(2, RoundingMode.UNNECESSARY)
                .subtract(sumCarryForward(companyId, employeeId, leaveType, previousYear.start()));
        Instant now = clock.instant();
        BigDecimal availableBalance = balance(companyId, employeeId, leaveType, now).max(ZERO);
        List<LeaveBalanceEntry> sourceLots = entries.findAccrualLotsForPolicyYear(
                companyId, employeeId, leaveType.name(), previousYear.start(), now);
        List<LeaveBalanceEntry> created = new ArrayList<>();
        for (LeaveBalanceEntry source : sourceLots) {
            recordSourceLotRetirement(companyId, employeeId, leaveType, source, effectiveAt(previousYear, companyId),
                    actorId, reason.trim());
            BigDecimal lotRemaining = remainingLot(companyId, source.getId()).max(ZERO);
            LocalDate carryOn = previousYear.end().plusDays(1);
            Instant effectiveAt = carryOn.atStartOfDay(timeZones.zoneFor(companyId)).toInstant();
            String key = "carry-forward:" + previousYear.start() + ":" + source.getId();
            BigDecimal carryAmount = BigDecimal.ZERO.setScale(2);
            Optional<LeaveBalanceOperation> priorCarry = operations
                    .findByCompanyIdAndEmployeeIdAndLeaveTypeAndIdempotencyKey(
                            companyId, employeeId, leaveType, key);
            if (priorCarry.isPresent()) {
                carryAmount = priorCarry.get().getPostedDeltaDays();
                entries.findByOperationId(priorCarry.get().getId()).ifPresent(created::add);
            } else if (lotRemaining.signum() > 0 && remainingLimit.signum() > 0
                    && availableBalance.signum() > 0) {
                carryAmount = lotRemaining.min(remainingLimit).min(availableBalance)
                        .setScale(2, RoundingMode.DOWN);
                if (carryAmount.signum() > 0) {
                    Instant expiresAt = policy.getCarryForwardExpiryMonths() == 0 ? null
                            : carryOn.plusMonths(policy.getCarryForwardExpiryMonths())
                                    .atStartOfDay(timeZones.zoneFor(companyId)).toInstant();
                    LeaveBalanceEntry carry = record(companyId, employeeId, leaveType,
                            LeaveBalanceOperationType.CARRY_FORWARD, LeaveTransactionType.CARRY_FORWARD, key,
                            policy.getId(), previousYear.start(), previousYear.start(), previousYear.end(),
                            BigDecimal.ZERO.setScale(2), carryAmount, carryAmount, null, actorId, reason.trim(),
                            effectiveAt, expiresAt, source.getId(), source.getDeferredEntitlementId()).orElse(null);
                    if (carry != null) {
                        created.add(carry);
                        remainingLimit = remainingLimit.subtract(carryAmount);
                        availableBalance = availableBalance.add(carryAmount);
                    }
                }
            }

            if (lotRemaining.signum() > 0
                    && !operations.existsByCompanyIdAndEmployeeIdAndLeaveTypeAndOperationTypeAndRelatedEntryId(
                            companyId, employeeId, leaveType, LeaveBalanceOperationType.EXPIRY, source.getId())) {
                String expiryKey = "year-end-expiry:" + previousYear.start() + ":" + source.getId();
                BigDecimal expiryDelta = lotRemaining.negate();
                LeaveBalanceEntry expiry = record(companyId, employeeId, leaveType,
                        LeaveBalanceOperationType.EXPIRY, LeaveTransactionType.EXPIRY, expiryKey,
                        source.getPolicyVersionId(), previousYear.start(), source.getAccrualPeriodStart(),
                        source.getAccrualPeriodEnd(), BigDecimal.ZERO.setScale(2), expiryDelta, expiryDelta,
                        null, actorId, "Unused policy-year entitlement expired at year end",
                        effectiveAt, null, source.getId(), source.getDeferredEntitlementId()).orElse(null);
                if (expiry != null) {
                    addAllocation(source, expiry, "EXPIRY", lotRemaining);
                    created.add(expiry);
                    availableBalance = availableBalance.subtract(lotRemaining);
                }
            }
        }
        return List.copyOf(created);
    }

    @Transactional(readOnly = true)
    public List<CarryForwardPreview> previewCarryForward(UUID companyId, UUID employeeId,
                                                         LeaveType leaveType, PolicyYear previousYear) {
        if (leaveType == LeaveType.UNPAID) {
            return List.of();
        }
        LeavePolicyVersion policy = policies.findEffective(companyId, leaveType, previousYear.end()).stream()
                .filter(LeavePolicyVersion::isActive)
                .filter(LeavePolicyVersion::isEligibilityFinalized)
                .findFirst().orElse(null);
        if (policy == null) {
            return List.of();
        }
        Instant now = clock.instant();
        BigDecimal remainingLimit = policy.getCarryForwardLimitDays().setScale(2, RoundingMode.UNNECESSARY)
                .subtract(sumCarryForward(companyId, employeeId, leaveType, previousYear.start()));
        BigDecimal availableBalance = balance(companyId, employeeId, leaveType, now).max(ZERO);
        List<LeaveBalanceEntry> sourceLots = entries.findAccrualLotsForPolicyYear(
                companyId, employeeId, leaveType.name(), previousYear.start(), now);
        List<CarryForwardPreview> proposals = new ArrayList<>();
        Instant effectiveAt = effectiveAt(previousYear, companyId);
        for (LeaveBalanceEntry source : sourceLots) {
            Boolean retired = jdbc.queryForObject("""
                    select exists (
                        select 1 from leave_balance_source_lot_retirements
                        where company_id = ? and source_entry_id = ?
                          and retirement_reason = 'POLICY_YEAR_END'
                    )
                    """, Boolean.class, companyId, source.getId());
            if (Boolean.TRUE.equals(retired)) {
                continue;
            }
            BigDecimal lotRemaining = remainingLot(companyId, source.getId()).max(ZERO);
            if (lotRemaining.signum() <= 0) {
                continue;
            }
            String carryKey = "carry-forward:" + previousYear.start() + ":" + source.getId();
            boolean carryExists = operations
                    .findByCompanyIdAndEmployeeIdAndLeaveTypeAndIdempotencyKey(
                            companyId, employeeId, leaveType, carryKey)
                    .isPresent();
            if (!carryExists && remainingLimit.signum() > 0 && availableBalance.signum() > 0) {
                BigDecimal carryAmount = lotRemaining.min(remainingLimit).min(availableBalance)
                        .setScale(2, RoundingMode.DOWN);
                if (carryAmount.signum() > 0) {
                    proposals.add(new CarryForwardPreview(false, source, carryAmount,
                            effectiveAt.atZone(timeZones.zoneFor(companyId)).toLocalDate()));
                    remainingLimit = remainingLimit.subtract(carryAmount);
                    availableBalance = availableBalance.add(carryAmount);
                }
            }
            boolean expiryExists = operations
                    .existsByCompanyIdAndEmployeeIdAndLeaveTypeAndOperationTypeAndRelatedEntryId(
                            companyId, employeeId, leaveType, LeaveBalanceOperationType.EXPIRY, source.getId());
            if (!expiryExists) {
                proposals.add(new CarryForwardPreview(true, source, lotRemaining,
                        effectiveAt.atZone(timeZones.zoneFor(companyId)).toLocalDate()));
                availableBalance = availableBalance.subtract(lotRemaining);
            }
        }
        return List.copyOf(proposals);
    }

    @Transactional
    public List<LeaveBalanceEntry> expireCarryForward(UUID companyId, UUID employeeId, LeaveType leaveType,
                                                      LocalDate asOfDate, UUID actorId, String reason) {
        return expireCarryForward(companyId, employeeId, leaveType, asOfDate, actorId, reason, null);
    }

    @Transactional
    public List<LeaveBalanceEntry> expireCarryForward(UUID companyId, UUID employeeId, LeaveType leaveType,
                                                      LocalDate asOfDate, UUID actorId, String reason,
                                                      UUID schedulerRunId) {
        if (leaveType == LeaveType.UNPAID) {
            return List.of();
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Expiry requires an audit reason");
        }
        if (schedulerRunId != null) {
            requireSchedulerLease(companyId, schedulerRunId);
        }
        lockEmployee(companyId, employeeId);
        if (schedulerRunId != null) {
            requireSchedulerLease(companyId, schedulerRunId);
        }
        requireTrackedHistory(companyId, employeeId, leaveType);
        ZoneId zone = timeZones.zoneFor(companyId);
        Instant asOf = asOfDate.atStartOfDay(zone).toInstant();
        List<LeaveBalanceEntry> dueLots = entries.findExpiredCarryForwardLots(
                companyId, employeeId, leaveType.name(), asOf);
        List<LeaveBalanceEntry> created = new ArrayList<>();
        for (LeaveBalanceEntry lot : dueLots) {
            if (operations.existsByCompanyIdAndEmployeeIdAndLeaveTypeAndOperationTypeAndRelatedEntryId(
                    companyId, employeeId, leaveType, LeaveBalanceOperationType.EXPIRY, lot.getId())) {
                continue;
            }
            BigDecimal remaining = remainingLot(companyId, lot.getId()).max(ZERO)
                    .setScale(2, RoundingMode.DOWN);
            if (remaining.signum() == 0) {
                continue;
            }
            LeavePolicyVersion policy = policies.findById(lot.getPolicyVersionId())
                    .orElseThrow(() -> conflict("Expired carry-forward is missing its policy version"));
            LocalDate expiryDate = lot.getExpiresAt().atZone(zone).toLocalDate();
            String key = "expiry:" + lot.getId();
            LeaveBalanceEntry entry = record(companyId, employeeId, leaveType,
                    LeaveBalanceOperationType.EXPIRY, LeaveTransactionType.EXPIRY, key,
                    policy.getId(), lot.getPolicyYearStart(), lot.getAccrualPeriodStart(),
                    lot.getAccrualPeriodEnd(), BigDecimal.ZERO.setScale(2), remaining.negate(),
                    remaining.negate(), null, actorId, reason.trim(),
                    expiryDate.atStartOfDay(zone).toInstant(), null, lot.getId(),
                    lot.getDeferredEntitlementId()).orElse(null);
            if (entry != null) {
                addAllocation(lot, entry, "EXPIRY", remaining);
                created.add(entry);
            }
        }
        return List.copyOf(created);
    }

    @Transactional(readOnly = true)
    public List<LeaveBalanceEntry> previewExpiredEntitlements(UUID companyId, UUID employeeId,
                                                              LeaveType leaveType, LocalDate asOfDate) {
        if (leaveType == LeaveType.UNPAID) {
            return List.of();
        }
        ZoneId zone = timeZones.zoneFor(companyId);
        Instant asOf = asOfDate.atStartOfDay(zone).toInstant();
        List<LeaveBalanceEntry> dueLots = entries.findExpiredCarryForwardLots(
                companyId, employeeId, leaveType.name(), asOf);
        return dueLots.stream()
                .filter(lot -> !operations.existsByCompanyIdAndEmployeeIdAndLeaveTypeAndOperationTypeAndRelatedEntryId(
                        companyId, employeeId, leaveType, LeaveBalanceOperationType.EXPIRY, lot.getId()))
                .filter(lot -> remainingLot(companyId, lot.getId()).signum() > 0)
                .toList();
    }

    @Transactional(readOnly = true)
    public BigDecimal remainingEntitlement(LeaveBalanceEntry source) {
        return remainingLot(source.getCompanyId(), source.getId()).max(ZERO)
                .setScale(2, RoundingMode.DOWN);
    }

    @Transactional
    public List<LeaveBalanceEntry> expireDueCarryForwardBeforeMutation(UUID companyId, UUID employeeId,
                                                                        LeaveType leaveType,
                                                                        LocalDate asOfDate,
                                                                        UUID actorId) {
        return expireDueCarryForwardBeforeMutation(companyId, employeeId, leaveType,
                asOfDate, actorId, null);
    }

    @Transactional
    public List<LeaveBalanceEntry> expireDueCarryForwardBeforeMutation(UUID companyId, UUID employeeId,
                                                                        LeaveType leaveType,
                                                                        LocalDate asOfDate,
                                                                        UUID actorId, UUID schedulerRunId) {
        if (leaveType == LeaveType.UNPAID) {
            return List.of();
        }
        if (schedulerRunId != null) {
            requireSchedulerLease(companyId, schedulerRunId);
        }
        if (entries.hasUntrackedEntries(companyId, employeeId, leaveType.name())) {
            return List.of();
        }
        if (!entries.hasUnexpiredDueCarryForward(companyId, employeeId, leaveType.name(),
                asOfDate.atStartOfDay(timeZones.zoneFor(companyId)).toInstant())) {
            return List.of();
        }
        lockEmployee(companyId, employeeId);
        if (schedulerRunId != null) {
            requireSchedulerLease(companyId, schedulerRunId);
        }
        return expireCarryForward(companyId, employeeId, leaveType, asOfDate, actorId,
                "Strict-boundary expiry reconciliation before an entitlement mutation", schedulerRunId);
    }

    private Optional<LeaveBalanceEntry> record(UUID companyId, UUID employeeId, LeaveType leaveType,
                                               LeaveBalanceOperationType operationType,
                                               LeaveTransactionType transactionType, String key,
                                               UUID policyVersionId, LocalDate policyYearStart,
                                               LocalDate periodStart, LocalDate periodEnd,
                                               BigDecimal entitlementDelta, BigDecimal requestedDelta,
                                               BigDecimal postedDelta, UUID leaveRequestId, UUID actorId,
                                               String reason, Instant effectiveAt) {
        return record(companyId, employeeId, leaveType, operationType, transactionType, key,
                policyVersionId, policyYearStart, periodStart, periodEnd, entitlementDelta,
                requestedDelta, postedDelta, leaveRequestId, actorId, reason, effectiveAt, null, null);
    }

    private Optional<LeaveBalanceEntry> record(UUID companyId, UUID employeeId, LeaveType leaveType,
                                               LeaveBalanceOperationType operationType,
                                               LeaveTransactionType transactionType, String key,
                                               UUID policyVersionId, LocalDate policyYearStart,
                                               LocalDate periodStart, LocalDate periodEnd,
                                               BigDecimal entitlementDelta, BigDecimal requestedDelta,
                                               BigDecimal postedDelta, UUID leaveRequestId, UUID actorId,
                                               String reason, Instant effectiveAt, Instant expiresAt) {
        return record(companyId, employeeId, leaveType, operationType, transactionType, key,
                policyVersionId, policyYearStart, periodStart, periodEnd, entitlementDelta,
                requestedDelta, postedDelta, leaveRequestId, actorId, reason, effectiveAt, expiresAt, null);
    }

    private Optional<LeaveBalanceEntry> record(UUID companyId, UUID employeeId, LeaveType leaveType,
                                               LeaveBalanceOperationType operationType,
                                               LeaveTransactionType transactionType, String key,
                                               UUID policyVersionId, LocalDate policyYearStart,
                                               LocalDate periodStart, LocalDate periodEnd,
                                               BigDecimal entitlementDelta, BigDecimal requestedDelta,
                                               BigDecimal postedDelta, UUID leaveRequestId, UUID actorId,
                                               String reason, Instant effectiveAt, Instant expiresAt,
                                               UUID relatedEntryId) {
        return record(companyId, employeeId, leaveType, operationType, transactionType, key,
                policyVersionId, policyYearStart, periodStart, periodEnd, entitlementDelta,
                requestedDelta, postedDelta, leaveRequestId, actorId, reason, effectiveAt,
                expiresAt, relatedEntryId, null);
    }

    private Optional<LeaveBalanceEntry> record(UUID companyId, UUID employeeId, LeaveType leaveType,
                                               LeaveBalanceOperationType operationType,
                                               LeaveTransactionType transactionType, String key,
                                               UUID policyVersionId, LocalDate policyYearStart,
                                               LocalDate periodStart, LocalDate periodEnd,
                                               BigDecimal entitlementDelta, BigDecimal requestedDelta,
                                               BigDecimal postedDelta, UUID leaveRequestId, UUID actorId,
                                               String reason, Instant effectiveAt, Instant expiresAt,
                                               UUID relatedEntryId, UUID deferredEntitlementId) {
        Optional<LeaveBalanceOperation> existing = operations
                .findByCompanyIdAndEmployeeIdAndLeaveTypeAndIdempotencyKey(
                        companyId, employeeId, leaveType, key);
        if (existing.isPresent()) {
            LeaveBalanceOperation operation = existing.get();
            if (!operationMatches(operation, operationType, policyVersionId, policyYearStart,
                    periodStart, periodEnd, entitlementDelta, requestedDelta, relatedEntryId)) {
                throw conflict("The idempotency key was already used for a different leave operation");
            }
            return entries.findByOperationId(operation.getId());
        }
        LeaveBalanceOperation operation = operations.saveAndFlush(new LeaveBalanceOperation(
                companyId, employeeId, leaveType, operationType, key, policyVersionId, policyYearStart,
                periodStart, periodEnd, entitlementDelta, requestedDelta, postedDelta, relatedEntryId,
                actorId, reason));
        if (postedDelta.signum() == 0) {
            return Optional.empty();
        }
        LeaveBalanceEntry entry = new LeaveBalanceEntry(companyId, employeeId, leaveType, transactionType,
                postedDelta, leaveRequestId, actorId, reason, effectiveAt, expiresAt, operation.getId(),
                policyVersionId, policyYearStart, periodStart, periodEnd, relatedEntryId, deferredEntitlementId);
        try {
            return Optional.of(entries.saveAndFlush(entry));
        } catch (DataIntegrityViolationException exception) {
            throw conflict("The leave operation conflicts with an existing ledger transaction");
        }
    }

    private boolean operationMatches(LeaveBalanceOperation operation, LeaveBalanceOperationType operationType,
                                     UUID policyVersionId, LocalDate policyYearStart, LocalDate periodStart,
                                     LocalDate periodEnd, BigDecimal entitlementDelta,
                                     BigDecimal requestedDelta, UUID relatedEntryId) {
        return operation.getOperationType() == operationType
                && java.util.Objects.equals(operation.getPolicyVersionId(), policyVersionId)
                && java.util.Objects.equals(operation.getPolicyYearStart(), policyYearStart)
                && java.util.Objects.equals(operation.getAccrualPeriodStart(), periodStart)
                && java.util.Objects.equals(operation.getAccrualPeriodEnd(), periodEnd)
                && operation.getEntitlementDeltaDays().compareTo(entitlementDelta) == 0
                && operation.getRequestedDeltaDays().compareTo(requestedDelta) == 0
                && java.util.Objects.equals(operation.getRelatedEntryId(), relatedEntryId);
    }

    private void validateNewEmployeeAutomaticEligibility(UUID companyId, Employee employee, LeaveType leaveType) {
        if (employee.getStatus() != EmployeeStatus.ACTIVE
                || !isAccrualEnrolled(companyId, employee.getId(), leaveType)
                || !employmentEvents.existsByCompanyIdAndEmployeeIdAndEventType(
                        companyId, employee.getId(), EmploymentEventType.HIRED)
                || employmentPeriods.findAllByCompanyIdAndEmployeeIdOrderByEffectiveFromAsc(
                        companyId, employee.getId()).isEmpty()
                || entries.hasUntrackedEntries(companyId, employee.getId(), leaveType.name())
                || operations.existsByCompanyIdAndEmployeeIdAndLeaveTypeAndOperationTypeIn(
                        companyId, employee.getId(), leaveType,
                        List.of(LeaveBalanceOperationType.MANUAL_ADJUSTMENT))) {
            throw conflict("Automatic credit is blocked until employment and historical balances are reconciled");
        }
    }

    private boolean isAccrualEnrolled(UUID companyId, UUID employeeId, LeaveType leaveType) {
        LeaveAccrualEligibilityStatus status = accrualEligibility.status(companyId, employeeId, leaveType);
        return status == LeaveAccrualEligibilityStatus.VERIFIED_NEW_HIRE
                || status == LeaveAccrualEligibilityStatus.RECONCILED;
    }

    private BigDecimal capCredit(UUID companyId, UUID employeeId, LeavePolicyVersion policy,
                                 BigDecimal requested, Instant at) {
        if (policy.getMaximumBalanceDays() == null) {
            return requested.setScale(2, RoundingMode.DOWN);
        }
        BigDecimal current = balance(companyId, employeeId, policy.getLeaveType(), at);
        return policy.getMaximumBalanceDays().subtract(current).max(BigDecimal.ZERO)
                .min(requested).setScale(2, RoundingMode.DOWN);
    }

    private void validateNegativeBalance(UUID companyId, LeaveType leaveType, LeavePolicyVersion policy,
                                         BigDecimal updatedBalance) {
        validateNegativeBalance(updatedBalance, policy != null && policy.isAllowNegativeBalance(),
                policy == null ? null : policy.getNegativeBalanceFloorDays());
    }

    private void validateNegativeBalance(BigDecimal updatedBalance, boolean allowNegativeBalance,
                                         BigDecimal negativeBalanceFloorDays) {
        BigDecimal floor = allowNegativeBalance ? negativeBalanceFloorDays : BigDecimal.ZERO;
        if (updatedBalance.signum() < 0
                && (floor == null || updatedBalance.compareTo(floor) < 0)) {
            throw conflict(updatedBalance.signum() < 0
                    ? "The transaction exceeds the configured negative leave balance floor"
                    : "The transaction would create an invalid leave balance");
        }
    }

    private BigDecimal allocateDebit(UUID companyId, UUID employeeId, LeaveType leaveType,
                                     LeaveBalanceEntry debit, String allocationType, Instant asOf) {
        if (entries.hasUntrackedEntries(companyId, employeeId, leaveType.name())) {
            return debit.getDeltaDays().abs();
        }
        BigDecimal remaining = debit.getDeltaDays().abs();
        for (LeaveBalanceEntry source : entries.findOpenCreditLots(
                companyId, employeeId, leaveType.name(), asOf)) {
            if (remaining.signum() <= 0) {
                break;
            }
            BigDecimal lotRemaining = remainingLot(companyId, source.getId()).max(BigDecimal.ZERO);
            BigDecimal applied = lotRemaining.min(remaining).setScale(2, RoundingMode.DOWN);
            if (applied.signum() > 0) {
                addAllocation(source, debit, allocationType, applied);
                remaining = remaining.subtract(applied);
            }
        }
        return remaining;
    }

    private void applyDebtOffsets(UUID companyId, UUID employeeId, LeaveType leaveType,
                                  LeaveBalanceEntry credit, BigDecimal balanceBefore, Instant asOf) {
        if (balanceBefore.signum() >= 0
                || entries.hasUntrackedEntries(companyId, employeeId, leaveType.name())) {
            return;
        }
        BigDecimal debt = balanceBefore.negate().min(credit.getDeltaDays());
        List<DebitEntry> debits = jdbc.query("""
                select debit.*
                from leave_balance_entries debit
                where debit.company_id = ? and debit.employee_id = ? and debit.leave_type = ?
                  and debit.delta_days < 0 and debit.effective_at <= ?
                  and debit.transaction_type in (
                      'CONSUMPTION', 'MANUAL_ADJUSTMENT', 'POLICY_ADJUSTMENT',
                      'ELIGIBILITY_ADJUSTMENT', 'REVERSAL'
                  )
                order by debit.effective_at, debit.id
                """, (rs, row) -> new DebitEntry(rs.getObject("id", UUID.class),
                        rs.getBigDecimal("delta_days")),
                companyId, employeeId, leaveType.name(), Timestamp.from(asOf));
        for (DebitEntry debit : debits) {
            if (debt.signum() <= 0) {
                break;
            }
            BigDecimal alreadyApplied = jdbc.queryForObject("""
                    select coalesce(sum(amount_days), 0.00)
                    from leave_balance_entry_allocations
                    where company_id = ? and application_entry_id = ?
                    """, BigDecimal.class, companyId, debit.id());
            BigDecimal unallocated = debit.deltaDays().abs().subtract(alreadyApplied).max(BigDecimal.ZERO);
            BigDecimal amount = unallocated.min(debt).setScale(2, RoundingMode.DOWN);
            if (amount.signum() > 0) {
                addAllocation(credit, debit.id(), "DEBT_OFFSET", amount);
                debt = debt.subtract(amount);
            }
        }
    }

    private void addAllocation(LeaveBalanceEntry source, LeaveBalanceEntry application,
                               String type, BigDecimal amount) {
        addAllocation(source, application.getId(), type, amount);
    }

    private void addAllocation(LeaveBalanceEntry source, UUID applicationEntryId,
                               String type, BigDecimal amount) {
        jdbc.update("""
                insert into leave_balance_entry_allocations
                    (id, company_id, employee_id, leave_type, source_entry_id,
                     application_entry_id, application_type, amount_days, created_at, updated_at)
                values (gen_random_uuid(), ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, source.getCompanyId(), source.getEmployeeId(), source.getLeaveType().name(),
                    source.getId(), applicationEntryId, type, amount,
                    Timestamp.from(clock.instant()), Timestamp.from(clock.instant()));
    }

    private BigDecimal remainingLot(UUID companyId, UUID sourceEntryId) {
        BigDecimal remaining = entries.remainingCreditLot(companyId, sourceEntryId);
        return remaining == null ? BigDecimal.ZERO : remaining;
    }

    private BigDecimal sumCarryForward(UUID companyId, UUID employeeId, LeaveType leaveType,
                                       LocalDate policyYearStart) {
        BigDecimal sum = jdbc.queryForObject("""
                select coalesce(sum(delta_days), 0.00)
                from leave_balance_entries
                where company_id = ? and employee_id = ? and leave_type = ?
                  and transaction_type = 'CARRY_FORWARD' and policy_year_start = ?
                """, BigDecimal.class, companyId, employeeId, leaveType.name(), policyYearStart);
        return sum == null ? BigDecimal.ZERO : sum;
    }

    private void requireTrackedHistory(UUID companyId, UUID employeeId, LeaveType leaveType) {
        if (entries.hasUntrackedEntries(companyId, employeeId, leaveType.name())) {
            throw conflict("Carry-forward and expiry are blocked by historical ledger rows without provenance");
        }
    }

    private BigDecimal balance(UUID companyId, UUID employeeId, LeaveType leaveType, Instant asOf) {
        BigDecimal current = entries.balance(companyId, employeeId, leaveType.name(), asOf);
        return current == null ? BigDecimal.ZERO : current;
    }

    private Employee lockEmployee(UUID companyId, UUID employeeId) {
        return employees.findForUpdateByIdAndCompanyId(employeeId, companyId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Employee not found"));
    }

    private LeavePolicyVersion requirePaidPolicy(UUID companyId, LeavePolicyVersion policy) {
        if (policy.getLeaveType() == LeaveType.UNPAID) {
            throw conflict("Unpaid leave does not receive paid leave credits");
        }
        return policies.findById(policy.getId())
                .filter(value -> value.getCompanyId().equals(companyId)
                        && value.getLeaveType() == policy.getLeaveType())
                .orElseThrow(() -> conflict("Leave policy version does not belong to this company"));
    }

    private BigDecimal outstandingExpiryAllocation(UUID companyId, UUID sourceEntryId, Instant asOf) {
        BigDecimal outstanding = jdbc.queryForObject("""
                select coalesce(sum(case
                    when allocation.application_type = 'EXPIRY' then allocation.amount_days
                    when allocation.application_type = 'RESTORATION'
                         and application.transaction_type = 'REVERSAL'
                         and original.transaction_type = 'EXPIRY' then -allocation.amount_days
                    else 0
                end), 0.00)
                from leave_balance_entry_allocations allocation
                join leave_balance_entries application
                  on application.company_id = allocation.company_id
                 and application.id = allocation.application_entry_id
                left join leave_balance_entries original
                  on original.company_id = application.company_id
                 and original.id = application.related_entry_id
                where allocation.company_id = ? and allocation.source_entry_id = ?
                  and application.effective_at <= ?
                  and (allocation.application_type = 'EXPIRY'
                       or (allocation.application_type = 'RESTORATION'
                           and application.transaction_type = 'REVERSAL'
                           and original.transaction_type = 'EXPIRY'))
                """, BigDecimal.class, companyId, sourceEntryId, Timestamp.from(asOf));
        return outstanding == null ? ZERO : outstanding.max(ZERO);
    }

    private void expireRestoredSource(UUID companyId, UUID employeeId, LeaveType leaveType, UUID actorId,
                                      UUID restorationEntryId, UUID sourceEntryId, BigDecimal amount,
                                      Instant restoredAt, String keyPrefix, String reason) {
        LeaveBalanceEntry source = entries.findById(sourceEntryId)
                .filter(entry -> entry.getCompanyId().equals(companyId))
                .orElseThrow(() -> conflict("Restored leave source lot is outside this company"));
        if (!isSourceLotRetired(companyId, source, restoredAt)) {
            return;
        }
        BigDecimal expiryAmount = amount.setScale(2, RoundingMode.DOWN);
        if (expiryAmount.signum() <= 0) {
            return;
        }
        LeaveBalanceEntry expiry = record(companyId, employeeId, leaveType,
                LeaveBalanceOperationType.EXPIRY, LeaveTransactionType.EXPIRY,
                keyPrefix + ":" + restorationEntryId + ":" + source.getId(),
                source.getPolicyVersionId(), source.getPolicyYearStart(), source.getAccrualPeriodStart(),
                source.getAccrualPeriodEnd(), BigDecimal.ZERO.setScale(2), expiryAmount.negate(),
                expiryAmount.negate(), null, actorId, reason, restoredAt, null, source.getId()).orElse(null);
        if (expiry != null) {
            addAllocation(source, expiry, "EXPIRY", expiryAmount);
        }
    }

    private boolean isSourceLotRetired(UUID companyId, LeaveBalanceEntry source, Instant asOf) {
        Boolean yearEndRetired = jdbc.queryForObject("""
                select exists (
                    select 1
                    from leave_balance_source_lot_retirements retirement
                    where retirement.company_id = ?
                      and retirement.source_entry_id = ?
                      and retirement.retired_at <= ?
                )
                """, Boolean.class, companyId, source.getId(), Timestamp.from(asOf));
        Boolean hasExpiryEntry = jdbc.queryForObject("""
                select exists (
                    select 1 from leave_balance_entries expiry
                    where expiry.company_id = ? and expiry.related_entry_id = ?
                      and expiry.transaction_type = 'EXPIRY'
                      and expiry.effective_at <= ?
                )
                """, Boolean.class, companyId, source.getId(), Timestamp.from(asOf));
        if (Boolean.TRUE.equals(hasExpiryEntry)) {
            return outstandingExpiryAllocation(companyId, source.getId(), asOf).signum() > 0;
        }
        return Boolean.TRUE.equals(yearEndRetired)
                || (source.getExpiresAt() != null && !source.getExpiresAt().isAfter(asOf));
    }

    private void recordSourceLotRetirement(UUID companyId, UUID employeeId, LeaveType leaveType,
                                           LeaveBalanceEntry source, Instant retiredAt,
                                           UUID actorId, String reason) {
        jdbc.update("""
                insert into leave_balance_source_lot_retirements
                    (id, company_id, employee_id, leave_type, source_entry_id, retired_at,
                     retirement_reason, actor_id, reason, created_at, updated_at)
                values (gen_random_uuid(), ?, ?, ?, ?, ?, 'POLICY_YEAR_END', ?, ?, ?, ?)
                on conflict (source_entry_id, retirement_reason) do nothing
                """, companyId, employeeId, leaveType.name(), source.getId(), Timestamp.from(retiredAt),
                actorId, reason, Timestamp.from(clock.instant()), Timestamp.from(clock.instant()));
    }

    private Instant effectiveAt(PolicyYear previousYear, UUID companyId) {
        return previousYear.end().plusDays(1).atStartOfDay(timeZones.zoneFor(companyId)).toInstant();
    }

    private Instant creditEffectiveAt(UUID companyId, Calculation calculation) {
        if (calculation.accrualPeriod().end().isAfter(LocalDate.now(clock.withZone(timeZones.zoneFor(companyId))))) {
            return clock.instant();
        }
        return calculation.accrualPeriod().end().atStartOfDay(timeZones.zoneFor(companyId)).toInstant();
    }

    private String accrualKey(LeaveBalanceOperationType type, UUID policyVersionId, Calculation calculation) {
        return accrualOperationKey(type, policyVersionId, calculation.policyYear(), calculation.accrualPeriod());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireSchedulerLease(UUID companyId, UUID runId) {
        Timestamp leaseExpiresAt = jdbc.query("""
                select lease_expires_at
                from leave_accrual_tenant_claims
                where company_id = ? and lease_run_id = ?
                for update
                """, rs -> rs.next() ? rs.getTimestamp("lease_expires_at") : null, companyId, runId);
        if (leaseExpiresAt == null || leaseExpiresAt.toInstant().isBefore(clock.instant())) {
            throw conflict("Stale scheduler lease cannot post automatic entitlement");
        }
    }

    private void createDeferredLot(UUID companyId, UUID employeeId, LeavePolicyVersion policy,
                                   Calculation calculation, BigDecimal amount, UUID ledgerOperationId) {
        if (policy.getExcessEntitlementTreatment()
                != com.workmark.leave.entity.LeaveExcessEntitlementTreatment.DEFERRED) {
            throw conflict("Deferred entitlement is not permitted by this policy");
        }
        String key = "deferred-create:" + employeeId + ":" + policy.getId() + ":" + calculation.policyYear().start()
                + ":" + calculation.accrualPeriod().start() + ":" + calculation.accrualPeriod().end();
        UUID operationId = UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Instant effectiveAt = creditEffectiveAt(companyId, calculation);
        Instant expiresAt = policy.getCarryForwardExpiryMonths() == 0 ? null
                : calculation.accrualPeriod().end().plusMonths(policy.getCarryForwardExpiryMonths())
                        .atStartOfDay(timeZones.zoneFor(companyId)).toInstant();
        boolean carryForwardPolicy = policy.getCarryForwardLimitDays() != null
                && policy.getCarryForwardLimitDays().signum() > 0;

        int inserted = jdbc.update("""
                insert into leave_deferred_entitlements
                    (id, company_id, employee_id, leave_type, policy_version_id, policy_year_start,
                     accrual_period_start, accrual_period_end, effective_at, expires_at,
                     earned_amount, remaining_amount, released_amount, expired_amount, state,
                     creation_operation_id, carry_forward_policy, carry_forward_remaining,
                     carry_forward_expires_at, row_version, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0.00, 0.00, 'AVAILABLE',
                        ?, ?, ?, ?, 0, ?, ?)
                on conflict (creation_operation_id) do nothing
                """, UUID.nameUUIDFromBytes(("lot:" + key).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                companyId, employeeId, policy.getLeaveType().name(), policy.getId(),
                calculation.policyYear().start(), calculation.accrualPeriod().start(),
                calculation.accrualPeriod().end(), Timestamp.from(effectiveAt),
                expiresAt == null ? null : Timestamp.from(expiresAt),
                amount, amount, operationId, carryForwardPolicy,
                carryForwardPolicy ? amount : BigDecimal.ZERO.setScale(2),
                expiresAt == null ? null : Timestamp.from(expiresAt),
                Timestamp.from(clock.instant()), Timestamp.from(clock.instant()));
        if (inserted > 0) {
            UUID lotId = UUID.nameUUIDFromBytes(("lot:" + key).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            jdbc.update("""
                    insert into leave_deferred_entitlement_operations
                        (id, company_id, employee_id, leave_type, deferred_entitlement_id, operation_type,
                         idempotency_key, ledger_operation_id, effective_at, created_at, updated_at)
                    values (?, ?, ?, ?, ?, 'CREATE', ?, ?, ?, ?, ?)
                    on conflict (company_id, employee_id, leave_type, idempotency_key) do nothing
                    """, UUID.randomUUID(), companyId, employeeId, policy.getLeaveType().name(),
                    lotId, key, ledgerOperationId, Timestamp.from(effectiveAt),
                    Timestamp.from(clock.instant()), Timestamp.from(clock.instant()));
            jdbc.update("""
                    insert into leave_deferred_entitlement_events
                        (id, company_id, employee_id, leave_type, deferred_entitlement_id, event_type,
                         amount, effective_at, posting_operation_id, policy_version_id,
                         policy_year_start, accrual_period_start, accrual_period_end, reason,
                         created_at, updated_at)
                    values (?, ?, ?, ?, ?, 'CREATED', ?, ?, NULL, ?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), companyId, employeeId, policy.getLeaveType().name(),
                    UUID.nameUUIDFromBytes(("lot:" + key).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                    amount, Timestamp.from(effectiveAt), policy.getId(), calculation.policyYear().start(),
                    calculation.accrualPeriod().start(), calculation.accrualPeriod().end(),
                    "Earned entitlement exceeded the configured maximum balance",
                    Timestamp.from(clock.instant()), Timestamp.from(clock.instant()));
        }
    }

    /** Stable business identity of an automatic accrual operation; shared with the Phase 3 scheduler. */
    public static String accrualOperationKey(LeaveBalanceOperationType type, UUID policyVersionId,
                                             PolicyYear policyYear,
                                             LeavePolicyCalendar.AccrualPeriod accrualPeriod) {
        return type.name().toLowerCase(java.util.Locale.ROOT) + ":" + policyVersionId + ":"
                + policyYear.start() + ":" + accrualPeriod.start() + ":" + accrualPeriod.end();
    }

    public static LeaveBalanceOperationType accrualOperationType(LeavePolicyVersion policy) {
        return policy.getCreditMethod() == com.workmark.leave.entity.LeaveCreditMethod.UPFRONT
                ? LeaveBalanceOperationType.INITIAL_ALLOCATION
                : LeaveBalanceOperationType.PERIODIC_ACCRUAL;
    }

    private ApiException conflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, message);
    }

    private record DebitEntry(UUID id, BigDecimal deltaDays) {}
    private record RestoredSource(UUID sourceEntryId, BigDecimal amountDays) {}

    public record CarryForwardPreview(boolean expiry, LeaveBalanceEntry source,
                                      BigDecimal amount, LocalDate effectiveDate) {}
}
