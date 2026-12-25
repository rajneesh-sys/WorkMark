package com.workmark.employee.importing;

import com.workmark.auth.dto.CreateEmployeeAccountRequest;
import com.workmark.auth.service.AuthService;
import com.workmark.common.exception.ApiException;
import com.workmark.common.response.PageResponse;
import com.workmark.department.entity.Department;
import com.workmark.department.entity.DepartmentStatus;
import com.workmark.department.repository.DepartmentRepository;
import com.workmark.employee.dto.EmployeeImportDtos.ConfirmRequest;
import com.workmark.employee.dto.EmployeeImportDtos.ImportFileFormat;
import com.workmark.employee.dto.EmployeeImportDtos.ImportLimits;
import com.workmark.employee.dto.EmployeeImportDtos.ImportMode;
import com.workmark.employee.dto.EmployeeImportDtos.ImportRow;
import com.workmark.employee.dto.EmployeeImportDtos.ImportStatus;
import com.workmark.employee.dto.EmployeeImportDtos.ImportSummary;
import com.workmark.employee.dto.EmployeeImportDtos.ImportView;
import com.workmark.employee.dto.EmployeeImportDtos.RowStatus;
import com.workmark.employee.dto.EmployeeRequest;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.importing.EmployeeImportRepository.ImportRecord;
import com.workmark.employee.importing.EmployeeImportValidator.ResolvedRow;
import com.workmark.employee.importing.ParsedImportFile.ParsedRow;
import com.workmark.employee.repository.EmployeeRepository;
import com.workmark.employee.service.EmployeeAccessPolicy;
import com.workmark.employee.service.EmployeeEmploymentService;
import com.workmark.leave.service.LeaveAccrualEligibilityService;
import com.workmark.security.CurrentUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.servlet.autoconfigure.MultipartProperties;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Orchestrates the bulk import workflow: template download, upload/preview (staging), confirmation with
 * re-validation inside a single tenant-serialized transaction, error reports and audit history.
 *
 * <p>Transaction boundaries: preview runs in one transaction (reads + staged insert). Confirmation runs the
 * re-validation, employee inserts and optional account provisioning in one transaction; if anything fails
 * the whole batch rolls back and the terminal status is recorded in a second, independent transaction.
 */
@Service
public class EmployeeImportService {
    private static final Logger log = LoggerFactory.getLogger(EmployeeImportService.class);
    private static final int ADVISORY_LOCK_NAMESPACE = 0x454D5049; // "EMPI"
    private static final int MAX_PREVIEW_TRANSACTION_SECONDS = 60;
    private static final int MAX_COMMIT_TRANSACTION_SECONDS = 300;
    private static final long MULTIPART_OVERHEAD_ALLOWANCE_BYTES = 64 * 1024;

    private final EmployeeImportParser parser;
    private final EmployeeImportValidator validator;
    private final EmployeeImportRepository imports;
    private final EmployeeRepository employees;
    private final DepartmentRepository departments;
    private final EmployeeAccessPolicy accessPolicy;
    private final EmployeeEmploymentService employment;
    private final LeaveAccrualEligibilityService accrualEligibility;
    private final AuthService auth;
    private final EmployeeImportProperties properties;
    private final MultipartProperties multipartProperties;
    private final EmployeeImportFiles files;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final TransactionTemplate previewTransaction;
    private final TransactionTemplate commitTransaction;
    private final TransactionTemplate outcomeTransaction;

    public EmployeeImportService(EmployeeImportParser parser, EmployeeImportValidator validator,
                                 EmployeeImportRepository imports, EmployeeRepository employees,
                                 DepartmentRepository departments, EmployeeAccessPolicy accessPolicy,
                                 EmployeeEmploymentService employment,
                                 LeaveAccrualEligibilityService accrualEligibility,
                                 AuthService auth, EmployeeImportProperties properties,
                                 MultipartProperties multipartProperties, EmployeeImportFiles files,
                                 JdbcTemplate jdbc, Clock clock, PlatformTransactionManager transactionManager) {
        this.parser = parser;
        this.validator = validator;
        this.imports = imports;
        this.employees = employees;
        this.departments = departments;
        this.accessPolicy = accessPolicy;
        this.employment = employment;
        this.accrualEligibility = accrualEligibility;
        this.auth = auth;
        this.properties = properties;
        this.multipartProperties = multipartProperties;
        this.files = files;
        this.jdbc = jdbc;
        this.clock = clock;
        this.previewTransaction = new TransactionTemplate(transactionManager);
        this.previewTransaction.setTimeout(MAX_PREVIEW_TRANSACTION_SECONDS);
        this.commitTransaction = new TransactionTemplate(transactionManager);
        this.commitTransaction.setTimeout(MAX_COMMIT_TRANSACTION_SECONDS);
        this.outcomeTransaction = new TransactionTemplate(transactionManager);
        this.outcomeTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public ImportLimits limits(UUID companyId, CurrentUser user) {
        accessPolicy.requireCompanyStaff(user, companyId);
        long effectiveFileLimit = properties.getMaxFileBytes();
        long multipartFileLimit = multipartProperties.getMaxFileSize().toBytes();
        long multipartRequestLimit = multipartProperties.getMaxRequestSize().toBytes();
        if (multipartFileLimit > 0) effectiveFileLimit = Math.min(effectiveFileLimit, multipartFileLimit);
        if (multipartRequestLimit > 0) {
            long overhead = Math.min(MULTIPART_OVERHEAD_ALLOWANCE_BYTES,
                    Math.max(1024, multipartRequestLimit / 16));
            effectiveFileLimit = Math.min(effectiveFileLimit, Math.max(0, multipartRequestLimit - overhead));
        }
        return new ImportLimits((int) effectiveFileLimit, properties.getMaxRows(),
                List.of(".csv", ".xlsx", ".xls"), ImportField.templateColumns());
    }

    public byte[] template(UUID companyId, CurrentUser user, ImportFileFormat format) {
        accessPolicy.requireCompanyStaff(user, companyId);
        if (format == ImportFileFormat.XLS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Templates are available as CSV or XLSX");
        }
        List<String> departmentNames = departments.findAllByCompanyId(companyId).stream()
                .filter(d -> d.getStatus() == DepartmentStatus.ACTIVE)
                .map(Department::getDepartmentName)
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
        return files.template(format, departmentNames);
    }

    public ImportView preview(UUID companyId, CurrentUser user, String fileName, byte[] content) {
        accessPolicy.requireCompanyStaff(user, companyId);
        String safeName = sanitizeFileName(fileName);
        ParsedImportFile parsed = parser.parse(safeName, content);
        String digest = sha256(content);
        Instant now = clock.instant();
        ImportRecord record = previewTransaction.execute(status -> {
            EmployeeImportValidator.Result result = validator.validate(companyId, parsed.rows(), false);
            ImportRecord staged = new ImportRecord(UUID.randomUUID(), companyId, user.getId(), user.getRole(),
                    user.getUsername(), safeName, parsed.format(), digest, ImportStatus.PENDING_CONFIRMATION,
                    null, false, result.summary(), parsed.ignoredColumns(), result.rows(), null, now,
                    now.plus(properties.getStagingTtl()), null, null);
            imports.insert(staged);
            return staged;
        });
        log.info("Employee import {} staged for company {} by {} ({} rows, {} valid)", record.id(), companyId,
                user.getId(), record.summary().totalRows(), record.summary().validRows());
        return view(record, true);
    }

    public ImportView get(UUID companyId, CurrentUser user, UUID importId) {
        accessPolicy.requireCompanyStaff(user, companyId);
        ImportRecord record = imports.find(importId, companyId, true).orElseThrow(this::notFound);
        return view(record, true);
    }

    public PageResponse<ImportView> history(UUID companyId, CurrentUser user, int page) {
        accessPolicy.requireCompanyStaff(user, companyId);
        if (page < 0) throw new ApiException(HttpStatus.BAD_REQUEST, "Page must be non-negative");
        int size = properties.getHistoryPageSize();
        long total = imports.count(companyId);
        List<ImportView> content = imports.history(companyId, page * size, size).stream()
                .map(record -> view(record, false)).toList();
        int totalPages = (int) Math.ceil(total / (double) size);
        return new PageResponse<>(content, page, size, total, totalPages, page == 0,
                page >= Math.max(totalPages, 1) - 1);
    }

    public byte[] errorReport(UUID companyId, CurrentUser user, UUID importId) {
        accessPolicy.requireCompanyStaff(user, companyId);
        ImportRecord record = imports.find(importId, companyId, true).orElseThrow(this::notFound);
        if (record.rows() == null) {
            throw new ApiException(HttpStatus.GONE, "Row details for this import are no longer available");
        }
        return files.errorReport(record.rows());
    }

    public ImportView confirm(UUID companyId, CurrentUser user, UUID importId, ConfirmRequest request) {
        accessPolicy.requireCompanyStaff(user, companyId);
        ImportMode mode = request.modeOrDefault();
        boolean provisionAccounts = request.provisionAccountsOrDefault();
        try {
            ImportRecord outcome = commitTransaction.execute(status ->
                    commit(companyId, user, importId, mode, provisionAccounts));
            return view(outcome, true);
        } catch (CommitRejected rejected) {
            boolean recorded = recordOutcome(companyId, importId, rejected.status, rejected.reason);
            ImportRecord current = imports.find(importId, companyId, true).orElseThrow(this::notFound);
            if (!recorded && current.status() == ImportStatus.COMPLETED) {
                return view(current, true);
            }
            if (rejected.http != null) throw new ApiException(rejected.http, rejected.reason);
            return view(current, true);
        } catch (ApiException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            if (isIntegrityViolation(exception)) {
                // Another writer created a conflicting employee/account between re-validation and commit.
                recordOutcome(companyId, importId, ImportStatus.REJECTED,
                        "Conflicting records were created concurrently; upload the file again to re-validate");
                return view(imports.find(importId, companyId, true).orElseThrow(this::notFound), true);
            }
            log.error("Employee import {} failed for company {}", importId, companyId, exception);
            boolean recorded = recordOutcome(companyId, importId, ImportStatus.FAILED,
                    "The import could not be completed");
            if (!recorded) {
                ImportRecord current = imports.find(importId, companyId, true).orElseThrow(this::notFound);
                if (current.status() == ImportStatus.COMPLETED) return view(current, true);
            }
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "The import could not be completed");
        }
    }

    private ImportRecord commit(UUID companyId, CurrentUser user, UUID importId, ImportMode mode,
                                boolean provisionAccounts) {
        ImportRecord record = imports.lock(importId, companyId).orElseThrow(this::notFound);
        Instant now = clock.instant();
        if (record.status() == ImportStatus.COMPLETED) {
            return record; // idempotent: a repeated confirmation returns the original outcome
        }
        if (record.status() != ImportStatus.PENDING_CONFIRMATION) {
            throw new ApiException(HttpStatus.CONFLICT, "This import is " + record.status().name().toLowerCase()
                    .replace('_', ' ') + " and cannot be confirmed");
        }
        if (record.expiresAt().isBefore(now) || record.rows() == null) {
            throw new CommitRejected(ImportStatus.EXPIRED, "This import preview has expired; upload the file again",
                    HttpStatus.CONFLICT);
        }
        // Serialize confirmations per tenant so two imports cannot interleave their duplicate checks.
        jdbc.queryForList("select pg_advisory_xact_lock(?, ?)", ADVISORY_LOCK_NAMESPACE, companyId.hashCode());
        imports.markConfirming(importId, companyId, mode, provisionAccounts, now);

        List<ParsedRow> staged = record.rows().stream()
                .map(row -> new ParsedRow(row.rowNumber(), toFields(row.values()), List.of()))
                .toList();
        EmployeeImportValidator.Result revalidated = validator.validate(companyId, staged, provisionAccounts);
        boolean blocked = mode == ImportMode.ALL_OR_NOTHING ? !revalidated.allValid()
                : revalidated.resolved().isEmpty();
        if (blocked) {
            String reason = mode == ImportMode.ALL_OR_NOTHING
                    ? "Validation failed for " + (revalidated.summary().invalidRows()
                            + revalidated.summary().duplicateRows()) + " row(s); nothing was imported"
                    : "No rows were valid at confirmation time; nothing was imported";
            ImportSummary summary = withOutcome(revalidated.summary(), 0, revalidated.summary().totalRows(), null);
            List<ImportRow> rows = revalidated.rows().stream()
                    .map(row -> row.status() == RowStatus.VALID ? row.withStatus(RowStatus.SKIPPED) : row)
                    .toList();
            imports.complete(importId, companyId, ImportStatus.REJECTED, summary, rows, reason, now);
            return imports.find(importId, companyId, true).orElseThrow(this::notFound);
        }

        Map<Integer, Employee> created = createEmployees(companyId, user, importId, revalidated.resolved());
        int provisioned = 0;
        if (provisionAccounts) {
            for (Employee employee : created.values()) {
                try {
                    // Reuses the audited provisioning flow (activation token via the transactional outbox).
                    // The response may carry a development-only token; it is intentionally discarded here.
                    auth.createEmployeeAccount(companyId, user, new CreateEmployeeAccountRequest(employee.getId()));
                } catch (ApiException exception) {
                    throw new CommitRejected(ImportStatus.REJECTED, "Account provisioning failed for "
                            + employee.getEmployeeCode() + ": " + exception.getMessage() + "; nothing was imported",
                            null);
                }
                provisioned++;
            }
        }
        List<ImportRow> rows = new ArrayList<>(revalidated.rows().size());
        int skipped = 0;
        for (ImportRow row : revalidated.rows()) {
            Employee employee = created.get(row.rowNumber());
            if (employee != null) {
                rows.add(row.withEmployee(employee.getId()));
            } else {
                skipped++;
                rows.add(row.status() == RowStatus.VALID ? row.withStatus(RowStatus.SKIPPED) : row);
            }
        }
        ImportSummary summary = withOutcome(revalidated.summary(), created.size(), skipped,
                provisionAccounts ? provisioned : null);
        imports.complete(importId, companyId, ImportStatus.COMPLETED, summary, rows, null, now);
        log.info("Employee import {} completed for company {}: {} created, {} skipped, {} accounts", importId,
                companyId, created.size(), skipped, provisioned);
        return imports.find(importId, companyId, true).orElseThrow(this::notFound);
    }

    /** Thrown inside the commit transaction to roll it back while still recording a terminal outcome. */
    private static final class CommitRejected extends RuntimeException {
        final ImportStatus status;
        final String reason;
        final HttpStatus http;

        CommitRejected(ImportStatus status, String reason, HttpStatus http) {
            super(reason, null, false, false);
            this.status = status;
            this.reason = reason;
            this.http = http;
        }
    }

    private static boolean isIntegrityViolation(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof DataIntegrityViolationException) return true;
            if (cause instanceof java.sql.SQLException sql && sql.getSQLState() != null
                    && sql.getSQLState().startsWith("23")) return true;
            if (cause.getCause() == cause) break;
        }
        return false;
    }

    /** Inserts valid rows in dependency order so in-file managers receive their identifiers first. */
    private Map<Integer, Employee> createEmployees(UUID companyId, CurrentUser user, UUID importId,
                                                   Map<Integer, ResolvedRow> resolved) {
        Map<Integer, Integer> remaining = new HashMap<>();
        Map<Integer, List<Integer>> dependents = new HashMap<>();
        Deque<Integer> ready = new ArrayDeque<>();
        for (ResolvedRow row : resolved.values()) {
            int rowNumber = row.source().rowNumber();
            Integer managerRow = row.managerRowNumber();
            if (managerRow != null && resolved.containsKey(managerRow)) {
                remaining.put(rowNumber, 1);
                dependents.computeIfAbsent(managerRow, k -> new ArrayList<>()).add(rowNumber);
            } else {
                ready.add(rowNumber);
            }
        }
        Map<Integer, Employee> created = new LinkedHashMap<>();
        List<Employee> batch = new ArrayList<>();
        while (!ready.isEmpty()) {
            int rowNumber = ready.poll();
            ResolvedRow row = resolved.get(rowNumber);
            EmployeeRequest request = row.request();
            UUID managerId = row.existingManagerId();
            if (row.managerRowNumber() != null && created.containsKey(row.managerRowNumber())) {
                managerId = created.get(row.managerRowNumber()).getId();
            }
            Employee employee = new Employee(companyId, request.employeeCode(), request.firstName(),
                    request.lastName(), request.email(), request.phone(), row.departmentId(), managerId,
                    request.designation(), request.joiningDate());
            created.put(rowNumber, employee);
            batch.add(employee);
            for (Integer dependent : dependents.getOrDefault(rowNumber, List.of())) {
                if (remaining.merge(dependent, -1, Integer::sum) == 0) ready.add(dependent);
            }
        }
        if (created.size() != resolved.size()) {
            throw new IllegalStateException("Manager dependency graph could not be ordered");
        }
        employees.saveAllAndFlush(batch);
        for (Employee employee : batch) {
            employment.registerHire(employee, user.getId(),
                    "Employee created through bulk import " + importId);
            accrualEligibility.registerBulkImport(employee, user.getId());
        }
        return created;
    }

    private boolean recordOutcome(UUID companyId, UUID importId, ImportStatus status, String reason) {
        try {
            Integer updated = outcomeTransaction.execute(tx ->
                    imports.fail(importId, companyId, status, reason, clock.instant()));
            return updated != null && updated > 0;
        } catch (RuntimeException exception) {
            log.error("Unable to record outcome {} for employee import {}", status, importId, exception);
            return false;
        }
    }

    private ImportView view(ImportRecord record, boolean includeRows) {
        ImportStatus status = record.status();
        if (status == ImportStatus.PENDING_CONFIRMATION && record.expiresAt().isBefore(clock.instant())) {
            status = ImportStatus.EXPIRED;
        }
        return new ImportView(record.id(), record.fileName(), record.format(), status, record.mode(),
                record.provisionAccounts(), record.actorId(), record.actorEmail(), record.createdAt(),
                record.expiresAt(), record.completedAt(), record.failureReason(), record.summary(),
                record.ignoredColumns(), includeRows ? record.rows() : null);
    }

    private static ImportSummary withOutcome(ImportSummary summary, int created, int skipped, Integer accounts) {
        return new ImportSummary(summary.totalRows(), summary.validRows(), summary.invalidRows(),
                summary.duplicateRows(), created, skipped, accounts);
    }

    private static Map<ImportField, String> toFields(Map<String, String> values) {
        Map<ImportField, String> fields = new java.util.EnumMap<>(ImportField.class);
        for (ImportField field : ImportField.values()) {
            fields.put(field, values.getOrDefault(field.key, ""));
        }
        return fields;
    }

    private ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "Import not found");
    }

    static String sanitizeFileName(String fileName) {
        String name = fileName == null ? "" : fileName.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).strip();
        StringBuilder safe = new StringBuilder();
        for (char c : name.toCharArray()) {
            if (Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_' || c == ' ') safe.append(c);
            if (safe.length() >= 120) break;
        }
        String result = safe.toString().strip();
        return result.isEmpty() ? "import" : result;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
