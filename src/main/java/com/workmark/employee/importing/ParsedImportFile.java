package com.workmark.employee.importing;

import com.workmark.employee.dto.EmployeeImportDtos.ImportFileFormat;
import com.workmark.employee.dto.EmployeeImportDtos.RowError;

import java.util.List;
import java.util.Map;

/** Output of the format-specific parsers: header mapping outcome plus normalized, untrusted row values. */
public record ParsedImportFile(ImportFileFormat format, List<String> ignoredColumns, List<ParsedRow> rows) {

    public record ParsedRow(int rowNumber, Map<ImportField, String> values, List<RowError> parseErrors) {}
}
