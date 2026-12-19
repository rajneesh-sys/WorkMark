package com.workmark.leave.service;

import com.workmark.auth.entity.UserRole;
import com.workmark.common.exception.ApiException;
import com.workmark.company.service.CompanyTimeZoneResolver;
import com.workmark.department.repository.DepartmentRepository;
import com.workmark.employee.service.EmployeeAccessPolicy;
import com.workmark.leave.dto.LeavePolicyVersionCreateRequest;
import com.workmark.leave.dto.LeavePolicyVersionView;
import com.workmark.leave.entity.LeaveEligibilityScope;
import com.workmark.leave.entity.LeaveExcessEntitlementTreatment;
import com.workmark.leave.entity.LeavePolicy;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeavePolicyRepository;
import com.workmark.leave.repository.LeavePolicyVersionDepartmentRepository;
import com.workmark.leave.repository.LeavePolicyVersionRepository;
import com.workmark.leave.entity.LeaveReconciliationCaseStatus;
import com.workmark.leave.repository.LeaveEntitlementReconciliationCaseRepository;
import com.workmark.security.CurrentUser;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class LeavePolicyVersionService {
    private static final int POLICY_LOCK_NAMESPACE = 0x4C50564C;
    private final LeavePolicyRepository legacyPolicies;
    private final LeavePolicyVersionRepository policies;
    private final LeavePolicyVersionDepartmentRepository departmentsForPolicy;
    private final DepartmentRepository departments;
    private final EmployeeAccessPolicy accessPolicy;
    private final CompanyTimeZoneResolver timeZones;
    private final Clock clock;
    private final JdbcTemplate jdbc;
    private final LeaveAccrualEligibilityService accrualEligibility;
    private final LeaveEntitlementReconciliationCaseRepository reconciliationCases;

    public LeavePolicyVersionService(LeavePolicyRepository legacyPolicies,
                                     LeavePolicyVersionRepository policies,
                                     LeavePolicyVersionDepartmentRepository departmentsForPolicy,
                                     DepartmentRepository departments,
                                     EmployeeAccessPolicy accessPolicy,
                                     CompanyTimeZoneResolver timeZones,
                                     Clock clock,
                                     JdbcTemplate jdbc,
                                     LeaveAccrualEligibilityService accrualEligibility,
                                     LeaveEntitlementReconciliationCaseRepository reconciliationCases) {
        this.legacyPolicies = legacyPolicies;
        this.policies = policies;
        this.departmentsForPolicy = departmentsForPolicy;
        this.departments = departments;
        this.accessPolicy = accessPolicy;
        this.timeZones = timeZones;
        this.clock = clock;
        this.jdbc = jdbc;
        this.accrualEligibility = accrualEligibility;
        this.reconciliationCases = reconciliationCases;
    }

    @Transactional(readOnly = true)
    public List<LeavePolicyVersionView> list(UUID companyId, CurrentUser actor, LeaveType leaveType) {
        requireCompanyStaff(companyId, actor);
        return policies.findAllByCompanyIdAndLeaveTypeOrderByVersionDesc(companyId, leaveType).stream()
                .map(this::view).toList();
    }

    @Transactional
    public LeavePolicyVersionView createDraft(UUID companyId, CurrentUser actor,
                                               LeavePolicyVersionCreateRequest request) {
        requireCompanyStaff(companyId, actor);
        lockPolicySequence(companyId, request.leaveType());
        validateRequest(companyId, request);
        LeavePolicy legacyPolicy = legacyPolicies.findByCompanyIdAndLeaveType(companyId, request.leaveType())
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,
                        "Configure the existing leave type before creating a policy version"));
        int nextVersion = policies.findMaximumVersion(companyId, request.leaveType()) + 1;
        LeavePolicyVersion version = new LeavePolicyVersion(
                legacyPolicy.getId(), companyId, request.leaveType(), nextVersion,
                request.annualEntitlementDays(), request.accrualFrequency(), request.creditMethod(),
                request.prorateOnJoining(), request.policyYearType(), request.policyYearStartMonth(),
                request.policyYearStartDay(), request.effectiveFrom(), request.effectiveTo(),
                request.joiningDateRule(), request.probationPeriodDays(), request.waitingPeriodDays(),
                request.roundingMode(), request.roundingScale(), request.maximumBalanceDays(),
                request.carryForwardLimitDays(), request.carryForwardExpiryMonths(),
                request.allowNegativeBalance(), request.accrueDuringPaidLeave(),
                request.accrueDuringUnpaidLeave(), request.eligibilityScope(),
                request.excessEntitlementTreatment(), request.forfeitureApprovalReference(),
                request.negativeBalanceFloorDays(), request.negativeBalanceRecoveryTerms(),
                false, false, actor.getId());
        try {
            policies.saveAndFlush(version);
            if (request.eligibilityScope() == LeaveEligibilityScope.DEPARTMENTS) {
                departmentsForPolicy.saveAll(request.departmentIds().stream()
                        .sorted(Comparator.comparing(UUID::toString))
                        .map(departmentId -> new com.workmark.leave.entity.LeavePolicyVersionDepartment(
                                version.getId(), companyId, departmentId))
                        .toList());
            }
            return view(version);
        } catch (DataIntegrityViolationException exception) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "The policy version conflicts with an existing version or tenant record");
        }
    }

    @Transactional
    public LeavePolicyVersionView finalizeEligibility(UUID companyId, CurrentUser actor, UUID policyVersionId) {
        requireCompanyStaff(companyId, actor);
        lockPolicySequence(companyId, null);
        LeavePolicyVersion version = requireVersion(companyId, policyVersionId);
        if (version.isEligibilityFinalized()) {
            return view(version);
        }
        try {
            version.finalizeEligibility();
            policies.saveAndFlush(version);
            return view(version);
        } catch (DataIntegrityViolationException | IllegalStateException exception) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Policy eligibility cannot be finalized in its current state");
        }
    }

    @Transactional
    public LeavePolicyVersionView activate(UUID companyId, CurrentUser actor, UUID policyVersionId) {
        requireCompanyStaff(companyId, actor);
        LeavePolicyVersion version = requireVersion(companyId, policyVersionId);
        lockPolicySequence(companyId, version.getLeaveType());
        version = requireVersion(companyId, policyVersionId);
        if (!version.isEligibilityFinalized()) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Finalize policy eligibility before activating the version");
        }
        if (version.getEffectiveFrom().isBefore(LocalDate.now(clock.withZone(timeZones.zoneFor(companyId))))) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "A policy version cannot be activated retroactively");
        }
        ensureNoOverlappingActiveVersion(version);
        LeavePolicyVersion activated;
        try {
            version.activate();
            activated = policies.saveAndFlush(version);
        } catch (DataIntegrityViolationException | IllegalStateException exception) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Policy version cannot be activated because its dates or controls conflict");
        }
        invalidateReconciliationApprovals(companyId, version.getLeaveType(), actor,
                "Policy version changed; previous reconciliation review is stale");
        return view(activated);
    }

    @Transactional
    public LeavePolicyVersionView close(UUID companyId, CurrentUser actor,
                                        UUID policyVersionId, LocalDate lastEffectiveDate) {
        requireCompanyStaff(companyId, actor);
        LeavePolicyVersion version = requireVersion(companyId, policyVersionId);
        lockPolicySequence(companyId, version.getLeaveType());
        version = requireVersion(companyId, policyVersionId);
        LocalDate today = LocalDate.now(clock.withZone(timeZones.zoneFor(companyId)));
        if (lastEffectiveDate == null || lastEffectiveDate.isBefore(today.minusDays(1))) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Policy versions may only be closed prospectively or at the immediately preceding boundary");
        }
        if (lastEffectiveDate.isBefore(version.getEffectiveFrom())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The end date precedes the policy start date");
        }
        LeavePolicyVersion closed;
        try {
            version.closeOn(lastEffectiveDate);
            closed = policies.saveAndFlush(version);
        } catch (DataIntegrityViolationException | IllegalStateException exception) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Policy version cannot be closed in its current state");
        }
        invalidateReconciliationApprovals(companyId, version.getLeaveType(), actor,
                "Policy version effective period changed; previous reconciliation review is stale");
        return view(closed);
    }

    @Transactional
    public LeavePolicyVersionView enableAutomaticAllocation(UUID companyId, CurrentUser actor,
                                                             UUID policyVersionId) {
        requireCompanyStaff(companyId, actor);
        LeavePolicyVersion version = requireVersion(companyId, policyVersionId);
        boolean globallyEnabled = Boolean.TRUE.equals(jdbc.queryForObject(
                "select automatic_allocation_enabled from leave_accrual_rollout_configuration where id = 1",
                Boolean.class));
        if (!globallyEnabled) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Automatic allocation remains disabled pending Phase 3 and explicit rollout approval");
        }
        if (version.getLeaveType() == LeaveType.UNPAID) {
            throw new ApiException(HttpStatus.CONFLICT, "UNPAID leave cannot receive paid leave credits");
        }
        try {
            version.enableAutomaticAllocation();
            return view(policies.saveAndFlush(version));
        } catch (DataIntegrityViolationException | IllegalStateException exception) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Automatic allocation cannot be enabled for this policy version");
        }
    }

    private void validateRequest(UUID companyId, LeavePolicyVersionCreateRequest request) {
        LocalDate today = LocalDate.now(clock.withZone(timeZones.zoneFor(companyId)));
        if (request.effectiveFrom().isBefore(today)) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "New policy versions must be effective today or in the future");
        }
        if (request.effectiveTo() != null && request.effectiveTo().isBefore(request.effectiveFrom())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The policy end date precedes its start date");
        }
        if (request.policyYearType() == com.workmark.leave.entity.LeavePolicyYearType.CALENDAR
                && (request.policyYearStartMonth() != 1 || request.policyYearStartDay() != 1)) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Calendar-year policies must start on January 1");
        }
        if (request.leaveType() == LeaveType.UNPAID
                && request.annualEntitlementDays().signum() != 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "UNPAID leave cannot receive paid leave entitlement");
        }
        Set<UUID> departmentIds = request.departmentIds() == null ? Set.of() : request.departmentIds();
        if (request.eligibilityScope() == LeaveEligibilityScope.ALL_EMPLOYEES && !departmentIds.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "All-employee policies cannot include department restrictions");
        }
        if (request.eligibilityScope() == LeaveEligibilityScope.DEPARTMENTS && departmentIds.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Department-scoped policies require at least one department");
        }
        if (new HashSet<>(departmentIds).size() != departmentIds.size()
                || departmentIds.stream().anyMatch(id -> !departments.existsByIdAndCompanyId(id, companyId))) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Every selected department must be unique and belong to this company");
        }
        if (request.maximumBalanceDays() != null
                && request.excessEntitlementTreatment() == LeaveExcessEntitlementTreatment.UNSPECIFIED) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "A maximum balance requires an explicit excess-entitlement rule");
        }
        if (request.excessEntitlementTreatment() == LeaveExcessEntitlementTreatment.FORFEIT
                && (request.maximumBalanceDays() == null
                    || request.forfeitureApprovalReference() == null
                    || request.forfeitureApprovalReference().isBlank())) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Forfeiture requires a maximum balance and an approved policy reference");
        }
        if (request.excessEntitlementTreatment() == LeaveExcessEntitlementTreatment.DEFERRED
                && request.maximumBalanceDays() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Deferred entitlement requires a maximum balance");
        }
        if (request.allowNegativeBalance()
                && (request.negativeBalanceFloorDays() == null
                    || request.negativeBalanceFloorDays().signum() >= 0
                    || request.negativeBalanceRecoveryTerms() == null
                    || request.negativeBalanceRecoveryTerms().isBlank())) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Negative balances require a numeric floor and employee-visible recovery terms");
        }
        if (!request.allowNegativeBalance()
                && (request.negativeBalanceFloorDays() != null
                    || request.negativeBalanceRecoveryTerms() != null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Negative-balance controls must be omitted when negative balances are disabled");
        }
    }

    private void ensureNoOverlappingActiveVersion(LeavePolicyVersion candidate) {
        boolean overlap = policies.findAllByCompanyIdAndLeaveTypeOrderByVersionDesc(
                        candidate.getCompanyId(), candidate.getLeaveType()).stream()
                .filter(existing -> !existing.getId().equals(candidate.getId()))
                .filter(LeavePolicyVersion::isActive)
                .anyMatch(existing -> overlaps(existing, candidate));
        if (overlap) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Another active policy version overlaps the requested effective period");
        }
    }

    private boolean overlaps(LeavePolicyVersion first, LeavePolicyVersion second) {
        LocalDate firstEnd = first.getEffectiveTo() == null ? LocalDate.MAX : first.getEffectiveTo();
        LocalDate secondEnd = second.getEffectiveTo() == null ? LocalDate.MAX : second.getEffectiveTo();
        return !first.getEffectiveFrom().isAfter(secondEnd)
                && !second.getEffectiveFrom().isAfter(firstEnd);
    }

    private void invalidateReconciliationApprovals(UUID companyId, LeaveType leaveType,
                                                    CurrentUser actor, String reason) {
        accrualEligibility.invalidateForPolicyChange(companyId, leaveType, actor.getId(), reason);
        reconciliationCases.findAllByCompanyIdAndLeaveTypeAndStatus(
                companyId, leaveType, LeaveReconciliationCaseStatus.PENDING_REVIEW)
                .forEach(value -> value.markStale(actor.getId(), clock.instant()));
    }

    private LeavePolicyVersion requireVersion(UUID companyId, UUID id) {
        return policies.findByIdAndCompanyId(id, companyId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Leave policy version not found"));
    }

    private void lockPolicySequence(UUID companyId, LeaveType leaveType) {
        int lockKey = (companyId.toString() + (leaveType == null ? "" : leaveType.name())).hashCode();
        jdbc.queryForList("select pg_advisory_xact_lock(?, ?)", POLICY_LOCK_NAMESPACE, lockKey);
    }

    private void requireCompanyStaff(UUID companyId, CurrentUser actor) {
        accessPolicy.requireCompanyStaff(actor, companyId);
        if (actor.getRole() != UserRole.COMPANY_ADMIN && actor.getRole() != UserRole.HR) {
            throw new ApiException(HttpStatus.FORBIDDEN,
                    "Only company administrators or HR can manage leave policy versions");
        }
    }

    private LeavePolicyVersionView view(LeavePolicyVersion policy) {
        Set<UUID> departmentIds = departmentsForPolicy.findAllByCompanyIdAndPolicyVersionId(
                        policy.getCompanyId(), policy.getId()).stream()
                .map(com.workmark.leave.entity.LeavePolicyVersionDepartment::getDepartmentId)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new LeavePolicyVersionView(policy.getId(), policy.getLeavePolicyId(), policy.getCompanyId(),
                policy.getLeaveType(), policy.getVersion(), policy.getAnnualEntitlementDays(),
                policy.getAccrualFrequency(), policy.getCreditMethod(), policy.isProrateOnJoining(),
                policy.getPolicyYearType(), policy.getPolicyYearStartMonth(), policy.getPolicyYearStartDay(),
                policy.getEffectiveFrom(), policy.getEffectiveTo(), policy.getJoiningDateRule(),
                policy.getProbationPeriodDays(), policy.getWaitingPeriodDays(), policy.getRoundingMode(),
                policy.getRoundingScale(), policy.getMaximumBalanceDays(),
                policy.getExcessEntitlementTreatment(), policy.getForfeitureApprovalReference(),
                policy.getCarryForwardLimitDays(), policy.getCarryForwardExpiryMonths(),
                policy.isAllowNegativeBalance(), policy.getNegativeBalanceFloorDays(),
                policy.getNegativeBalanceRecoveryTerms(), policy.isAccrueDuringPaidLeave(),
                policy.isAccrueDuringUnpaidLeave(), policy.getEligibilityScope(), departmentIds,
                policy.isEligibilityFinalized(), policy.isAutomaticAllocationEnabled(), policy.isActive());
    }
}
