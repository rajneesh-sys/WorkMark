package com.workmark.employee.importing;

import com.workmark.common.exception.ApiFieldException;
import com.workmark.employee.dto.EmployeeImportDtos.ImportFileFormat;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmployeeImportParserTest {
    private static final String HEADER = "Employee Code,First Name,Last Name,Email,Phone,Department,Designation,"
            + "Manager Employee Code,Joining Date";

    private final EmployeeImportProperties properties = new EmployeeImportProperties();
    private final EmployeeImportParser parser = new EmployeeImportParser(properties);

    @Test
    void parsesCsvWithBomAliasesAndBlankRows() {
        String csv = "\uFEFFemployee_code,FIRST NAME,Surname,E-Mail,Mobile,Dept,Job Title,Reports To,Date of Joining,Notes\n"
                + "WM-1, Asha ,Verma,ASHA@example.com,+91 1,Engineering,Engineer,,2025-01-15,ignored\n"
                + ",,,,,,,,,\n"
                + "WM-2,Ravi,Rao,ravi@example.com,,,,WM-1,2025/02/01,\n";

        ParsedImportFile parsed = parser.parse("people.csv", csv.getBytes(StandardCharsets.UTF_8));

        assertEquals(ImportFileFormat.CSV, parsed.format());
        assertEquals(List.of("Notes"), parsed.ignoredColumns());
        assertEquals(2, parsed.rows().size());
        var first = parsed.rows().get(0);
        assertEquals(2, first.rowNumber());
        assertEquals("WM-1", first.values().get(ImportField.EMPLOYEE_CODE));
        assertEquals("Asha", first.values().get(ImportField.FIRST_NAME));
        assertEquals("ASHA@example.com", first.values().get(ImportField.EMAIL));
        assertEquals("WM-1", parsed.rows().get(1).values().get(ImportField.MANAGER_EMPLOYEE_CODE));
        assertEquals(4, parsed.rows().get(1).rowNumber());
    }

    @Test
    void decodesLegacyWindows1252Csv() {
        byte[] csv = (HEADER + "\nWM-1,Jos\u00e9,Mu\u00f1oz,jose@example.com,,,,,2025-01-15\n")
                .getBytes(java.nio.charset.Charset.forName("windows-1252"));

        ParsedImportFile parsed = parser.parse("legacy.csv", csv);

        assertEquals("Jos\u00e9", parsed.rows().get(0).values().get(ImportField.FIRST_NAME));
    }

    @Test
    void rejectsMissingRequiredColumns() {
        String csv = "Employee Code,First Name\nWM-1,Asha\n";

        ApiFieldException error = assertThrows(ApiFieldException.class,
                () -> parser.parse("people.csv", csv.getBytes(StandardCharsets.UTF_8)));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertEquals("Missing required columns: Last Name, Email, Joining Date", error.getFieldErrors().get("file"));
    }

    @Test
    void rejectsFilesWithoutDataRowsOrHeaders() {
        assertEquals("The file does not contain any employee rows", assertThrows(ApiFieldException.class,
                () -> parser.parse("x.csv", (HEADER + "\n").getBytes(StandardCharsets.UTF_8)))
                .getFieldErrors().get("file"));
        assertEquals("The uploaded file is empty", assertThrows(ApiFieldException.class,
                () -> parser.parse("x.csv", new byte[0])).getFieldErrors().get("file"));
    }

    @Test
    void enforcesRowAndSizeLimits() {
        properties.setMaxRows(2);
        StringBuilder csv = new StringBuilder(HEADER).append('\n');
        for (int i = 0; i < 3; i++) {
            csv.append("WM-").append(i).append(",A,B,a").append(i).append("@example.com,,,,,2025-01-15\n");
        }
        ApiFieldException tooMany = assertThrows(ApiFieldException.class,
                () -> parser.parse("x.csv", csv.toString().getBytes(StandardCharsets.UTF_8)));
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, tooMany.getStatus());
        assertTrue(tooMany.getFieldErrors().get("file").contains("more than 2 data rows"));

        properties.setMaxFileBytes(1024);
        byte[] big = new byte[2048];
        ApiFieldException tooBig = assertThrows(ApiFieldException.class, () -> parser.parse("x.csv", big));
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, tooBig.getStatus());
    }

    @Test
    void flagsOversizedCellsWithoutRejectingTheFile() {
        properties.setMaxCellLength(60);
        String csv = HEADER + "\nWM-1," + "x".repeat(80) + ",B,a@example.com,,,,,2025-01-15\n";

        ParsedImportFile parsed = parser.parse("x.csv", csv.getBytes(StandardCharsets.UTF_8));

        var row = parsed.rows().get(0);
        assertEquals(RowCollector.TOO_LONG, row.parseErrors().get(0).code());
        assertEquals(60, row.values().get(ImportField.FIRST_NAME).length());
    }

    @Test
    void rejectsMismatchedExtensionsAndMacroWorkbooks() {
        byte[] zip = zipBytes();
        assertEquals("File content does not match its .csv extension", assertThrows(ApiFieldException.class,
                () -> parser.parse("x.csv", zip)).getFieldErrors().get("file"));
        assertEquals("File content does not match its .xlsx extension", assertThrows(ApiFieldException.class,
                () -> parser.parse("x.xlsx", HEADER.getBytes(StandardCharsets.UTF_8))).getFieldErrors().get("file"));
        assertTrue(assertThrows(ApiFieldException.class, () -> parser.parse("x.xlsm", zip))
                .getFieldErrors().get("file").contains("Macro-enabled"));
        assertTrue(assertThrows(ApiFieldException.class, () -> parser.parse("x.exe", zip))
                .getFieldErrors().get("file").contains("Unsupported file type"));
    }

    @Test
    void rejectsCorruptXlsxWithoutLeakingDetails() {
        ApiFieldException error = assertThrows(ApiFieldException.class, () -> parser.parse("x.xlsx", zipBytes()));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertEquals("The file is not a readable XLSX document", error.getFieldErrors().get("file"));
    }

    @Test
    void parsesXlsxWithDatesNumbersAndFormulaDetection() throws IOException {
        byte[] workbook = workbook(new XSSFWorkbook(), true);

        ParsedImportFile parsed = parser.parse("people.xlsx", workbook);

        assertEquals(ImportFileFormat.XLSX, parsed.format());
        assertEquals(2, parsed.rows().size());
        var first = parsed.rows().get(0);
        assertEquals("1001", first.values().get(ImportField.EMPLOYEE_CODE));
        assertEquals("2025-01-15", first.values().get(ImportField.JOINING_DATE));
        assertEquals("9876543210", first.values().get(ImportField.PHONE));
        assertTrue(first.parseErrors().isEmpty());
        var second = parsed.rows().get(1);
        assertEquals(RowCollector.FORMULA, second.parseErrors().get(0).code());
        assertEquals(ImportField.DESIGNATION.key, second.parseErrors().get(0).field());
        assertEquals("", second.values().get(ImportField.DESIGNATION));
    }

    @Test
    void parsesLegacyXlsWithFormulaDetection() throws IOException {
        byte[] workbook = workbook(new HSSFWorkbook(), false);

        ParsedImportFile parsed = parser.parse("people.xls", workbook);

        assertEquals(ImportFileFormat.XLS, parsed.format());
        assertEquals("2025-01-15", parsed.rows().get(0).values().get(ImportField.JOINING_DATE));
        assertEquals(RowCollector.FORMULA, parsed.rows().get(1).parseErrors().get(0).code());
    }

    @Test
    void xlsxRowLimitAbortsStreamingParse() throws IOException {
        properties.setMaxRows(1);
        ApiFieldException error = assertThrows(ApiFieldException.class,
                () -> parser.parse("people.xlsx", workbook(new XSSFWorkbook(), true)));
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, error.getStatus());
    }

    private static byte[] workbook(Workbook workbook, boolean xlsx) throws IOException {
        try (workbook) {
            Sheet sheet = workbook.createSheet("Employees");
            String[] headers = HEADER.split(",");
            Row header = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) header.createCell(i).setCellValue(headers[i]);
            CellStyle date = workbook.createCellStyle();
            date.setDataFormat(workbook.createDataFormat().getFormat("yyyy-mm-dd"));
            Row one = sheet.createRow(1);
            one.createCell(0).setCellValue(1001);
            one.createCell(1).setCellValue("Asha");
            one.createCell(2).setCellValue("Verma");
            one.createCell(3).setCellValue("asha@example.com");
            one.createCell(4).setCellValue(9876543210d);
            Cell joining = one.createCell(8);
            joining.setCellValue(LocalDate.of(2025, 1, 15));
            joining.setCellStyle(date);
            Row two = sheet.createRow(3);
            two.createCell(0).setCellValue("WM-2");
            two.createCell(1).setCellValue("Ravi");
            two.createCell(2).setCellValue("Rao");
            two.createCell(3).setCellValue("ravi@example.com");
            two.createCell(6).setCellFormula("HYPERLINK(\"http://evil.example\",\"click\")");
            two.createCell(8).setCellValue("2025-02-01");
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            workbook.write(output);
            return output.toByteArray();
        }
    }

    private static byte[] zipBytes() {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(output)) {
                zip.putNextEntry(new ZipEntry("hello.txt"));
                zip.write("hello".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
