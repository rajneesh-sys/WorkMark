package com.workmark.employee.importing;

import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.department.entity.Department;
import com.workmark.department.repository.DepartmentRepository;
import com.workmark.employee.dto.EmployeeImportDtos.ImportRow;
import com.workmark.employee.dto.EmployeeImportDtos.ImportSummary;
import com.workmark.employee.dto.EmployeeImportDtos.RowError;
import com.workmark.employee.dto.EmployeeImportDtos.RowStatus;
import com.workmark.employee.dto.EmployeeRequest;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.importing.ParsedImportFile.ParsedRow;
import com.workmark.employee.repository.EmployeeRepository;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Component;

import java.lang.annotation.Annotation;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Validates staged rows against the same {@link EmployeeRequest} constraints and reference rules used by
 * single-employee creation, plus file-level rules (in-file duplicates, in-file manager references, cycles).
 * All look-ups are tenant-scoped; nothing outside {@code companyId} can be referenced.
 */
@Component
public class EmployeeImportValidator {
    static final String REQUIRED = "REQUIRED";
    static final String TOO_LONG = "TOO_LONG";
    static final String INVALID_EMAIL = "INVALID_EMAIL";
    static final String INVALID_DATE = "INVALID_DATE";
    static final String UNSAFE_VALUE = "UNSAFE_VALUE";
    static final String EXAMPLE_ROW = "EXAMPLE_ROW";
    static final String DEPARTMENT_NOT_FOUND = "DEPARTMENT_NOT_FOUND";
    static final String MANAGER_NOT_FOUND = "MANAGER_NOT_FOUND";
    static final String SELF_MANAGER = "SELF_MANAGER";
    static final String MANAGER_CYCLE = "MANAGER_CYCLE";
    static final String MANAGER_ROW_INVALID = "MANAGER_ROW_INVALID";
    static final String DUPLICATE_IN_FILE = "DUPLICATE_IN_FILE";
    static final String DUPLICATE_EXISTING = "DUPLICATE_EXISTING";
    static final String ACCOUNT_EMAIL_IN_USE = "ACCOUNT_EMAIL_IN_USE";
    private static final int LOOKUP_CHUNK = 500;
    private static final DateTimeFormatter SLASH_DATE = DateTimeFormatter.ofPattern("uuuu/MM/dd")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter MONTH_NAME_DATE = new DateTimeFormatterBuilder()
            .parseCaseInsensitive().appendPattern("d-MMM-uuuu").toFormatter(Locale.ENGLISH)
            .withResolverStyle(ResolverStyle.STRICT);

    private final EmployeeRepository employees;
    private final DepartmentRepository departments;
    private final UserAccountRepository users;
    private final Validator validator;

    public EmployeeImportValidator(EmployeeRepository employees, DepartmentRepository departments,
                                   UserAccountRepository users, Validator validator) {
        this.employees = employees;
        this.departments = departments;
        this.users = users;
        this.validator = validator;
    }

    /** A row that passed validation together with the tenant-scoped references it resolved to. */
    public record ResolvedRow(ParsedRow source, EmployeeRequest request, UUID departmentId,
                              UUID existingManagerId, Integer managerRowNumber) {}

    public record Result(List<ImportRow> rows, ImportSummary summary, Map<Integer, ResolvedRow> resolved) {
        public boolean allValid() {
            return summary.invalidRows() == 0 && summary.duplicateRows() == 0;
        }
    }

    public Result validate(UUID companyId, List<ParsedRow> rows, boolean provisionAccounts) {
        Map<Integer, List<RowError>> errors = new LinkedHashMap<>();
        Map<Integer, List<RowError>> warnings = new LinkedHashMap<>();
        Map<Integer, Map<ImportField, String>> normalized = new LinkedHashMap<>();
        Map<Integer, LocalDate> dates = new HashMap<>();
        Map<Integer, UUID> departmentIds = new HashMap<>();
        Map<Integer, EmployeeRequest> requests = new HashMap<>();

        Map<String, Department> departmentByName = departments.findAllByCompanyId(companyId).stream()
                .collect(Collectors.toMap(d -> lower(d.getDepartmentName()), d -> d, (a, b) -> a));

        for (ParsedRow row : rows) {
            Map<ImportField, String> values = new EnumMap<>(ImportField.class);
            for (ImportField field : ImportField.values()) {
                String value = row.values().getOrDefault(field, "");
                values.put(field, field == ImportField.EMAIL ? value.toLowerCase(Locale.ROOT) : value);
            }
            normalized.put(row.rowNumber(), values);
            List<RowError> rowErrors = new ArrayList<>(row.parseErrors());
            Set<String> failedFields = rowErrors.stream().map(RowError::field).filter(f -> f != null)
                    .collect(Collectors.toCollection(HashSet::new));

            LocalDate joiningDate = null;
            String dateText = values.get(ImportField.JOINING_DATE);
            if (!dateText.isEmpty() && !failedFields.contains(ImportField.JOINING_DATE.key)) {
                joiningDate = parseDate(dateText);
                if (joiningDate == null) {
                    rowErrors.add(new RowError(ImportField.JOINING_DATE.key, INVALID_DATE,
                            "Joining Date must use the format YYYY-MM-DD"));
                    failedFields.add(ImportField.JOINING_DATE.key);
                }
            }
            EmployeeRequest request = new EmployeeRequest(blankToNull(values.get(ImportField.EMPLOYEE_CODE)),
                    blankToNull(values.get(ImportField.FIRST_NAME)), blankToNull(values.get(ImportField.LAST_NAME)),
                    blankToNull(values.get(ImportField.EMAIL)), blankToNull(values.get(ImportField.PHONE)),
                    null, null, blankToNull(values.get(ImportField.DESIGNATION)), joiningDate);
            requests.put(row.rowNumber(), request);
            for (ConstraintViolation<EmployeeRequest> violation : validator.validate(request)) {
                ImportField field = fieldFor(violation.getPropertyPath().toString());
                if (field == null || failedFields.contains(field.key)) continue;
                rowErrors.add(describe(field, violation));
                failedFields.add(field.key);
            }
            for (ImportField field : ImportField.values()) {
                String value = values.get(field);
                if (!value.isEmpty() && !failedFields.contains(field.key) && startsWithFormulaCharacter(field, value)) {
                    rowErrors.add(new RowError(field.key, UNSAFE_VALUE,
                            field.header + " must not start with =, +, - or @"));
                    failedFields.add(field.key);
                }
            }
            String code = values.get(ImportField.EMPLOYEE_CODE);
            if (code.toUpperCase(Locale.ROOT).startsWith("EXAMPLE-")) {
                rowErrors.add(new RowError(ImportField.EMPLOYEE_CODE.key, EXAMPLE_ROW,
                        "Remove the example row from the template before importing"));
            }
            String departmentName = values.get(ImportField.DEPARTMENT);
            if (!departmentName.isEmpty()) {
                Department department = departmentByName.get(lower(departmentName));
                if (department == null) {
                    rowErrors.add(new RowError(ImportField.DEPARTMENT.key, DEPARTMENT_NOT_FOUND,
                            "Department \"" + departmentName + "\" does not exist in this company"));
                } else {
                    departmentIds.put(row.rowNumber(), department.getId());
                }
            }
            if (joiningDate != null) dates.put(row.rowNumber(), joiningDate);
            errors.put(row.rowNumber(), rowErrors);
            warnings.put(row.rowNumber(), new ArrayList<>());
        }

        detectInFileDuplicates(rows, normalized, errors, ImportField.EMPLOYEE_CODE, "Employee Code");
        detectInFileDuplicates(rows, normalized, errors, ImportField.EMAIL, "Email");

        Set<String> codesToLookUp = new LinkedHashSet<>();
        Set<String> emailsToLookUp = new LinkedHashSet<>();
        for (Map<ImportField, String> values : normalized.values()) {
            addLower(codesToLookUp, values.get(ImportField.EMPLOYEE_CODE));
            addLower(codesToLookUp, values.get(ImportField.MANAGER_EMPLOYEE_CODE));
            addLower(emailsToLookUp, values.get(ImportField.EMAIL));
        }
        Map<String, Employee> existingByCode = new HashMap<>();
        for (List<String> chunk : chunks(codesToLookUp)) {
            for (Employee employee : employees.findAllByCompanyIdAndEmployeeCodeLowerIn(companyId, chunk)) {
                existingByCode.put(lower(employee.getEmployeeCode()), employee);
            }
        }
        Set<String> existingEmails = new HashSet<>();
        for (List<String> chunk : chunks(emailsToLookUp)) {
            for (Employee employee : employees.findAllByCompanyIdAndEmailLowerIn(companyId, chunk)) {
                existingEmails.add(lower(employee.getEmail()));
            }
        }
        Set<String> accountEmails = new HashSet<>();
        for (List<String> chunk : chunks(emailsToLookUp)) {
            users.findExistingEmailsLower(chunk).forEach(email -> accountEmails.add(lower(email)));
        }

        Map<String, Integer> fileRowByCode = new HashMap<>();
        for (ParsedRow row : rows) {
            String code = lower(normalized.get(row.rowNumber()).get(ImportField.EMPLOYEE_CODE));
            if (!code.isEmpty()) fileRowByCode.putIfAbsent(code, row.rowNumber());
        }

        Map<Integer, UUID> existingManagers = new HashMap<>();
        Map<Integer, Integer> managerRows = new HashMap<>();
        for (ParsedRow row : rows) {
            Map<ImportField, String> values = normalized.get(row.rowNumber());
            List<RowError> rowErrors = errors.get(row.rowNumber());
            String code = lower(values.get(ImportField.EMPLOYEE_CODE));
            String email = values.get(ImportField.EMAIL);
            if (!code.isEmpty() && existingByCode.containsKey(code)) {
                rowErrors.add(new RowError(ImportField.EMPLOYEE_CODE.key, DUPLICATE_EXISTING,
                        "Employee Code \"" + values.get(ImportField.EMPLOYEE_CODE) + "\" already exists in this company"));
            }
            if (!email.isEmpty() && existingEmails.contains(email)) {
                rowErrors.add(new RowError(ImportField.EMAIL.key, DUPLICATE_EXISTING,
                        "Email \"" + email + "\" already belongs to an employee in this company"));
            }
            if (!email.isEmpty() && accountEmails.contains(email)) {
                RowError notice = new RowError(ImportField.EMAIL.key, ACCOUNT_EMAIL_IN_USE,
                        "A login account already uses \"" + email + "\"; an account cannot be provisioned for this row");
                (provisionAccounts ? rowErrors : warnings.get(row.rowNumber())).add(notice);
            }
            String managerCode = lower(values.get(ImportField.MANAGER_EMPLOYEE_CODE));
            if (managerCode.isEmpty()) continue;
            if (managerCode.equals(code)) {
                rowErrors.add(new RowError(ImportField.MANAGER_EMPLOYEE_CODE.key, SELF_MANAGER,
                        "An employee cannot be their own manager"));
            } else if (existingByCode.containsKey(managerCode)) {
                existingManagers.put(row.rowNumber(), existingByCode.get(managerCode).getId());
            } else if (fileRowByCode.containsKey(managerCode)) {
                managerRows.put(row.rowNumber(), fileRowByCode.get(managerCode));
            } else {
                rowErrors.add(new RowError(ImportField.MANAGER_EMPLOYEE_CODE.key, MANAGER_NOT_FOUND,
                        "Manager Employee Code \"" + values.get(ImportField.MANAGER_EMPLOYEE_CODE)
                                + "\" was not found in this company or in this file"));
            }
        }

        detectCycles(managerRows, normalized, errors);
        cascadeInvalidManagers(managerRows, normalized, errors);

        List<ImportRow> result = new ArrayList<>(rows.size());
        Map<Integer, ResolvedRow> resolved = new LinkedHashMap<>();
        int valid = 0;
        int invalid = 0;
        int duplicate = 0;
        for (ParsedRow row : rows) {
            List<RowError> rowErrors = errors.get(row.rowNumber());
            RowStatus status = statusFor(rowErrors);
            switch (status) {
                case VALID -> {
                    valid++;
                    resolved.put(row.rowNumber(), new ResolvedRow(row, requests.get(row.rowNumber()),
                            departmentIds.get(row.rowNumber()), existingManagers.get(row.rowNumber()),
                            managerRows.get(row.rowNumber())));
                }
                case DUPLICATE -> duplicate++;
                default -> invalid++;
            }
            Map<String, String> values = new LinkedHashMap<>();
            normalized.get(row.rowNumber()).forEach((field, value) -> values.put(field.key, value));
            result.add(new ImportRow(row.rowNumber(), status, values, List.copyOf(rowErrors),
                    List.copyOf(warnings.get(row.rowNumber())), null));
        }
        return new Result(result, new ImportSummary(rows.size(), valid, invalid, duplicate, null, null, null),
                resolved);
    }

    private void detectInFileDuplicates(List<ParsedRow> rows, Map<Integer, Map<ImportField, String>> normalized,
                                        Map<Integer, List<RowError>> errors, ImportField field, String label) {
        Map<String, List<Integer>> occurrences = new LinkedHashMap<>();
        for (ParsedRow row : rows) {
            String value = lower(normalized.get(row.rowNumber()).get(field));
            if (!value.isEmpty()) occurrences.computeIfAbsent(value, k -> new ArrayList<>()).add(row.rowNumber());
        }
        for (List<Integer> rowNumbers : occurrences.values()) {
            if (rowNumbers.size() < 2) continue;
            for (Integer rowNumber : rowNumbers) {
                String others = rowNumbers.stream().filter(n -> !n.equals(rowNumber)).map(String::valueOf)
                        .collect(Collectors.joining(", "));
                errors.get(rowNumber).add(new RowError(field.key, DUPLICATE_IN_FILE,
                        label + " is repeated in this file (also on row " + others + ")"));
            }
        }
    }

    private void detectCycles(Map<Integer, Integer> managerRows, Map<Integer, Map<ImportField, String>> normalized,
                              Map<Integer, List<RowError>> errors) {
        Set<Integer> done = new HashSet<>();
        Set<Integer> flagged = new HashSet<>();
        for (Integer start : managerRows.keySet()) {
            if (done.contains(start)) continue;
            List<Integer> path = new ArrayList<>();
            Set<Integer> onPath = new HashSet<>();
            Integer current = start;
            while (current != null && !done.contains(current) && onPath.add(current)) {
                path.add(current);
                current = managerRows.get(current);
            }
            if (current != null && onPath.contains(current)) {
                List<Integer> cycle = path.subList(path.indexOf(current), path.size());
                String chain = cycle.stream()
                        .map(n -> normalized.get(n).get(ImportField.EMPLOYEE_CODE))
                        .collect(Collectors.joining(" -> ")) + " -> " + normalized.get(current).get(ImportField.EMPLOYEE_CODE);
                for (Integer member : cycle) {
                    if (flagged.add(member)) {
                        errors.get(member).add(new RowError(ImportField.MANAGER_EMPLOYEE_CODE.key, MANAGER_CYCLE,
                                "Circular reporting relationship: " + chain));
                    }
                }
            }
            done.addAll(path);
        }
    }

    /** A row cannot be imported while the in-file row it reports to is itself rejected. */
    private void cascadeInvalidManagers(Map<Integer, Integer> managerRows,
                                        Map<Integer, Map<ImportField, String>> normalized,
                                        Map<Integer, List<RowError>> errors) {
        boolean changed = true;
        int guard = 0;
        while (changed && guard++ <= managerRows.size()) {
            changed = false;
            for (Map.Entry<Integer, Integer> entry : managerRows.entrySet()) {
                int rowNumber = entry.getKey();
                int managerRow = entry.getValue();
                List<RowError> rowErrors = errors.get(rowNumber);
                boolean alreadyCascaded = rowErrors.stream().anyMatch(e -> MANAGER_ROW_INVALID.equals(e.code()));
                if (!alreadyCascaded && !errors.get(managerRow).isEmpty()
                        && rowErrors.stream().noneMatch(e -> MANAGER_CYCLE.equals(e.code()))) {
                    rowErrors.add(new RowError(ImportField.MANAGER_EMPLOYEE_CODE.key, MANAGER_ROW_INVALID,
                            "Manager \"" + normalized.get(managerRow).get(ImportField.EMPLOYEE_CODE)
                                    + "\" (row " + managerRow + ") cannot be imported, so this row is blocked"));
                    changed = true;
                }
            }
        }
    }

    static RowStatus statusFor(List<RowError> rowErrors) {
        if (rowErrors.isEmpty()) return RowStatus.VALID;
        boolean duplicate = rowErrors.stream()
                .anyMatch(e -> DUPLICATE_IN_FILE.equals(e.code()) || DUPLICATE_EXISTING.equals(e.code()));
        return duplicate ? RowStatus.DUPLICATE : RowStatus.INVALID;
    }

    static LocalDate parseDate(String text) {
        String candidate = text.trim();
        int separator = Math.max(candidate.indexOf('T'), candidate.indexOf(' '));
        if (separator > 0 && candidate.length() > 10 && Character.isDigit(candidate.charAt(0))) {
            candidate = candidate.substring(0, separator);
        }
        for (DateTimeFormatter formatter : List.of(DateTimeFormatter.ISO_LOCAL_DATE, SLASH_DATE, MONTH_NAME_DATE)) {
            try {
                return LocalDate.parse(candidate, formatter);
            } catch (DateTimeParseException ignored) {
                // try the next accepted format
            }
        }
        return null;
    }

    private RowError describe(ImportField field, ConstraintViolation<EmployeeRequest> violation) {
        Class<? extends Annotation> type = violation.getConstraintDescriptor().getAnnotation().annotationType();
        if (type == NotBlank.class || type == NotNull.class) {
            return new RowError(field.key, REQUIRED, field.header + " is required");
        }
        if (type == Size.class) {
            Object max = violation.getConstraintDescriptor().getAttributes().get("max");
            return new RowError(field.key, TOO_LONG, field.header + " must be at most " + max + " characters");
        }
        if (type == Email.class) {
            return new RowError(field.key, INVALID_EMAIL, field.header + " must be a valid email address");
        }
        return new RowError(field.key, "INVALID", field.header + " is invalid");
    }

    private static ImportField fieldFor(String property) {
        for (ImportField field : ImportField.values()) {
            if (field.key.equals(property)) return field;
        }
        return null;
    }

    private static boolean startsWithFormulaCharacter(ImportField field, String value) {
        char first = value.charAt(0);
        if (field == ImportField.PHONE) return first == '=' || first == '@';
        return first == '=' || first == '+' || first == '-' || first == '@';
    }

    private static String blankToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static String lower(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static void addLower(Set<String> target, String value) {
        String lowered = lower(value);
        if (!lowered.isEmpty()) target.add(lowered);
    }

    private static List<List<String>> chunks(Collection<String> values) {
        List<String> list = new ArrayList<>(values);
        List<List<String>> chunks = new ArrayList<>();
        for (int i = 0; i < list.size(); i += LOOKUP_CHUNK) {
            chunks.add(list.subList(i, Math.min(list.size(), i + LOOKUP_CHUNK)));
        }
        return chunks;
    }
}
