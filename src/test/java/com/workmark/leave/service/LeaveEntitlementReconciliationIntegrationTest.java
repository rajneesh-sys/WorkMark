package com.workmark.leave.service;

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
import com.workmark.employee.entity.EmployeeStatus;
import com.workmark.employee.repository.EmployeeEmploymentEventRepository;
import com.workmark.employee.repository.EmployeeEmploymentPeriodRepository;
import com.workmark.employee.repository.EmployeeRepository;
import com.workmark.leave.dto.LeaveReconciliationPreviewView;
import com.workmark.leave.entity.LeaveAccrualEligibility;
import com.workmark.leave.entity.LeaveAccrualEligibilitySource;
import com.workmark.leave.entity.LeaveAccrualEligibilityStatus;
import com.workmark.leave.entity.LeaveBalanceEntry;
import com.workmark.leave.entity.LeavePolicy;
import com.workmark.leave.entity.LeavePolicyRoundingMode;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeavePolicyYearType;
import com.workmark.leave.entity.LeaveJoiningDateRule;
import com.workmark.leave.entity.LeaveReconciliationCaseStatus;
import com.workmark.leave.entity.LeaveTransactionType;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeaveAccrualEligibilityRepository;
import com.workmark.leave.repository.LeaveBalanceEntryRepository;
import com.workmark.leave.repository.LeavePolicyRepository;
import com.workmark.leave.repository.LeavePolicyVersionRepository;
import com.workmark.security.CurrentUser;
import com.workmark.testing.CloseTestContextAfterClass;
import com.workmark.testing.PostgresTestDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static com.workmark.leave.entity.LeaveAccrualFrequency.ANNUAL;
import static com.workmark.leave.entity.LeaveCreditMethod.UPFRONT;
import static com.workmark.leave.entity.LeaveEligibilityScope.ALL_EMPLOYEES;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;

@SpringBootTest(properties = "app.jwt.secret=leave-reconciliation-integration-secret-with-more-than-32-characters")
@CloseTestContextAfterClass
class LeaveEntitlementReconciliationIntegrationTest {
    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.registerProperties(registry, LeaveEntitlementReconciliationIntegrationTest.class);
    }

    @Autowired CompanyRepository companies;
    @Autowired UserAccountRepository users;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeEmploymentEventRepository employmentEvents;
    @Autowired EmployeeEmploymentPeriodRepository employmentPeriods;
    @Autowired LeavePolicyRepository policies;
    @Autowired LeavePolicyVersionRepository policyVersions;
    @Autowired LeavePolicyVersionService policyVersionService;
    @Autowired LeaveAccrualEligibilityRepository eligibility;
    @Autowired LeaveBalanceEntryRepository entries;
    @Autowired LeaveEntitlementReconciliationService reconciliation;

    private Company company;
    private UserAccount requester;
    private UserAccount reviewer;
    private Employee employee;
    private LeavePolicyVersion activePolicy;
    private CurrentUser requesterPrincipal;
    private CurrentUser reviewerPrincipal;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString();
        company = companies.save(new Company("Reconciliation " + suffix, suffix + "@example.com", null, null));
        requester = users.save(new UserAccount(company.getId(), "Requester",
                "requester-" + suffix + "@example.com", "stored-hash", UserRole.HR));
        reviewer = users.save(new UserAccount(company.getId(), "Reviewer",
                "reviewer-" + suffix + "@example.com", "stored-hash", UserRole.COMPANY_ADMIN));
        requesterPrincipal = principal(requester);
        reviewerPrincipal = principal(reviewer);
        LocalDate joiningDate = LocalDate.of(LocalDate.now().getYear(), 1, 1);
        employee = employees.save(new Employee(company.getId(), "E-" + suffix, "Leave", "Person",
                "leave-" + suffix + "@example.com", null, null, null, null, joiningDate));
        employmentEvents.saveAndFlush(new EmployeeEmploymentEvent(company.getId(), employee.getId(),
                EmploymentEventType.HIRED, joiningDate, null, EmployeeStatus.ACTIVE, null, joiningDate,
                requester.getId(), "Verified historical employment record"));
        employmentPeriods.saveAndFlush(new EmployeeEmploymentPeriod(company.getId(), employee.getId(),
                joiningDate, requester.getId(), "Verified active employment interval"));

        LeavePolicy policy = policies.saveAndFlush(new LeavePolicy(company.getId(), LeaveType.CASUAL,
                BigDecimal.ZERO, BigDecimal.ZERO, 0, false, true));
        activePolicy = policyVersions.saveAndFlush(new LeavePolicyVersion(policy.getId(), company.getId(), LeaveType.CASUAL,
                1, BigDecimal.ZERO, ANNUAL, UPFRONT, true,
                LeavePolicyYearType.CALENDAR, 1, 1, joiningDate, null,
                LeaveJoiningDateRule.PRORATE, null, null, LeavePolicyRoundingMode.HALF_UP, 2,
                null, BigDecimal.ZERO, 0, false, false, false,
                ALL_EMPLOYEES, false, true, requester.getId()));
        eligibility.saveAndFlush(new LeaveAccrualEligibility(company.getId(), employee.getId(),
                LeaveType.CASUAL, LeaveAccrualEligibilityStatus.PENDING,
                LeaveAccrualEligibilitySource.LEGACY_BACKFILL, "Historical employee requires review"));
    }

    @Test
    void readOnlyPreviewAndIndependentApprovalDoNotWriteLedgerTransactions() {
        long entriesBefore = entries.countByCompanyIdAndEmployeeId(company.getId(), employee.getId());
        LeaveReconciliationPreviewView preview = reconciliation.preview(
                company.getId(), requesterPrincipal, employee.getId(), LeaveType.CASUAL);
        assertEquals(LeaveAccrualEligibilityStatus.PENDING, preview.eligibilityStatus());
        assertFalse(preview.adjustmentRequired());
        assertEquals(entriesBefore, entries.countByCompanyIdAndEmployeeId(company.getId(), employee.getId()));

        var reviewCase = reconciliation.requestReview(company.getId(), requesterPrincipal, employee.getId(),
                LeaveType.CASUAL, preview.assessmentFingerprint(), "HR-record-2026-001", "Verified no entitlement due");
        var approved = reconciliation.approve(company.getId(), reviewerPrincipal, reviewCase.id(),
                "Evidence verified and no adjustment is required");

        assertEquals(LeaveReconciliationCaseStatus.APPROVED, approved.status());
        assertEquals(LeaveAccrualEligibilityStatus.RECONCILED,
                eligibility.findByCompanyIdAndEmployeeIdAndLeaveType(
                        company.getId(), employee.getId(), LeaveType.CASUAL).orElseThrow().getStatus());
        assertEquals(entriesBefore, entries.countByCompanyIdAndEmployeeId(company.getId(), employee.getId()));
    }

    @Test
    void requesterCannotApproveOwnCaseAndOtherTenantCannotReadIt() {
        LeaveReconciliationPreviewView preview = reconciliation.preview(
                company.getId(), requesterPrincipal, employee.getId(), LeaveType.CASUAL);
        var reviewCase = reconciliation.requestReview(company.getId(), requesterPrincipal, employee.getId(),
                LeaveType.CASUAL, preview.assessmentFingerprint(), "HR-record-2026-002", "Verified no entitlement due");

        ApiException selfApproval = assertThrows(ApiException.class, () -> reconciliation.approve(
                company.getId(), requesterPrincipal, reviewCase.id(), "Self approval"));
        assertEquals(403, selfApproval.getStatus().value());

        Company otherCompany = companies.save(new Company("Other " + UUID.randomUUID(),
                UUID.randomUUID() + "@example.com", null, null));
        UserAccount otherAdmin = users.save(new UserAccount(otherCompany.getId(), "Other Admin",
                UUID.randomUUID() + "@example.com", "stored-hash", UserRole.COMPANY_ADMIN));
        ApiException crossTenant = assertThrows(ApiException.class, () -> reconciliation.getCase(
                otherCompany.getId(), principal(otherAdmin), reviewCase.id()));
        assertEquals(404, crossTenant.getStatus().value());
    }

    @Test
    void ledgerChangeAfterReviewRequestMarksCaseStaleWithoutChangingEligibility() {
        LeaveReconciliationPreviewView preview = reconciliation.preview(
                company.getId(), requesterPrincipal, employee.getId(), LeaveType.CASUAL);
        var reviewCase = reconciliation.requestReview(company.getId(), requesterPrincipal, employee.getId(),
                LeaveType.CASUAL, preview.assessmentFingerprint(), "HR-record-2026-003", "Verified no entitlement due");
        entries.saveAndFlush(new LeaveBalanceEntry(company.getId(), employee.getId(), LeaveType.CASUAL,
                LeaveTransactionType.ALLOCATION, BigDecimal.ONE, null, requester.getId(),
                "Concurrent manual ledger correction", Instant.now(), null));

        var result = reconciliation.approve(company.getId(), reviewerPrincipal, reviewCase.id(),
                "Assessment must be re-reviewed");

        assertEquals(LeaveReconciliationCaseStatus.STALE, result.status());
        assertEquals(LeaveAccrualEligibilityStatus.PENDING,
                eligibility.findByCompanyIdAndEmployeeIdAndLeaveType(
                        company.getId(), employee.getId(), LeaveType.CASUAL).orElseThrow().getStatus());
        assertEquals(1, entries.countByCompanyIdAndEmployeeId(company.getId(), employee.getId()));
    }

    @Test
    void unpaidLeaveIsRejectedBeforePreviewOrLedgerAccess() {
        ApiException error = assertThrows(ApiException.class, () -> reconciliation.preview(
                company.getId(), requesterPrincipal, employee.getId(), LeaveType.UNPAID));
        assertEquals(400, error.getStatus().value());
    }

    @Test
    void automaticAllocationRemainsDisabledByTheDatabaseRolloutGate() {
        ApiException error = assertThrows(ApiException.class, () -> policyVersionService.enableAutomaticAllocation(
                company.getId(), requesterPrincipal, activePolicy.getId()));

        assertEquals(409, error.getStatus().value());
        assertFalse(policyVersions.findByIdAndCompanyId(activePolicy.getId(), company.getId())
                .orElseThrow().isAutomaticAllocationEnabled());
    }

    private CurrentUser principal(UserAccount account) {
        return new CurrentUser(account.getId(), account.getCompanyId(), null, account.getEmail(),
                account.getPasswordHash(), account.getRole(), account.getTokenVersion());
    }
}
