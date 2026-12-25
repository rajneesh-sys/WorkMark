package com.workmark.leave.controller;

import com.workmark.common.exception.ApiException;
import com.workmark.common.response.ApiResponse;
import com.workmark.leave.dto.LeaveReconciliationCaseApproveRequest;
import com.workmark.leave.dto.LeaveReconciliationCaseCreateRequest;
import com.workmark.leave.dto.LeaveReconciliationCaseView;
import com.workmark.leave.dto.LeaveReconciliationPreviewView;
import com.workmark.leave.entity.LeaveReconciliationCaseStatus;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.service.LeaveEntitlementReconciliationService;
import com.workmark.security.CurrentTenant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/leaves/accrual-eligibility")
@PreAuthorize("hasAnyRole('COMPANY_ADMIN','HR')")
@Tag(name = "Leave accrual eligibility", description = "Read-only assessment and guarded historical enrollment")
public class LeaveReconciliationController {
    private final LeaveEntitlementReconciliationService reconciliation;
    private final CurrentTenant tenant;

    public LeaveReconciliationController(LeaveEntitlementReconciliationService reconciliation,
                                         CurrentTenant tenant) {
        this.reconciliation = reconciliation;
        this.tenant = tenant;
    }

    @GetMapping("/{employeeId}/{leaveType}/reconciliation-preview")
    @Operation(summary = "Preview historical entitlement without changing the ledger")
    public ApiResponse<LeaveReconciliationPreviewView> preview(
            @PathVariable UUID employeeId, @PathVariable LeaveType leaveType) {
        return ApiResponse.ok("Read-only reconciliation assessment",
                reconciliation.preview(tenant.companyId(), tenant.user(), employeeId, leaveType));
    }

    @PostMapping("/{employeeId}/{leaveType}/reconciliation-cases")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Request independent review of a no-adjustment reconciliation assessment")
    public ApiResponse<LeaveReconciliationCaseView> requestReview(
            @PathVariable UUID employeeId,
            @PathVariable LeaveType leaveType,
            @Valid @RequestBody LeaveReconciliationCaseCreateRequest request) {
        return ApiResponse.ok("Reconciliation review requested",
                reconciliation.requestReview(tenant.companyId(), tenant.user(), employeeId, leaveType,
                        request.assessmentFingerprint(), request.evidenceReference(), request.reason()));
    }

    @GetMapping("/reconciliation-cases/{caseId}")
    @Operation(summary = "Read a reconciliation case and its current assessment")
    public ApiResponse<LeaveReconciliationCaseView> getCase(@PathVariable UUID caseId) {
        return ApiResponse.ok("Reconciliation review",
                reconciliation.getCase(tenant.companyId(), tenant.user(), caseId));
    }

    @PostMapping("/reconciliation-cases/{caseId}/approve")
    @Operation(summary = "Approve an unchanged, no-adjustment reconciliation case")
    public ApiResponse<LeaveReconciliationCaseView> approve(
            @PathVariable UUID caseId,
            @Valid @RequestBody LeaveReconciliationCaseApproveRequest request) {
        LeaveReconciliationCaseView review = reconciliation.approve(
                tenant.companyId(), tenant.user(), caseId, request.reason());
        if (review.status() == LeaveReconciliationCaseStatus.STALE) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "The assessment changed after it was requested; the case was marked stale");
        }
        return ApiResponse.ok("Reconciliation review approved", review);
    }
}
