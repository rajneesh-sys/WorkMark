package com.workmark.employee.importing;

import com.workmark.common.exception.ApiFieldException;
import com.workmark.employee.dto.EmployeeImportDtos.ImportFileFormat;
import com.workmark.employee.dto.EmployeeImportDtos.RowError;
import com.workmark.employee.importing.ParsedImportFile.ParsedRow;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Format-agnostic assembly of parsed cells into template rows. Enforces the header contract, column/row/cell
 * limits and discards blank rows so every parser shares identical behaviour.
 */
final class RowCollector {
    static final String TOO_LONG = "VALUE_TOO_LONG";
    static final String FORMULA = "FORMULA_NOT_ALLOWED";
    static final String CELL_ERROR = "CELL_ERROR";

    private final int maxRows;
    private final int maxColumns;
    private final int maxCellLength;
    private final Map<Integer, ImportField> columns = new HashMap<>();
    private final List<String> ignoredColumns = new ArrayList<>();
    private final List<ParsedRow> rows = new ArrayList<>();
    private boolean headerSeen;

    RowCollector(EmployeeImportProperties properties) {
        this.maxRows = properties.getMaxRows();
        this.maxColumns = properties.getMaxColumns();
        this.maxCellLength = properties.getMaxCellLength();
    }

    boolean headerSeen() {
        return headerSeen;
    }

    int maxColumns() {
        return maxColumns;
    }

    void header(List<String> cells) {
        if (headerSeen) throw new IllegalStateException("Header already processed");
        if (cells.size() > maxColumns) {
            throw fileError(HttpStatus.BAD_REQUEST, "The file has more than " + maxColumns + " columns");
        }
        Set<ImportField> seen = new LinkedHashSet<>();
        for (int index = 0; index < cells.size(); index++) {
            String header = cells.get(index) == null ? "" : cells.get(index).trim();
            if (header.isEmpty()) continue;
            var field = ImportField.fromHeader(header);
            if (field.isEmpty()) {
                ignoredColumns.add(header.length() > 60 ? header.substring(0, 60) : header);
                continue;
            }
            if (!seen.add(field.get())) {
                throw fileError(HttpStatus.BAD_REQUEST,
                        "The column \"" + field.get().header + "\" appears more than once");
            }
            columns.put(index, field.get());
        }
        List<String> missing = new ArrayList<>();
        for (ImportField field : ImportField.values()) {
            if (field.required && !seen.contains(field)) missing.add(field.header);
        }
        if (seen.isEmpty()) {
            throw fileError(HttpStatus.BAD_REQUEST,
                    "The first row must contain the template headers (" + String.join(", ", ImportField.headers()) + ")");
        }
        if (!missing.isEmpty()) {
            throw fileError(HttpStatus.BAD_REQUEST, "Missing required columns: " + String.join(", ", missing));
        }
        headerSeen = true;
    }

    /**
     * @param rowNumber 1-based physical row number in the source file
     * @param cells     raw cell text by column index (nulls allowed)
     * @param cellErrors parser-detected problems keyed by column index (formulas, error values)
     */
    void row(int rowNumber, List<String> cells, Map<Integer, RowError> cellErrors) {
        if (!headerSeen) throw new IllegalStateException("Header must be processed first");
        Map<ImportField, String> values = new EnumMap<>(ImportField.class);
        List<RowError> errors = new ArrayList<>();
        boolean blank = true;
        for (Map.Entry<Integer, ImportField> column : columns.entrySet()) {
            int index = column.getKey();
            ImportField field = column.getValue();
            RowError cellError = cellErrors.get(index);
            if (cellError != null) {
                errors.add(new RowError(field.key, cellError.code(), cellError.message()));
                blank = false;
                values.put(field, "");
                continue;
            }
            String value = index < cells.size() && cells.get(index) != null ? clean(cells.get(index)) : "";
            if (!value.isEmpty()) blank = false;
            if (value.length() > maxCellLength) {
                errors.add(new RowError(field.key, TOO_LONG,
                        field.header + " exceeds " + maxCellLength + " characters"));
                value = value.substring(0, maxCellLength);
            }
            values.put(field, value);
        }
        if (blank) return;
        if (rows.size() >= maxRows) {
            throw fileError(HttpStatus.PAYLOAD_TOO_LARGE,
                    "The file has more than " + maxRows + " data rows; split it into smaller files");
        }
        rows.add(new ParsedRow(rowNumber, values, errors));
    }

    ParsedImportFile finish(ImportFileFormat format) {
        if (!headerSeen) {
            throw fileError(HttpStatus.BAD_REQUEST, "The file is empty or has no header row");
        }
        if (rows.isEmpty()) {
            throw fileError(HttpStatus.BAD_REQUEST, "The file does not contain any employee rows");
        }
        return new ParsedImportFile(format, List.copyOf(ignoredColumns), List.copyOf(rows));
    }

    static ApiFieldException fileError(HttpStatus status, String detail) {
        return new ApiFieldException(status, "The import file could not be processed", Map.of("file", detail));
    }

    /** Trims and collapses control characters so values are safe to echo back and persist. */
    private static String clean(String raw) {
        String text = raw.strip();
        if (text.isEmpty()) return text;
        return text.chars()
                .filter(c -> c == '\t' || c == '\n' || !Character.isISOControl(c))
                .mapToObj(c -> String.valueOf((char) c))
                .collect(Collectors.joining())
                .replace('\t', ' ').replace('\n', ' ').strip();
    }
}
