package com.workmark.reporting;

import com.workmark.common.exception.ApiException;
import com.workmark.security.CurrentTenant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
@RequestMapping("/api/v1/reporting")
@PreAuthorize("hasAnyRole('COMPANY_ADMIN','HR','MANAGER','EMPLOYEE')")
@Tag(name = "Reporting", description = "Read-only tenant-scoped workforce reports")
class ReportExportController {
    private final CurrentTenant tenant;
    private final ReportExportService exports;

    ReportExportController(CurrentTenant tenant, ReportExportService exports) {
        this.tenant = tenant;
        this.exports = exports;
    }

    @GetMapping("/exports/{reportType}")
    @Operation(summary = "Generate a bounded and audited CSV or XLSX report",
            description = "Requires format=csv|xlsx. Report types: workforce-summary, employee-directory, "
                    + "joining-trend, attendance-records, attendance-monthly, leave-requests, leave-employees, "
                    + "leave-upcoming and leave-pending. Filters follow the corresponding reporting endpoint; "
                    + "page, size and groupBy are not accepted. Date ranges are inclusive. Current department "
                    + "and employment status are not historical. Exports can be rejected for authorization "
                    + "changes, capacity, row or byte limits; narrow filters on 413.")
    @Parameters({
            @Parameter(name = "format", in = ParameterIn.QUERY, required = true,
                    schema = @Schema(allowableValues = {"csv", "xlsx"})),
            @Parameter(name = "from", in = ParameterIn.QUERY, schema = @Schema(type = "string", format = "date")),
            @Parameter(name = "to", in = ParameterIn.QUERY, schema = @Schema(type = "string", format = "date")),
            @Parameter(name = "departmentId", in = ParameterIn.QUERY, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "employeeId", in = ParameterIn.QUERY, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "employmentStatus", in = ParameterIn.QUERY),
            @Parameter(name = "attendanceStatus", in = ParameterIn.QUERY),
            @Parameter(name = "leaveType", in = ParameterIn.QUERY),
            @Parameter(name = "sort", in = ParameterIn.QUERY),
            @Parameter(name = "search", in = ParameterIn.QUERY)
    })
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Report file", content = {
                    @Content(mediaType = "text/csv", schema = @Schema(type = "string", format = "binary")),
                    @Content(mediaType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            schema = @Schema(type = "string", format = "binary"))}),
            @ApiResponse(responseCode = "400", description = "Invalid parameter"),
            @ApiResponse(responseCode = "401", description = "Authentication required"),
            @ApiResponse(responseCode = "403", description = "Forbidden or authorization changed"),
            @ApiResponse(responseCode = "404", description = "Filter inaccessible or not found"),
            @ApiResponse(responseCode = "413", description = "Export limit exceeded; narrow filters"),
            @ApiResponse(responseCode = "429", description = "Export capacity unavailable"),
            @ApiResponse(responseCode = "503", description = "Export unavailable")
    })
    public void export(@PathVariable String reportType,
                       @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> input,
                       HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (!input.containsKey("format") || input.get("format").size() != 1) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid export format");
        }
        ExportFormat format = ExportFormat.parse(input.getFirst("format"));
        ExportReportType type = ExportReportType.parse(reportType);
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith("Bearer ")) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        MultiValueMap<String, String> filters = new LinkedMultiValueMap<>(input);
        filters.remove("format");
        exports.export(tenant.user(), header.substring(7), type, format, filters, response);
    }
}
