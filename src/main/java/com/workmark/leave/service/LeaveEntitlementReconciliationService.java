package com.workmark.leave.service;

import com.workmark.common.exception.ApiException;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.repository.EmployeeRepository;
import com.workmark.employee.service.EmployeeAccessPolicy;
import com.workmark.leave.dto.LeaveReconciliationCaseView;
import com.workmark.leave.dto.LeaveReconciliationPreviewView;
import com.workmark.leave.entity.LeaveAccrualEligibility;
import com.workmark.leave.entity.LeaveAccrualEligibilityStatus;
import com.workmark.leave.entity.LeaveEntitlementReconciliationCase;
import com.workmark.leave.entity.LeaveReconciliationCaseStatus;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeaveAccrualEligibilityRepository;
import com.workmark.leave.repository.LeaveEntitlementReconciliationCaseRepository;
import com.workmark.leave.service.LeaveEntitlementCalculator.Calculation;
import com.workmark.leave.service.LeaveEntitlementPreviewService.ReconciliationAssessment;
import com.workmark.security.CurrentUser;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

@Service
public class LeaveEntitlementReconciliationService {
    private static final int POLICY_LOCK_NAMESPACE = 0x4C50564C;

    private final LeaveEntitlementPreviewService previews;
    private final LeaveEntitlementReconciliationCaseRepository cases;
    private final LeaveAccrualEligibilityRepository eligibility;
    private final LeaveAccrualEligibilityService eligibilityService;
    private final EmployeeRepository employees;
    private final EmployeeAccessPolicy accessPolicy;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public LeaveEntitlementReconciliationService(LeaveEntitlementPreviewService previews,
                                                  LeaveEntitlementReconciliationCaseRepository cases,
                                                  LeaveAccrualEligibilityRepository eligibility,
                                                  LeaveAccrualEligibilityService eligibilityService,
                                                  EmployeeRepository employees,
                                                  EmployeeAccessPolicy accessPolicy,
                                                  JdbcTemplate jdbc,
                                                  Clock clock) {
        this.previews = previews;
        this.cases = cases;
        this.eligibility = eligibility;
        this.eligibilityService = eligibilityService;
        this.employees = employees;
        this.accessPolicy = accessPolicy;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public LeaveReconciliationPreviewView preview(UUID companyId, CurrentUser actor,
                                                  UUID employeeId, LeaveType leaveType) {
        requireCompanyStaff(companyId, actor);
        requirePaidLeaveType(leaveType);
        ReconciliationAssessment assessment = previews.dryRunReconciliation(companyId, employeeId, leaveType);
        LeaveAccrualEligibilityStatus status = eligibility
                .findByCompanyIdAndEmployeeIdAndLeaveType(companyId, employeeId, leaveType)
                .map(LeaveAccrualEligibility::getStatus)
                .orElse(LeaveAccrualEligibilityStatus.PENDING);
        return new LeaveReconciliationPreviewView(fingerprint(companyId, employeeId, leaveType, assessment),
                status, adjustmentRequired(assessment), assessment);
    }

    @Transactional
    public LeaveReconciliationCaseView requestReview(UUID companyId, CurrentUser actor,
                                                       UUID employeeId, LeaveType leaveType,
                                                       String assessmentFingerprint,
                                                       String evidenceReference, String reason) {
        requireCompanyStaff(companyId, actor);
        requirePaidLeaveType(leaveType);
        lockPolicyType(companyId, leaveType);
        Employee employee = employees.findForUpdateByIdAndCompanyId(employeeId, companyId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Employee not found"));
        LeaveAccrualEligibility row = eligibility.findForUpdate(companyId, employee.getId(), leaveType)
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,
                        "Employee accrual eligibility has not been initialized"));
        if (row.getStatus() != LeaveAccrualEligibilityStatus.PENDING) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Only employees pending reconciliation can request a review");
        }

        ReconciliationAssessment assessment = previews.dryRunReconciliation(companyId, employeeId, leaveType);
        String currentFingerprint = fingerprint(companyId, employeeId, leaveType, assessment);
        if (!constantTimeEquals(currentFingerprint, assessmentFingerprint)) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "The entitlement assessment changed; request a fresh read-only preview");
        }
        if (adjustmentRequired(assessment)) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "This employee requires a ledger adjustment or historical review; the Phase 2.6 workflow cannot apply it");
        }
        if (evidenceReference == null || evidenceReference.isBlank()
                || reason == null || reason.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "A verified evidence reference and reconciliation reason are required");
        }
        LeaveEntitlementReconciliationCase reviewCase = new LeaveEntitlementReconciliationCase(
                companyId, employeeId, leaveType, currentFingerprint, evidenceReference.trim(),
                reason.trim(), actor.getId(), clock.instant());
        try {
            LeaveEntitlementReconciliationCase saved = cases.saveAndFlush(reviewCase);
            return caseView(saved);
        } catch (DataIntegrityViolationException exception) {
            if (isOpenCaseConflict(exception)) {
                throw new ApiException(HttpStatus.CONFLICT,
                        "An open reconciliation review already exists for this employee and leave type");
            }
            throw exception;
        }
    }

    @Transactional(readOnly = true)
    public LeaveReconciliationCaseView getCase(UUID companyId, CurrentUser actor, UUID caseId) {
        requireCompanyStaff(companyId, actor);
        LeaveEntitlementReconciliationCase reviewCase = cases.findByIdAndCompanyId(caseId, companyId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Reconciliation review not found"));
        return caseView(reviewCase);
    }

    @Transactional
    public LeaveReconciliationCaseView approve(UUID companyId, CurrentUser actor, UUID caseId, String reason) {
        requireCompanyStaff(companyId, actor);
        LeaveEntitlementReconciliationCase initial = cases.findByIdAndCompanyId(caseId, companyId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Reconciliation review not found"));
        lockPolicyType(companyId, initial.getLeaveType());
        employees.findForUpdateByIdAndCompanyId(initial.getEmployeeId(), companyId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Employee not found"));
        LeaveEntitlementReconciliationCase reviewCase = cases.findForUpdate(caseId, companyId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Reconciliation review not found"));
        if (reviewCase.getStatus() != LeaveReconciliationCaseStatus.PENDING_REVIEW) {
            throw new ApiException(HttpStatus.CONFLICT, "Reconciliation review is no longer pending");
        }
        if (reviewCase.getRequestedBy().equals(actor.getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN,
                    "The requester cannot approve their own reconciliation review");
        }
        if (reason == null || reason.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "An approval reason is required");
        }

        ReconciliationAssessment assessment = previews.dryRunReconciliation(
                companyId, reviewCase.getEmployeeId(), reviewCase.getLeaveType());
        String currentFingerprint = fingerprint(companyId, reviewCase.getEmployeeId(),
                reviewCase.getLeaveType(), assessment);
        if (!constantTimeEquals(currentFingerprint, reviewCase.getAssessmentFingerprint())
                || adjustmentRequired(assessment)) {
            reviewCase.markStale(actor.getId(), clock.instant());
            LeaveEntitlementReconciliationCase stale = cases.saveAndFlush(reviewCase);
            return caseView(stale);
        }

        try {
            reviewCase.approve(actor.getId(), clock.instant(), reason.trim());
        } catch (IllegalArgumentException exception) {
            throw new ApiException(HttpStatus.FORBIDDEN,
                    "The requester cannot approve their own reconciliation review");
        }
        LeaveEntitlementReconciliationCase approved = cases.saveAndFlush(reviewCase);
        eligibilityService.markReconciled(companyId, reviewCase.getEmployeeId(),
                reviewCase.getLeaveType(), actor.getId(),
                "Approved no-adjustment reconciliation review " + reviewCase.getId());
        return caseView(approved);
    }

    private boolean adjustmentRequired(ReconciliationAssessment assessment) {
        if (assessment.status() != LeaveEntitlementPreviewService.PreviewStatus.READY
                || assessment.requiresManualReview() || assessment.hasUntrackedLedgerHistory()
                || assessment.hasManualAdjustments()
                || assessment.legacyUntrackedNetBalance().signum() != 0
                || assessment.policyCalculations().isEmpty()) {
            return true;
        }
        return assessment.policyCalculations().stream()
                .map(value -> value.calculation())
                .anyMatch(LeaveEntitlementReconciliationService::requiresLedgerChange);
    }

    private static boolean requiresLedgerChange(Calculation calculation) {
        return calculation.reconciliationRequired()
                || calculation.earnedToDateDays().signum() > 0
                || calculation.earnedForPeriodDays().signum() > 0
                || calculation.creditDueDays().signum() > 0
                || calculation.cappedDays().signum() > 0;
    }

    private String fingerprint(UUID companyId, UUID employeeId, LeaveType leaveType,
                               ReconciliationAssessment assessment) {
        String material = assessment.toString()
                + "|" + rowFingerprint("""
                    select md5(coalesce(to_jsonb(employee)::text, ''))
                    from employees employee where employee.id = ? and employee.company_id = ?
                    """, employeeId, companyId)
                + "|" + aggregateFingerprint("""
                    select md5(coalesce(string_agg(to_jsonb(company)::text, '' order by company.id), ''))
                    from companies company where company.id = ?
                    """, companyId)
                + "|" + aggregateFingerprint("""
                    select md5(coalesce(string_agg(to_jsonb(policy)::text, E'\\n' order by policy.id), ''))
                    from leave_policy_versions policy where policy.company_id = ? and policy.leave_type = ?
                    """, companyId, leaveType.name())
                + "|" + aggregateFingerprint("""
                    select md5(coalesce(string_agg(to_jsonb(scope)::text, E'\\n'
                        order by scope.policy_version_id, scope.department_id), ''))
                    from leave_policy_version_departments scope where scope.company_id = ?
                    """, companyId)
                + "|" + aggregateFingerprint("""
                    select md5(coalesce(string_agg(to_jsonb(period)::text, E'\\n' order by period.id), ''))
                    from employee_employment_periods period
                    where period.company_id = ? and period.employee_id = ?
                    """, companyId, employeeId)
                + "|" + aggregateFingerprint("""
                    select md5(coalesce(string_agg(to_jsonb(event)::text, E'\\n' order by event.id), ''))
                    from employee_employment_history event
                    where event.company_id = ? and event.employee_id = ?
                    """, companyId, employeeId)
                + "|" + aggregateFingerprint("""
                    select md5(coalesce(string_agg(to_jsonb(entry)::text, E'\\n' order by entry.id), ''))
                    from leave_balance_entries entry
                    where entry.company_id = ? and entry.employee_id = ? and entry.leave_type = ?
                    """, companyId, employeeId, leaveType.name())
                + "|" + aggregateFingerprint("""
                    select md5(coalesce(string_agg(to_jsonb(operation)::text, E'\\n' order by operation.id), ''))
                    from leave_balance_operations operation
                    where operation.company_id = ? and operation.employee_id = ? and operation.leave_type = ?
                    """, companyId, employeeId, leaveType.name())
                + "|" + aggregateFingerprint("""
                    select md5(coalesce(string_agg(to_jsonb(allocation)::text, E'\\n' order by allocation.id), ''))
                    from leave_balance_entry_allocations allocation
                    where allocation.company_id = ? and allocation.employee_id = ? and allocation.leave_type = ?
                    """, companyId, employeeId, leaveType.name())
                + "|" + aggregateFingerprint("""
                    select md5(coalesce(string_agg(to_jsonb(gate)::text, '' order by gate.id), ''))
                    from leave_accrual_eligibility gate
                    where gate.company_id = ? and gate.employee_id = ? and gate.leave_type = ?
                    """, companyId, employeeId, leaveType.name());
        return sha256(material);
    }

    private String rowFingerprint(String sql, Object... parameters) {
        String result = jdbc.queryForObject(sql, String.class, parameters);
        return Objects.requireNonNull(result, "Employee fingerprint query returned no result");
    }

    private String aggregateFingerprint(String sql, Object... parameters) {
        String result = jdbc.queryForObject(sql, String.class, parameters);
        return Objects.requireNonNull(result, "Reconciliation fingerprint query returned no result");
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required for reconciliation fingerprints", exception);
        }
    }

    private boolean constantTimeEquals(String first, String second) {
        if (first == null || second == null) {
            return false;
        }
        return MessageDigest.isEqual(first.getBytes(StandardCharsets.US_ASCII),
                second.getBytes(StandardCharsets.US_ASCII));
    }

    private boolean isOpenCaseConflict(DataIntegrityViolationException exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof org.hibernate.exception.ConstraintViolationException violation) {
                return "uq_leave_reconciliation_case_pending".equals(violation.getConstraintName());
            }
            cause = cause.getCause();
        }
        return false;
    }

    private void lockPolicyType(UUID companyId, LeaveType leaveType) {
        int lockKey = (companyId.toString() + leaveType.name()).hashCode();
        jdbc.queryForList("select pg_advisory_xact_lock(?, ?)", POLICY_LOCK_NAMESPACE, lockKey);
    }

    private LeaveReconciliationCaseView caseView(LeaveEntitlementReconciliationCase reviewCase) {
        ReconciliationAssessment assessment = previews.dryRunReconciliation(
                reviewCase.getCompanyId(), reviewCase.getEmployeeId(), reviewCase.getLeaveType());
        return new LeaveReconciliationCaseView(reviewCase.getId(), reviewCase.getEmployeeId(),
                reviewCase.getLeaveType(), reviewCase.getStatus(), reviewCase.getRequestedBy(),
                reviewCase.getRequestedAt(), reviewCase.getEvidenceReference(),
                reviewCase.getRequestReason(), reviewCase.getReviewedBy(), reviewCase.getReviewedAt(),
                reviewCase.getReviewReason(), assessment);
    }

    private void requirePaidLeaveType(LeaveType leaveType) {
        if (leaveType == null || leaveType == LeaveType.UNPAID) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Reconciliation is only available for paid leave types");
        }
    }

    private void requireCompanyStaff(UUID companyId, CurrentUser actor) {
        accessPolicy.requireCompanyStaff(actor, companyId);
    }
}
