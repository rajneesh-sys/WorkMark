package com.workmark.leave.controller;

import com.workmark.common.response.ApiResponse;
import com.workmark.leave.dto.LeavePolicyVersionCloseRequest;
import com.workmark.leave.dto.LeavePolicyVersionCreateRequest;
import com.workmark.leave.dto.LeavePolicyVersionView;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.service.LeavePolicyVersionService;
import com.workmark.security.CurrentTenant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/leaves/policy-versions")
@PreAuthorize("hasAnyRole('COMPANY_ADMIN','HR')")
@Tag(name = "Leave policy versions", description = "Tenant-authorized immutable leave policy lifecycle")
public class LeavePolicyVersionController {
    private final LeavePolicyVersionService policyVersions;
    private final CurrentTenant tenant;

    public LeavePolicyVersionController(LeavePolicyVersionService policyVersions, CurrentTenant tenant) {
        this.policyVersions = policyVersions;
        this.tenant = tenant;
    }

    @GetMapping
    @Operation(summary = "List versioned policies for one leave type")
    public ApiResponse<List<LeavePolicyVersionView>> list(@RequestParam LeaveType leaveType) {
        return ApiResponse.ok("Leave policy versions",
                policyVersions.list(tenant.companyId(), tenant.user(), leaveType));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a disabled draft policy version")
    public ApiResponse<LeavePolicyVersionView> create(
            @Valid @RequestBody LeavePolicyVersionCreateRequest request) {
        return ApiResponse.ok("Leave policy version created",
                policyVersions.createDraft(tenant.companyId(), tenant.user(), request));
    }

    @PostMapping("/{id}/finalize-eligibility")
    @Operation(summary = "Finalize immutable employee eligibility for a policy version")
    public ApiResponse<LeavePolicyVersionView> finalizeEligibility(@PathVariable UUID id) {
        return ApiResponse.ok("Policy eligibility finalized",
                policyVersions.finalizeEligibility(tenant.companyId(), tenant.user(), id));
    }

    @PostMapping("/{id}/activate")
    @Operation(summary = "Activate a finalized policy version without enabling automatic allocation")
    public ApiResponse<LeavePolicyVersionView> activate(@PathVariable UUID id) {
        return ApiResponse.ok("Leave policy version activated",
                policyVersions.activate(tenant.companyId(), tenant.user(), id));
    }

    @PutMapping("/{id}/effective-period")
    @Operation(summary = "Close a policy version at an inclusive effective date")
    public ApiResponse<LeavePolicyVersionView> close(
            @PathVariable UUID id, @Valid @RequestBody LeavePolicyVersionCloseRequest request) {
        return ApiResponse.ok("Leave policy version closed",
                policyVersions.close(tenant.companyId(), tenant.user(), id, request.lastEffectiveDate()));
    }

    @PostMapping("/{id}/enable-automatic-allocation")
    @Operation(summary = "Request allocation enablement; disabled until separately approved rollout")
    public ApiResponse<LeavePolicyVersionView> enableAutomaticAllocation(@PathVariable UUID id) {
        return ApiResponse.ok("Automatic allocation enabled",
                policyVersions.enableAutomaticAllocation(tenant.companyId(), tenant.user(), id));
    }
}
