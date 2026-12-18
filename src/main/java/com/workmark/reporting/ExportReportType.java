package com.workmark.reporting;

import com.workmark.common.exception.ApiException;
import org.springframework.http.HttpStatus;

import java.util.Arrays;
import java.util.List;

enum ExportReportType {
    WORKFORCE("workforce-summary", List.of("departmentId", "departmentName", "count")),
    DIRECTORY("employee-directory", List.of("employeeId", "employeeCode", "firstName", "lastName",
            "departmentId", "designation", "joiningDate", "employmentStatus")),
    JOINING("joining-trend", List.of("month", "count")),
    ATTENDANCE("attendance-records", List.of("id", "employeeId", "employeeCode", "attendanceDate",
            "checkInTime", "checkOutTime", "totalWorkingMinutes", "status", "employmentStatus")),
    ATTENDANCE_MONTHLY("attendance-monthly", List.of("key", "recordCount", "inProgress", "present", "absent", "halfDay",
            "late", "onLeave", "completedMinutes", "incompleteCount", "missingCheckoutCount")),
    LEAVE_REQUESTS("leave-requests", List.of("id", "employeeId", "employeeCode", "leaveType", "startDate",
            "endDate", "numberOfDays", "status", "employmentStatus")),
    LEAVE_EMPLOYEES("leave-employees", List.of("key", "requestCount")),
    UPCOMING("leave-upcoming", List.of("id", "employeeId", "employeeCode", "leaveType", "startDate",
            "endDate", "numberOfDays", "status", "employmentStatus")),
    PENDING("leave-pending", List.of("id", "employeeId", "employeeCode", "leaveType", "startDate", "endDate",
            "numberOfDays", "employmentStatus", "submittedAt", "ageMinutes", "activeEmployee"));

    final String name;
    final List<String> columns;

    ExportReportType(String name, List<String> columns) {
        this.name = name;
        this.columns = columns;
    }

    static ExportReportType parse(String name) {
        return Arrays.stream(values()).filter(type -> type.name.equals(name)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Invalid report type"));
    }
}
