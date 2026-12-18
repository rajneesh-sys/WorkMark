package com.workmark.employee.importing;

import com.workmark.employee.dto.EmployeeImportDtos.TemplateColumn;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Template columns, their accepted header spellings and the field names used in row results. */
public enum ImportField {
    EMPLOYEE_CODE("employeeCode", "Employee Code", true,
            "Unique within the company (max 60 characters). Used to reference managers.",
            "WM-1001", "employee code", "employee id", "emp code", "emp id", "code", "staff id", "staff code"),
    FIRST_NAME("firstName", "First Name", true, "Max 100 characters.", "Asha",
            "first name", "given name", "forename"),
    LAST_NAME("lastName", "Last Name", true, "Max 100 characters.", "Verma",
            "last name", "surname", "family name"),
    EMAIL("email", "Email", true, "Unique within the company; must be a valid address (max 254 characters).",
            "asha.verma@example.com", "email", "e mail", "email address", "work email", "mail"),
    PHONE("phone", "Phone", false, "Optional; max 40 characters.", "+91 98765 43210",
            "phone", "phone number", "mobile", "mobile number", "contact", "contact number", "telephone"),
    DEPARTMENT("department", "Department", false,
            "Optional; must match an existing department name in your company (case-insensitive).",
            "Engineering", "department", "department name", "dept", "dept name"),
    DESIGNATION("designation", "Designation", false, "Optional job title; max 120 characters.",
            "Software Engineer", "designation", "job title", "title", "position"),
    MANAGER_EMPLOYEE_CODE("managerEmployeeCode", "Manager Employee Code", false,
            "Optional; the employee code of an existing employee or of another row in this file.",
            "WM-1000", "manager employee code", "manager code", "manager", "reports to", "reporting manager",
            "manager id", "supervisor", "supervisor code"),
    JOINING_DATE("joiningDate", "Joining Date", true, "Format YYYY-MM-DD (for example 2025-01-15).",
            "2025-01-15", "joining date", "date of joining", "doj", "join date", "start date", "hire date",
            "joined on");

    public final String key;
    public final String header;
    public final boolean required;
    public final String description;
    public final String example;
    private final List<String> aliases;

    ImportField(String key, String header, boolean required, String description, String example,
                String... aliases) {
        this.key = key;
        this.header = header;
        this.required = required;
        this.description = description;
        this.example = example;
        this.aliases = Arrays.stream(aliases).map(ImportField::normalize).toList();
    }

    public static Optional<ImportField> fromHeader(String header) {
        String normalized = normalize(header);
        if (normalized.isEmpty()) return Optional.empty();
        for (ImportField field : values()) {
            if (field.aliases.contains(normalized) || normalize(field.key).equals(normalized)) {
                return Optional.of(field);
            }
        }
        return Optional.empty();
    }

    public static List<String> headers() {
        return Arrays.stream(values()).map(field -> field.header).toList();
    }

    public static List<TemplateColumn> templateColumns() {
        List<TemplateColumn> columns = new ArrayList<>();
        for (ImportField field : values()) {
            columns.add(new TemplateColumn(field.key, field.header, field.required, field.description, field.example));
        }
        return columns;
    }

    public static Map<String, String> exampleRow() {
        Map<String, String> row = new LinkedHashMap<>();
        for (ImportField field : values()) row.put(field.key, field.example);
        return row;
    }

    static String normalize(String header) {
        if (header == null) return "";
        StringBuilder builder = new StringBuilder();
        for (char c : header.toLowerCase(Locale.ROOT).toCharArray()) {
            if (Character.isLetterOrDigit(c)) builder.append(c);
        }
        return builder.toString();
    }
}
