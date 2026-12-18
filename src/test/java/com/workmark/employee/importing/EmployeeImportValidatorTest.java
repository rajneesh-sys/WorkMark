package com.workmark.employee.importing;

import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.department.entity.Department;
import com.workmark.department.repository.DepartmentRepository;
import com.workmark.employee.dto.EmployeeImportDtos.ImportRow;
import com.workmark.employee.dto.EmployeeImportDtos.RowError;
import com.workmark.employee.dto.EmployeeImportDtos.RowStatus;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.importing.ParsedImportFile.ParsedRow;
import com.workmark.employee.repository.EmployeeRepository;
import jakarta.validation.Validation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EmployeeImportValidatorTest {
    @Mock EmployeeRepository employees;
    @Mock DepartmentRepository departments;
    @Mock UserAccountRepository users;

    private final UUID companyId = UUID.randomUUID();
    private final UUID otherCompany = UUID.randomUUID();
    private EmployeeImportValidator validator;
    private final List<Employee> existing = new ArrayList<>();
    private final List<Department> companyDepartments = new ArrayList<>();
    private final List<String> accountEmails = new ArrayList<>();

    @BeforeEach
    void setUp() {
        validator = new EmployeeImportValidator(employees, departments, users,
                Validation.buildDefaultValidatorFactory().getValidator());
        when(departments.findAllByCompanyId(companyId)).thenReturn(companyDepartments);
        when(employees.findAllByCompanyIdAndEmployeeCodeLowerIn(eq(companyId), any()))
                .thenAnswer(invocation -> existing.stream()
                        .filter(e -> e.getCompanyId().equals(companyId))
                        .filter(e -> ((Collection<?>) invocation.getArgument(1))
                                .contains(e.getEmployeeCode().toLowerCase(Locale.ROOT)))
                        .toList());
        when(employees.findAllByCompanyIdAndEmailLowerIn(eq(companyId), any()))
                .thenAnswer(invocation -> existing.stream()
                        .filter(e -> e.getCompanyId().equals(companyId))
                        .filter(e -> ((Collection<?>) invocation.getArgument(1)).contains(e.getEmail()))
                        .toList());
        when(users.findExistingEmailsLower(any())).thenAnswer(invocation -> accountEmails.stream()
                .filter(e -> ((Collection<?>) invocation.getArgument(0)).contains(e)).toList());
    }

    @Test
    void acceptsValidRowsAndResolvesReferences() {
        Department engineering = new Department(companyId, "Engineering", null);
        companyDepartments.add(engineering);
        Employee boss = employee(companyId, "WM-0", "boss@example.com");
        existing.add(boss);

        var result = validator.validate(companyId, List.of(
                row(2, "WM-1", "Asha", "Verma", "ASHA@Example.com", "", "engineering", "Engineer", "WM-0", "2025-01-15"),
                row(3, "WM-2", "Ravi", "Rao", "ravi@example.com", "+91 1", "", "", "wm-1", "15-Jan-2025")), false);

        assertTrue(result.allValid());
        assertEquals(2, result.summary().validRows());
        var first = result.resolved().get(2);
        assertEquals(engineering.getId(), first.departmentId());
        assertEquals(boss.getId(), first.existingManagerId());
        assertEquals("asha@example.com", first.request().email());
        assertEquals(LocalDate.of(2025, 1, 15), first.request().joiningDate());
        var second = result.resolved().get(3);
        assertNull(second.existingManagerId());
        assertEquals(2, second.managerRowNumber());
        assertEquals(LocalDate.of(2025, 1, 15), second.request().joiningDate());
    }

    @Test
    void reportsRequiredFormatLengthAndDateProblemsUsingEmployeeRequestRules() {
        var result = validator.validate(companyId, List.of(
                row(2, "", "", "x".repeat(101), "not-an-email", "", "", "", "", "31/12/2025")), false);

        ImportRow row = result.rows().get(0);
        assertEquals(RowStatus.INVALID, row.status());
        assertEquals(new java.util.TreeSet<>(List.of("REQUIRED", "TOO_LONG", "INVALID_EMAIL", "INVALID_DATE")),
                new java.util.TreeSet<>(row.errors().stream().map(RowError::code).toList()));
        assertEquals(2, row.errors().stream().filter(e -> e.code().equals("REQUIRED")).count());
        assertEquals(1, result.summary().invalidRows());
    }

    @Test
    void detectsDuplicatesWithinFileAndAgainstExistingRecords() {
        existing.add(employee(companyId, "WM-9", "taken@example.com"));
        existing.add(employee(otherCompany, "WM-1", "asha@example.com")); // other tenant must be invisible

        var result = validator.validate(companyId, List.of(
                row(2, "WM-1", "Asha", "Verma", "asha@example.com", "", "", "", "", "2025-01-15"),
                row(3, "wm-1", "Dup", "Code", "dup@example.com", "", "", "", "", "2025-01-15"),
                row(4, "WM-9", "Existing", "Code", "new@example.com", "", "", "", "", "2025-01-15"),
                row(5, "WM-5", "Existing", "Email", "TAKEN@example.com", "", "", "", "", "2025-01-15")), false);

        assertEquals(RowStatus.DUPLICATE, result.rows().get(0).status());
        assertEquals(RowStatus.DUPLICATE, result.rows().get(1).status());
        assertEquals("DUPLICATE_IN_FILE", result.rows().get(1).errors().get(0).code());
        assertEquals("DUPLICATE_EXISTING", result.rows().get(2).errors().get(0).code());
        assertEquals("DUPLICATE_EXISTING", result.rows().get(3).errors().get(0).code());
        assertEquals(4, result.summary().duplicateRows());
        assertTrue(result.resolved().isEmpty());
    }

    @Test
    void rejectsUnknownDepartmentsUnknownManagersAndSelfManagement() {
        var result = validator.validate(companyId, List.of(
                row(2, "WM-1", "A", "B", "a@example.com", "", "Finance", "", "WM-404", "2025-01-15"),
                row(3, "WM-2", "A", "B", "b@example.com", "", "", "", "WM-2", "2025-01-15")), false);

        assertEquals(List.of("DEPARTMENT_NOT_FOUND", "MANAGER_NOT_FOUND"),
                result.rows().get(0).errors().stream().map(RowError::code).toList());
        assertEquals("SELF_MANAGER", result.rows().get(1).errors().get(0).code());
    }

    @Test
    void detectsManagerCyclesAndBlocksDependentsOfInvalidRows() {
        var result = validator.validate(companyId, List.of(
                row(2, "WM-1", "A", "B", "a@example.com", "", "", "", "WM-2", "2025-01-15"),
                row(3, "WM-2", "A", "B", "b@example.com", "", "", "", "WM-3", "2025-01-15"),
                row(4, "WM-3", "A", "B", "c@example.com", "", "", "", "WM-1", "2025-01-15"),
                row(5, "WM-4", "A", "B", "d@example.com", "", "", "", "WM-1", "2025-01-15"),
                row(6, "WM-5", "", "B", "e@example.com", "", "", "", "", "2025-01-15"),
                row(7, "WM-6", "A", "B", "f@example.com", "", "", "", "WM-5", "2025-01-15")), false);

        for (int i = 0; i < 3; i++) {
            assertEquals("MANAGER_CYCLE", result.rows().get(i).errors().get(0).code());
            assertTrue(result.rows().get(i).errors().get(0).message().contains("WM-1 -> WM-2 -> WM-3 -> WM-1"));
        }
        assertEquals("MANAGER_ROW_INVALID", result.rows().get(3).errors().get(0).code());
        assertEquals("REQUIRED", result.rows().get(4).errors().get(0).code());
        assertEquals("MANAGER_ROW_INVALID", result.rows().get(5).errors().get(0).code());
        assertEquals(6, result.summary().invalidRows());
    }

    @Test
    void rejectsFormulaLikeValuesAndTemplateExampleRows() {
        var result = validator.validate(companyId, List.of(
                row(2, "EXAMPLE-001", "=cmd|' /C calc'!A0", "B", "a@example.com", "+91 1", "", "@SUM(A1)", "", "2025-01-15")),
                false);

        assertEquals(List.of("UNSAFE_VALUE", "UNSAFE_VALUE", "EXAMPLE_ROW"),
                result.rows().get(0).errors().stream().map(RowError::code).toList());
    }

    @Test
    void accountEmailConflictsAreWarningsUnlessProvisioningIsRequested() {
        accountEmails.add("a@example.com");
        List<ParsedRow> rows = List.of(row(2, "WM-1", "A", "B", "a@example.com", "", "", "", "", "2025-01-15"));

        var preview = validator.validate(companyId, rows, false);
        assertEquals(RowStatus.VALID, preview.rows().get(0).status());
        assertEquals("ACCOUNT_EMAIL_IN_USE", preview.rows().get(0).warnings().get(0).code());

        var provisioning = validator.validate(companyId, rows, true);
        assertEquals(RowStatus.INVALID, provisioning.rows().get(0).status());
        assertEquals("ACCOUNT_EMAIL_IN_USE", provisioning.rows().get(0).errors().get(0).code());
    }

    @Test
    void parsesOnlyUnambiguousDateFormats() {
        assertEquals(LocalDate.of(2025, 3, 4), EmployeeImportValidator.parseDate("2025-03-04"));
        assertEquals(LocalDate.of(2025, 3, 4), EmployeeImportValidator.parseDate("2025/03/04"));
        assertEquals(LocalDate.of(2025, 3, 4), EmployeeImportValidator.parseDate("4-Mar-2025"));
        assertEquals(LocalDate.of(2025, 3, 4), EmployeeImportValidator.parseDate("2025-03-04T00:00:00"));
        assertEquals(LocalDate.of(2025, 3, 4), EmployeeImportValidator.parseDate("2025-03-04 00:00:00"));
        assertNull(EmployeeImportValidator.parseDate("03/04/2025"));
        assertNull(EmployeeImportValidator.parseDate("2025-02-30"));
        assertNull(EmployeeImportValidator.parseDate("yesterday"));
    }

    private static ParsedRow row(int rowNumber, String... values) {
        Map<ImportField, String> map = new EnumMap<>(ImportField.class);
        ImportField[] fields = ImportField.values();
        for (int i = 0; i < fields.length; i++) map.put(fields[i], values[i]);
        return new ParsedRow(rowNumber, map, List.of());
    }

    private static Employee employee(UUID company, String code, String email) {
        return new Employee(company, code, "First", "Last", email, null, null, null, null, LocalDate.of(2024, 1, 1));
    }
}
