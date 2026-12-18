package com.workmark.employee.controller;

import com.workmark.common.exception.ApiException;
import com.workmark.common.response.ApiResponse;
import com.workmark.common.response.PageResponse;
import com.workmark.employee.dto.EmployeeImportDtos.ConfirmRequest;
import com.workmark.employee.dto.EmployeeImportDtos.ImportFileFormat;
import com.workmark.employee.dto.EmployeeImportDtos.ImportLimits;
import com.workmark.employee.dto.EmployeeImportDtos.ImportView;
import com.workmark.employee.importing.EmployeeImportService;
import com.workmark.security.CurrentTenant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Locale;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/employees/imports")
@PreAuthorize("hasAnyRole('COMPANY_ADMIN','HR')")
@Tag(name = "Employee imports", description = "Bulk employee creation from CSV/XLSX uploads (Company Admin and HR)")
public class EmployeeImportController {
    private final EmployeeImportService imports;
    private final CurrentTenant tenant;

    public EmployeeImportController(EmployeeImportService imports, CurrentTenant tenant) {
        this.imports = imports;
        this.tenant = tenant;
    }

    @GetMapping("/limits")
    @Operation(summary = "Describe accepted formats, limits and template columns")
    public ApiResponse<ImportLimits> limits() {
        return ApiResponse.ok("Import limits", imports.limits(tenant.companyId(), tenant.user()));
    }

    @GetMapping(value = "/template", produces = {"text/csv",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"})
    @Operation(summary = "Download the employee import template (csv or xlsx)")
    public ResponseEntity<byte[]> template(
            @Parameter(description = "csv or xlsx") @RequestParam(defaultValue = "xlsx") String format) {
        ImportFileFormat fileFormat = switch (format.toLowerCase(Locale.ROOT)) {
            case "csv" -> ImportFileFormat.CSV;
            case "xlsx" -> ImportFileFormat.XLSX;
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "Template format must be csv or xlsx");
        };
        byte[] body = imports.template(tenant.companyId(), tenant.user(), fileFormat);
        return download(body, "workmark-employee-import-template." + fileFormat.extension, fileFormat.contentType);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Upload a file, validate every row and stage the import for confirmation")
    public ApiResponse<ImportView> upload(@RequestPart("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            throw new com.workmark.common.exception.ApiFieldException(HttpStatus.BAD_REQUEST,
                    "Validation failed", java.util.Map.of("file", "The uploaded file is empty"));
        }
        ImportView view = imports.preview(tenant.companyId(), tenant.user(), file.getOriginalFilename(),
                file.getBytes());
        return ApiResponse.ok("Import validated", view);
    }

    @GetMapping
    @Operation(summary = "List previous imports for the authenticated company (newest first)")
    public ApiResponse<PageResponse<ImportView>> history(@RequestParam(defaultValue = "0") int page) {
        return ApiResponse.ok("Import history", imports.history(tenant.companyId(), tenant.user(), page));
    }

    @GetMapping("/{importId}")
    @Operation(summary = "Get a staged or completed import including row-level results")
    public ApiResponse<ImportView> get(@PathVariable UUID importId) {
        return ApiResponse.ok("Import details", imports.get(tenant.companyId(), tenant.user(), importId));
    }

    @PostMapping("/{importId}/confirm")
    @Operation(summary = "Re-validate the staged rows and create the employees atomically",
            description = "Repeating a confirmation for a completed import returns the original result. "
                    + "A REJECTED status means re-validation failed and nothing was imported.")
    public ApiResponse<ImportView> confirm(@PathVariable UUID importId,
                                           @RequestBody(required = false) ConfirmRequest request) {
        ConfirmRequest effective = request == null ? new ConfirmRequest(null, null) : request;
        ImportView view = imports.confirm(tenant.companyId(), tenant.user(), importId, effective);
        return ApiResponse.ok(view.status().name().equals("COMPLETED") ? "Import completed" : "Import not applied",
                view);
    }

    @GetMapping(value = "/{importId}/error-report", produces = "text/csv")
    @Operation(summary = "Download a CSV listing every row that was not imported, with its errors")
    public ResponseEntity<byte[]> errorReport(@PathVariable UUID importId) {
        byte[] body = imports.errorReport(tenant.companyId(), tenant.user(), importId);
        return download(body, "workmark-employee-import-errors-" + importId + ".csv", ImportFileFormat.CSV.contentType);
    }

    private static ResponseEntity<byte[]> download(byte[] body, String fileName, String contentType) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(fileName).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(contentType))
                .contentLength(body.length)
                .body(body);
    }
}
