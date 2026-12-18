package com.workmark.employee.importing;

import com.workmark.common.util.SpreadsheetText;
import com.workmark.employee.dto.EmployeeImportDtos.ImportFileFormat;
import com.workmark.employee.dto.EmployeeImportDtos.ImportRow;
import com.workmark.employee.dto.EmployeeImportDtos.RowError;
import com.workmark.employee.dto.EmployeeImportDtos.RowStatus;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.poi.ss.usermodel.BuiltinFormats;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Generates the downloadable import template and the row-level error report. No tokens or secrets are written. */
@Component
public class EmployeeImportFiles {
    static final String EXAMPLE_CODE = "EXAMPLE-001";

    public byte[] template(ImportFileFormat format, List<String> departmentNames) {
        return format == ImportFileFormat.CSV ? csvTemplate() : xlsxTemplate(departmentNames);
    }

    private byte[] csvTemplate() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (CSVPrinter printer = new CSVPrinter(new OutputStreamWriter(output, StandardCharsets.UTF_8),
                CSVFormat.DEFAULT)) {
            printer.printRecord(ImportField.headers());
            printer.printRecord(exampleValues());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return output.toByteArray();
    }

    private byte[] xlsxTemplate(List<String> departmentNames) {
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Font bold = workbook.createFont();
            bold.setBold(true);
            CellStyle header = workbook.createCellStyle();
            header.setFont(bold);
            CellStyle text = workbook.createCellStyle();
            text.setDataFormat((short) BuiltinFormats.getBuiltinFormat("@"));

            Sheet employees = workbook.createSheet("Employees");
            Row headerRow = employees.createRow(0);
            ImportField[] fields = ImportField.values();
            for (int i = 0; i < fields.length; i++) {
                Cell cell = headerRow.createCell(i);
                cell.setCellValue(fields[i].header + (fields[i].required ? " *" : ""));
                cell.setCellStyle(header);
                employees.setColumnWidth(i, 24 * 256);
                employees.setDefaultColumnStyle(i, text);
            }
            employees.createFreezePane(0, 1);

            Sheet instructions = workbook.createSheet("Instructions");
            instructions.setColumnWidth(0, 28 * 256);
            instructions.setColumnWidth(1, 12 * 256);
            instructions.setColumnWidth(2, 80 * 256);
            instructions.setColumnWidth(3, 28 * 256);
            int rowIndex = 0;
            write(instructions.createRow(rowIndex++), header, "WorkMark employee import template");
            write(instructions.createRow(rowIndex++), null,
                    "Fill the Employees sheet (one employee per row), keep the header row unchanged, then upload the file.");
            write(instructions.createRow(rowIndex++), null,
                    "Dates must be YYYY-MM-DD. Do not use formulas; cells containing formulas are rejected.");
            write(instructions.createRow(rowIndex++), null,
                    "Manager Employee Code may reference an existing employee or another row in this file.");
            rowIndex++;
            write(instructions.createRow(rowIndex++), header, "Column", "Required", "Description", "Example");
            for (ImportField field : fields) {
                write(instructions.createRow(rowIndex++), null, field.header, field.required ? "Yes" : "No",
                        field.description, field.example);
            }

            if (!departmentNames.isEmpty()) {
                Sheet departments = workbook.createSheet("Departments");
                departments.setColumnWidth(0, 40 * 256);
                write(departments.createRow(0), header, "Department names available in your company");
                int index = 1;
                for (String name : departmentNames) {
                    write(departments.createRow(index++), null, name);
                }
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    public byte[] errorReport(List<ImportRow> rows) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (CSVPrinter printer = new CSVPrinter(new OutputStreamWriter(output, StandardCharsets.UTF_8),
                CSVFormat.DEFAULT)) {
            printer.print("Row");
            printer.print("Status");
            printer.print("Errors");
            for (ImportField field : ImportField.values()) printer.print(field.header);
            printer.println();
            for (ImportRow row : rows) {
                if (row.status() == RowStatus.VALID || row.status() == RowStatus.CREATED) continue;
                printer.print(row.rowNumber());
                printer.print(row.status().name());
                printer.print(SpreadsheetText.safe(row.errors().stream().map(RowError::message)
                        .collect(Collectors.joining(" | "))));
                Map<String, String> values = row.values();
                for (ImportField field : ImportField.values()) {
                    printer.print(SpreadsheetText.safe(values.getOrDefault(field.key, "")));
                }
                printer.println();
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return output.toByteArray();
    }

    private static List<String> exampleValues() {
        return ImportField.exampleRow().entrySet().stream()
                .map(entry -> entry.getKey().equals(ImportField.EMPLOYEE_CODE.key) ? EXAMPLE_CODE : entry.getValue())
                .toList();
    }

    private static void write(Row row, CellStyle style, String... values) {
        for (int i = 0; i < values.length; i++) {
            Cell cell = row.createCell(i);
            cell.setCellValue(values[i]);
            if (style != null) cell.setCellStyle(style);
        }
    }
}
