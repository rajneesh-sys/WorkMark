package com.workmark.reporting;

import com.workmark.common.response.ApiResponse;
import com.workmark.security.CurrentTenant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reporting")
@PreAuthorize("hasAnyRole('COMPANY_ADMIN','HR','MANAGER','EMPLOYEE')")
@Tag(name = "Reporting", description = "Read-only tenant-scoped workforce reports")
public class ReportController {
    private final ReportingService reports;
    private final CurrentTenant tenant;

    public ReportController(ReportingService reports, CurrentTenant tenant) {
        this.reports = reports;
        this.tenant = tenant;
    }

    @GetMapping("/workforce/summary")
    @Operation(summary = "Current workforce counts and department distribution")
    public ApiResponse<ReportModels.WorkforceReport> workforce(@RequestParam MultiValueMap<String, String> params) {
        return ApiResponse.ok("Workforce summary", reports.workforce(tenant.companyId(), tenant.user(), params));
    }

    @GetMapping("/workforce/joining-trend")
    @Operation(summary = "Joining dates grouped by month")
    public ApiResponse<ReportModels.PagedReport> joining(@RequestParam MultiValueMap<String, String> params) {
        return ApiResponse.ok("Joining trend", reports.report("joining", tenant.companyId(), tenant.user(), params));
    }

    @GetMapping("/attendance/summary")
    @Operation(summary = "Recorded attendance grouped by day, month, or current department",
            description = "Includes inProgress, present, absent and other stored-status counts. "
                    + "The attendanceStatus filter accepts IN_PROGRESS, PRESENT, ABSENT, HALF_DAY, LATE or ON_LEAVE.")
    public ApiResponse<ReportModels.PagedReport> attendanceSummary(@RequestParam MultiValueMap<String, String> params) {
        return ApiResponse.ok("Attendance summary", reports.report("attendance-summary", tenant.companyId(), tenant.user(), params));
    }

    @GetMapping("/attendance/records")
    @Operation(summary = "Recorded attendance for authorized employees")
    public ApiResponse<ReportModels.PagedReport> attendanceRecords(@RequestParam MultiValueMap<String, String> params) {
        return ApiResponse.ok("Attendance records", reports.report("attendance-records", tenant.companyId(), tenant.user(), params));
    }

    @GetMapping("/leave/summary")
    @Operation(summary = "Leave request counts by current status, type, department, employee, or start month")
    public ApiResponse<ReportModels.PagedReport> leaveSummary(@RequestParam MultiValueMap<String, String> params) {
        return ApiResponse.ok("Leave summary", reports.report("leave-summary", tenant.companyId(), tenant.user(), params));
    }

    @GetMapping("/leave/requests")
    @Operation(summary = "Leave requests for authorized employees")
    public ApiResponse<ReportModels.PagedReport> leaveRequests(@RequestParam MultiValueMap<String, String> params) {
        return ApiResponse.ok("Leave requests", reports.report("leave-requests", tenant.companyId(), tenant.user(), params));
    }

    @GetMapping("/leave/upcoming")
    @Operation(summary = "Upcoming approved leave for authorized employees",
            description = "Requires inclusive from and to dates. Optional departmentId, employeeId, employmentStatus, "
                    + "leaveType, page, size and sort. Defaults to active employees; dates use the company-local day. "
                    + "Sort fields: startDate, endDate, employeeId, id; format field,asc|desc.")
    public ApiResponse<ReportModels.UpcomingReport> upcoming(@RequestParam MultiValueMap<String, String> params) {
        return ApiResponse.ok("Upcoming leave", reports.upcoming(tenant.companyId(), tenant.user(), params));
    }

    @GetMapping("/leave/pending")
    @Operation(summary = "Pending leave in the current approver's scope; approval checks still apply",
            description = "Company Admin, HR and current direct-report managers only. Optional departmentId, "
                    + "employeeId, employmentStatus, leaveType, page, size and sort. Sort fields: submittedAt, "
                    + "employeeId, startDate, id; format field,asc|desc. Missing submission history yields null age.")
    public ApiResponse<ReportModels.PendingReport> pending(@RequestParam MultiValueMap<String, String> params) {
        return ApiResponse.ok("Pending leave", reports.pending(tenant.companyId(), tenant.user(), params));
    }

    @GetMapping("/leave/pending/summary")
    @Operation(summary = "Pending leave counts by current department or leave type",
            description = "Company Admin, HR and current direct-report managers only. Requires groupBy=department|type; "
                    + "optional departmentId, employeeId, employmentStatus, leaveType, page and size.")
    public ApiResponse<ReportModels.PagedReport> pendingSummary(@RequestParam MultiValueMap<String, String> params) {
        return ApiResponse.ok("Pending leave summary", reports.pendingSummary(tenant.companyId(), tenant.user(), params));
    }
}
