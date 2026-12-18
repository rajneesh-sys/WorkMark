package com.workmark.employee.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Public contract for the bulk employee import workflow (template, preview, confirmation, history). */
public final class EmployeeImportDtos {
    private EmployeeImportDtos() {}

    public enum ImportStatus { PENDING_CONFIRMATION, COMPLETED, REJECTED, FAILED, EXPIRED }

    public enum ImportMode { ALL_OR_NOTHING, VALID_ROWS_ONLY }

    public enum ImportFileFormat {
        CSV("csv", "text/csv"),
        XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        XLS("xls", "application/vnd.ms-excel");

        public final String extension;
        public final String contentType;

        ImportFileFormat(String extension, String contentType) {
            this.extension = extension;
            this.contentType = contentType;
        }
    }

    public enum RowStatus { VALID, INVALID, DUPLICATE, CREATED, SKIPPED }

    @Schema(description = "A single validation problem for one spreadsheet cell or row")
    public record RowError(
            @Schema(description = "Template field key, or null for row-level problems") String field,
            @Schema(description = "Stable machine-readable error code") String code,
            @Schema(description = "Human-readable explanation") String message) {}

    @Schema(description = "One spreadsheet row with its normalized values and validation outcome")
    public record ImportRow(
            @Schema(description = "1-based physical row number in the uploaded file (header is row 1)") int rowNumber,
            RowStatus status,
            @Schema(description = "Normalized template values keyed by field") Map<String, String> values,
            List<RowError> errors,
            @Schema(description = "Non-blocking notices, e.g. an e-mail that already has a login account") List<RowError> warnings,
            @Schema(description = "Identifier of the employee created from this row, once imported") UUID employeeId) {

        public ImportRow withStatus(RowStatus newStatus) {
            return new ImportRow(rowNumber, newStatus, values, errors, warnings, employeeId);
        }

        public ImportRow withEmployee(UUID id) {
            return new ImportRow(rowNumber, RowStatus.CREATED, values, errors, warnings, id);
        }
    }

    public record ImportSummary(
            int totalRows, int validRows, int invalidRows, int duplicateRows,
            Integer createdRows, Integer skippedRows, Integer accountsProvisioned) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ImportView(
            UUID id,
            String fileName,
            ImportFileFormat fileFormat,
            ImportStatus status,
            ImportMode mode,
            boolean provisionAccounts,
            UUID actorId,
            String actorEmail,
            Instant createdAt,
            Instant expiresAt,
            Instant completedAt,
            String failureReason,
            ImportSummary summary,
            List<String> ignoredColumns,
            @Schema(description = "Row-level detail; omitted from history listings") List<ImportRow> rows) {}

    public record ConfirmRequest(
            @Schema(description = "Defaults to ALL_OR_NOTHING") ImportMode mode,
            @Schema(description = "Create login accounts (activation e-mail via the transactional outbox) for every imported employee. Defaults to false.")
            Boolean provisionAccounts) {
        public ImportMode modeOrDefault() { return mode == null ? ImportMode.ALL_OR_NOTHING : mode; }
        public boolean provisionAccountsOrDefault() { return Boolean.TRUE.equals(provisionAccounts); }
    }

    public record TemplateColumn(String field, String header, boolean required, String description, String example) {}

    public record ImportLimits(int maxFileBytes, int maxRows, List<String> acceptedExtensions,
                               List<TemplateColumn> columns) {}
}
