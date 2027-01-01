package com.workmark.leave.controller;

import com.workmark.common.response.ApiResponse;
import com.workmark.leave.scheduler.LeaveAccrualControlService;
import com.workmark.leave.scheduler.LeaveAccrualControlService.LeaveAccrualTenantControlView;
import com.workmark.leave.scheduler.LeaveAccrualProcessingMode;
import com.workmark.security.CurrentTenant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/leaves/accrual-scheduler")
@Tag(name = "Leave accrual scheduler", description = "Tenant fail-closed control and operational recovery")
public class LeaveAccrualSchedulerController {
    private final LeaveAccrualControlService control;
    private final CurrentTenant tenant;

    public LeaveAccrualSchedulerController(LeaveAccrualControlService control, CurrentTenant tenant) {
        this.control = control;
        this.tenant = tenant;
    }

    @GetMapping("/control")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','HR')")
    @Operation(summary = "Read the tenant's accrual scheduler control")
    public ApiResponse<LeaveAccrualTenantControlView> getControl() {
        return ApiResponse.ok("Leave accrual scheduler control",
                control.get(tenant.companyId(), tenant.user()));
    }

    @PostMapping("/control")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','HR')")
    @Operation(summary = "Change the tenant scheduler mode; EXECUTE is rejected")
    public ApiResponse<LeaveAccrualTenantControlView> setControl(
            @Valid @RequestBody ControlRequest request) {
        return ApiResponse.ok("Leave accrual scheduler control updated",
                control.setMode(tenant.companyId(), request.mode(), request.reason(), tenant.user()));
    }

    @PostMapping("/resume")
    @ResponseStatus(HttpStatus.OK)
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','HR')")
    @Operation(summary = "Resume a halted tenant after operator review")
    public ApiResponse<Boolean> resume() {
        return ApiResponse.ok("Leave accrual tenant resume attempted",
                control.resume(tenant.companyId(), tenant.user()));
    }

    public record ControlRequest(LeaveAccrualProcessingMode mode,
                                 @NotBlank @Size(max = 1000) String reason) {}
}
