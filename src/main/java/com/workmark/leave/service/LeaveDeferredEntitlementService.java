package com.workmark.leave.service;

import com.workmark.company.entity.CompanyStatus;
import com.workmark.company.repository.CompanyRepository;
import com.workmark.company.service.CompanyTimeZoneResolver;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.entity.EmployeeStatus;
import com.workmark.employee.repository.EmployeeRepository;
import com.workmark.leave.entity.LeaveAccrualEligibilityStatus;
import com.workmark.leave.entity.LeaveDeferredEntitlement;
import com.workmark.leave.entity.LeaveExcessEntitlementTreatment;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeaveAccrualEligibilityRepository;
import com.workmark.leave.repository.LeaveBalanceEntryRepository;
import com.workmark.leave.repository.LeaveDeferredEntitlementRepository;
import com.workmark.leave.repository.LeavePolicyVersionRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/** Transactional deferred-entitlement state and ledger-credit release orchestration. */
@Service
public class LeaveDeferredEntitlementService {
    private static final int MAX_LOTS_PER_LIFECYCLE_CALL = 10_000;
    private final LeaveDeferredEntitlementRepository deferred;
    private final LeaveAccrualLedgerService ledger;
    private final LeaveBalanceEntryRepository entries;
    private final LeavePolicyVersionRepository policies;
    private final LeaveAccrualEligibilityRepository eligibility;
    private final EmployeeRepository employees;
    private final CompanyRepository companies;
    private final CompanyTimeZoneResolver timeZones;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public LeaveDeferredEntitlementService(LeaveDeferredEntitlementRepository deferred,
                                           LeaveAccrualLedgerService ledger,
                                           LeaveBalanceEntryRepository entries,
                                           LeavePolicyVersionRepository policies,
                                           LeaveAccrualEligibilityRepository eligibility,
                                           EmployeeRepository employees,
                                           CompanyRepository companies, CompanyTimeZoneResolver timeZones,
                                           JdbcTemplate jdbc, Clock clock) {
        this.deferred = deferred;
        this.ledger = ledger;
        this.entries = entries;
        this.policies = policies;
        this.eligibility = eligibility;
        this.employees = employees;
        this.companies = companies;
        this.timeZones = timeZones;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public int releaseEligible(UUID companyId, UUID employeeId, LeaveType leaveType,
                               UUID runId, LocalDate asOfDate, UUID actorId) {
        return releaseEligible(companyId, employeeId, leaveType, runId, asOfDate, actorId,
                MAX_LOTS_PER_LIFECYCLE_CALL);
    }

    @Transactional
    public int releaseEligible(UUID companyId, UUID employeeId, LeaveType leaveType,
                               UUID runId, LocalDate asOfDate, UUID actorId, int limit) {
        if (leaveType == LeaveType.UNPAID) {
            return 0;
        }
        if (limit < 1) {
            return 0;
        }
        if (runId != null) {
            ledger.requireSchedulerLease(companyId, runId);
        }
        Employee employee = employees.findForUpdateByIdAndCompanyId(employeeId, companyId)
                .orElse(null);
        var company = companies.findById(companyId).orElse(null);
        if (employee == null || employee.getStatus() != EmployeeStatus.ACTIVE
                || company == null || company.getStatus() != CompanyStatus.ACTIVE) {
            return 0;
        }
        if (runId != null) {
            ledger.requireSchedulerLease(companyId, runId);
        }
        LeaveAccrualEligibilityStatus enrollment = eligibility
                .findByCompanyIdAndEmployeeIdAndLeaveType(companyId, employeeId, leaveType)
                .map(value -> value.getStatus())
                .orElse(LeaveAccrualEligibilityStatus.PENDING);
        if (enrollment != LeaveAccrualEligibilityStatus.RECONCILED
                && enrollment != LeaveAccrualEligibilityStatus.VERIFIED_NEW_HIRE) {
            return 0;
        }

        Instant now = clock.instant();
        List<LeaveDeferredEntitlement> lots = deferred.findReleaseOrderForUpdate(
                companyId, employeeId, leaveType, now, PageRequest.of(0,
                        Math.min(limit, MAX_LOTS_PER_LIFECYCLE_CALL)));
        if (runId != null) {
            ledger.requireSchedulerLease(companyId, runId);
        }
        int releasedLots = 0;
        for (LeaveDeferredEntitlement lot : lots) {
            if (runId != null) {
                ledger.requireSchedulerLease(companyId, runId);
            }
            LeavePolicyVersion policy = policies.findById(lot.getPolicyVersionId())
                    .filter(value -> value.getCompanyId().equals(companyId)
                            && value.isActive()
                            && value.isEligibilityFinalized()
                            && value.isAutomaticAllocationEnabled()
                            && value.getExcessEntitlementTreatment() == LeaveExcessEntitlementTreatment.DEFERRED)
                    .orElse(null);
            if (policy == null) {
                continue;
            }
            if (policy.getMaximumBalanceDays() == null) {
                continue;
            }
            BigDecimal balance = entries.balance(companyId, employeeId, leaveType.name(), now);
            BigDecimal available = balance == null ? BigDecimal.ZERO : balance;
            BigDecimal capacity = policy.getMaximumBalanceDays().subtract(available)
                    .max(BigDecimal.ZERO).setScale(2, RoundingMode.DOWN);
            if (capacity.signum() <= 0) {
                break;
            }
            BigDecimal applied = capacity.min(lot.getRemainingAmount())
                    .setScale(2, RoundingMode.DOWN);
            if (applied.signum() <= 0) {
                continue;
            }
            UUID creationId = lot.getCreationOperationId();
            String releasedBefore = lot.getReleasedAmount().setScale(2).toPlainString();
            String key = "deferred-release:" + creationId + ":" + releasedBefore;
            var entry = ledger.postDeferredEntitlementRelease(
                    companyId, employeeId, leaveType, applied, actorId,
                    "Release approved deferred entitlement lot " + lot.getId(),
                    key, lot.getPolicyVersionId(), lot.getPolicyYearStart(),
                    lot.getAccrualPeriodStart(), lot.getAccrualPeriodEnd(),
                    lot.getExpiresAt(), lot.getId());
            if (entry == null) {
                continue;
            }
            BigDecimal actual = lot.release(entry.getDeltaDays());
            if (actual.signum() <= 0) {
                continue;
            }
            deferred.saveAndFlush(lot);
            recordEvent(lot, "RELEASED", actual, now, entry.getOperationId(),
                    "Deferred entitlement released to available leave balance");
            recordOperation(lot, "RELEASE", key, entry.getOperationId(), now);
            releasedLots++;
        }
        return releasedLots;
    }

    @Transactional
    public int expireEligible(UUID companyId, UUID employeeId, LeaveType leaveType,
                              UUID runId, LocalDate asOfDate, UUID actorId) {
        return expireEligible(companyId, employeeId, leaveType, runId, asOfDate, actorId,
                MAX_LOTS_PER_LIFECYCLE_CALL);
    }

    @Transactional
    public int expireEligible(UUID companyId, UUID employeeId, LeaveType leaveType,
                              UUID runId, LocalDate asOfDate, UUID actorId, int limit) {
        if (leaveType == LeaveType.UNPAID || limit < 1) {
            return 0;
        }
        if (runId != null) {
            ledger.requireSchedulerLease(companyId, runId);
        }
        Employee employee = employees.findForUpdateByIdAndCompanyId(employeeId, companyId).orElse(null);
        if (employee == null) {
            return 0;
        }
        if (runId != null) {
            ledger.requireSchedulerLease(companyId, runId);
        }
        ZoneId zone = timeZones.zoneFor(companyId);
        Instant asOf = asOfDate.atStartOfDay(zone).toInstant();
        List<LeaveDeferredEntitlement> lots = deferred.findExpiredOrderForUpdate(
                companyId, employeeId, leaveType, asOf, PageRequest.of(0,
                        Math.min(limit, MAX_LOTS_PER_LIFECYCLE_CALL)));
        if (runId != null) {
            ledger.requireSchedulerLease(companyId, runId);
        }
        int expired = 0;
        for (LeaveDeferredEntitlement lot : lots) {
            if (runId != null) {
                ledger.requireSchedulerLease(companyId, runId);
            }
            if (lot.getExpiresAt() != null && !lot.getExpiresAt().isAfter(asOf)) {
                BigDecimal amount = lot.expire(asOf);
                if (amount.signum() > 0) {
                    deferred.saveAndFlush(lot);
                    recordEvent(lot, "EXPIRED", amount, asOf, null,
                            "Deferred entitlement expired at its strict company-local boundary");
                    recordOperation(lot, "EXPIRY",
                            "deferred-expiry:" + lot.getCreationOperationId(), null, asOf);
                    expired++;
                }
            }
        }
        return expired;
    }

    @Transactional(readOnly = true)
    public List<LifecyclePreview> previewLifecycle(UUID companyId, UUID employeeId, LeaveType leaveType,
                                                   LocalDate asOfDate, int limit) {
        if (leaveType == LeaveType.UNPAID || limit < 1) {
            return List.of();
        }
        Employee employee = employees.findByIdAndCompanyId(employeeId, companyId).orElse(null);
        var company = companies.findById(companyId).orElse(null);
        if (employee == null || employee.getStatus() != EmployeeStatus.ACTIVE
                || company == null || company.getStatus() != CompanyStatus.ACTIVE) {
            return List.of();
        }
        LeaveAccrualEligibilityStatus enrollment = eligibility
                .findByCompanyIdAndEmployeeIdAndLeaveType(companyId, employeeId, leaveType)
                .map(value -> value.getStatus())
                .orElse(LeaveAccrualEligibilityStatus.PENDING);
        if (enrollment != LeaveAccrualEligibilityStatus.RECONCILED
                && enrollment != LeaveAccrualEligibilityStatus.VERIFIED_NEW_HIRE) {
            return List.of();
        }

        Instant now = clock.instant();
        ZoneId zone = timeZones.zoneFor(companyId);
        Instant expiryBoundary = asOfDate.atStartOfDay(zone).toInstant();
        BigDecimal balance = entries.balance(companyId, employeeId, leaveType.name(), now);
        BigDecimal available = balance == null ? BigDecimal.ZERO : balance;
        List<LifecyclePreview> previews = new java.util.ArrayList<>();
        for (LeaveDeferredEntitlement lot : deferred.findLifecycleCandidates(
                companyId, employeeId, leaveType, now,
                PageRequest.of(0, Math.min(limit, MAX_LOTS_PER_LIFECYCLE_CALL)))) {
            if (previews.size() >= limit) {
                break;
            }
            if (lot.getExpiresAt() != null && !lot.getExpiresAt().isAfter(expiryBoundary)) {
                previews.add(new LifecyclePreview(lot, true, lot.getRemainingAmount(),
                        lot.getExpiresAt().atZone(zone).toLocalDate()));
                continue;
            }
            if (lot.getExpiresAt() != null && !lot.getExpiresAt().isAfter(now)) {
                continue;
            }
            LeavePolicyVersion policy = policies.findById(lot.getPolicyVersionId())
                    .filter(value -> value.getCompanyId().equals(companyId)
                            && value.isActive()
                            && value.isEligibilityFinalized()
                            && value.isAutomaticAllocationEnabled()
                            && value.getExcessEntitlementTreatment() == LeaveExcessEntitlementTreatment.DEFERRED
                            && value.getMaximumBalanceDays() != null)
                    .orElse(null);
            if (policy == null) {
                continue;
            }
            BigDecimal capacity = policy.getMaximumBalanceDays().subtract(available)
                    .max(BigDecimal.ZERO).setScale(2, RoundingMode.DOWN);
            BigDecimal amount = capacity.min(lot.getRemainingAmount())
                    .setScale(2, RoundingMode.DOWN);
            if (amount.signum() > 0) {
                previews.add(new LifecyclePreview(lot, false, amount, asOfDate));
                available = available.add(amount);
            }
        }
        return List.copyOf(previews);
    }

    private void recordEvent(LeaveDeferredEntitlement lot, String eventType, BigDecimal amount,
                             Instant effectiveAt, UUID ledgerOperationId, String reason) {
        jdbc.update("""
                insert into leave_deferred_entitlement_events
                    (id, company_id, employee_id, leave_type, deferred_entitlement_id, event_type,
                     amount, effective_at, posting_operation_id, policy_version_id,
                     policy_year_start, accrual_period_start, accrual_period_end, reason,
                     created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), lot.getCompanyId(), lot.getEmployeeId(), lot.getLeaveType().name(),
                lot.getId(), eventType, amount, Timestamp.from(effectiveAt),
                ledgerOperationId, lot.getPolicyVersionId(), lot.getPolicyYearStart(),
                lot.getAccrualPeriodStart(), lot.getAccrualPeriodEnd(), reason,
                Timestamp.from(clock.instant()), Timestamp.from(clock.instant()));
    }

    public record LifecyclePreview(LeaveDeferredEntitlement lot, boolean expiry,
                                   BigDecimal amount, LocalDate effectiveDate) {}

    private void recordOperation(LeaveDeferredEntitlement lot, String operationType,
                                 String idempotencyKey, UUID ledgerOperationId, Instant effectiveAt) {
        jdbc.update("""
                insert into leave_deferred_entitlement_operations
                    (id, company_id, employee_id, leave_type, deferred_entitlement_id, operation_type,
                     idempotency_key, ledger_operation_id, effective_at, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (company_id, employee_id, leave_type, idempotency_key) do nothing
                """, UUID.randomUUID(), lot.getCompanyId(), lot.getEmployeeId(), lot.getLeaveType().name(),
                lot.getId(), operationType, idempotencyKey, ledgerOperationId,
                Timestamp.from(effectiveAt), Timestamp.from(clock.instant()),
                Timestamp.from(clock.instant()));
    }
}
