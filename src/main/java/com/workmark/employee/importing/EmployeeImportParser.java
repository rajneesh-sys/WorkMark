package com.workmark.employee.importing;

import com.workmark.common.exception.ApiException;
import com.workmark.common.exception.ApiFieldException;
import com.workmark.employee.dto.EmployeeImportDtos.ImportFileFormat;
import com.workmark.employee.dto.EmployeeImportDtos.RowError;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.ss.usermodel.Comment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Parses CSV/XLSX/XLS uploads into template rows without evaluating formulas or macros. Every reader is
 * bounded by configured file-size, row, column and cell limits; XLSX is read with the streaming SAX API so
 * sheet size cannot drive heap usage, and POI's zip-bomb protections are configured globally.
 */
@Component
public class EmployeeImportParser {
    private static final Logger log = LoggerFactory.getLogger(EmployeeImportParser.class);
    private static final byte[] ZIP_MAGIC = {0x50, 0x4B, 0x03, 0x04};
    private static final byte[] OLE2_MAGIC = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
            (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};

    private final EmployeeImportProperties properties;

    public EmployeeImportParser(EmployeeImportProperties properties) {
        this.properties = properties;
    }

    public ParsedImportFile parse(String fileName, byte[] content) {
        if (content == null || content.length == 0) {
            throw RowCollector.fileError(HttpStatus.BAD_REQUEST, "The uploaded file is empty");
        }
        if (content.length > properties.getMaxFileBytes()) {
            throw RowCollector.fileError(HttpStatus.PAYLOAD_TOO_LARGE, "The file exceeds the maximum size of "
                    + (properties.getMaxFileBytes() / 1024) + " KB");
        }
        ImportFileFormat format = detectFormat(fileName, content);
        try {
            return switch (format) {
                case CSV -> parseCsv(content);
                case XLSX -> parseXlsx(content);
                case XLS -> parseXls(content);
            };
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception exception) {
            log.warn("Rejected malformed {} employee import ({})", format, exception.getClass().getSimpleName());
            throw RowCollector.fileError(HttpStatus.BAD_REQUEST,
                    "The file is not a readable " + format.name() + " document");
        }
    }

    public ImportFileFormat detectFormat(String fileName, byte[] content) {
        String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        String extension = dot < 0 ? "" : name.substring(dot + 1);
        ImportFileFormat format = switch (extension) {
            case "csv", "txt" -> ImportFileFormat.CSV;
            case "xlsx" -> ImportFileFormat.XLSX;
            case "xls" -> ImportFileFormat.XLS;
            case "xlsm", "xlsb", "xltm" -> throw RowCollector.fileError(HttpStatus.BAD_REQUEST,
                    "Macro-enabled or binary workbooks are not accepted; save the file as .xlsx or .csv");
            default -> throw RowCollector.fileError(HttpStatus.BAD_REQUEST,
                    "Unsupported file type; upload a .csv, .xlsx or .xls file");
        };
        boolean zip = startsWith(content, ZIP_MAGIC);
        boolean ole2 = startsWith(content, OLE2_MAGIC);
        boolean matches = switch (format) {
            case XLSX -> zip;
            case XLS -> ole2;
            case CSV -> !zip && !ole2 && !containsNul(content);
        };
        if (!matches) {
            throw RowCollector.fileError(HttpStatus.BAD_REQUEST,
                    "File content does not match its ." + extension + " extension");
        }
        return format;
    }

    private ParsedImportFile parseCsv(byte[] content) throws IOException {
        String text = decode(content);
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setIgnoreEmptyLines(true)
                .setIgnoreSurroundingSpaces(true)
                .setTrim(true)
                .setAllowMissingColumnNames(true)
                .get();
        RowCollector collector = new RowCollector(properties);
        try (CSVParser parser = CSVParser.parse(new StringReader(text), format)) {
            for (CSVRecord record : parser) {
                List<String> cells = new ArrayList<>(record.size());
                record.forEach(cells::add);
                if (!collector.headerSeen()) {
                    collector.header(cells);
                    continue;
                }
                if (cells.size() > collector.maxColumns()) cells = cells.subList(0, collector.maxColumns());
                collector.row((int) record.getRecordNumber(), cells, Map.of());
            }
        }
        return collector.finish(ImportFileFormat.CSV);
    }

    private String decode(byte[] content) {
        int offset = content.length >= 3 && (content[0] & 0xFF) == 0xEF && (content[1] & 0xFF) == 0xBB
                && (content[2] & 0xFF) == 0xBF ? 3 : 0;
        ByteBuffer buffer = ByteBuffer.wrap(content, offset, content.length - offset);
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(buffer).toString();
        } catch (CharacterCodingException exception) {
            // Legacy Excel "CSV (ANSI)" exports: fall back to Windows-1252, which cannot fail to decode.
            return Charset.forName("windows-1252").decode(ByteBuffer.wrap(content, offset,
                    content.length - offset)).toString();
        }
    }

    private ParsedImportFile parseXlsx(byte[] content) throws Exception {
        RowCollector collector = new RowCollector(properties);
        try (OPCPackage pkg = OPCPackage.open(new ByteArrayInputStream(content))) {
            XSSFReader reader = new XSSFReader(pkg);
            boolean date1904 = isDate1904(reader);
            ReadOnlySharedStringsTable strings = new ReadOnlySharedStringsTable(pkg, false);
            StylesTable styles = reader.getStylesTable();
            XSSFReader.SheetIterator sheets = (XSSFReader.SheetIterator) reader.getSheetsData();
            if (!sheets.hasNext()) {
                throw RowCollector.fileError(HttpStatus.BAD_REQUEST, "The workbook does not contain a worksheet");
            }
            try (InputStream sheet = sheets.next()) {
                StreamingSheetHandler contents = new StreamingSheetHandler(collector);
                XMLReader xmlReader = XMLHelper.newXMLReader();
                xmlReader.setContentHandler(new FormulaAwareSheetHandler(styles, strings, contents,
                        new IsoDataFormatter(date1904)));
                xmlReader.parse(new InputSource(sheet));
            }
        } catch (SAXException exception) {
            if (exception.getException() instanceof ApiException apiException) throw apiException;
            throw exception;
        }
        return collector.finish(ImportFileFormat.XLSX);
    }

    private boolean isDate1904(XSSFReader reader) throws Exception {
        boolean[] date1904 = {false};
        try (InputStream workbook = reader.getWorkbookData()) {
            XMLReader xmlReader = XMLHelper.newXMLReader();
            xmlReader.setContentHandler(new DefaultHandler() {
                @Override
                public void startElement(String uri, String localName, String qName, Attributes attributes) {
                    if ("workbookPr".equals(localName) || qName.endsWith("workbookPr")) {
                        String value = attributes.getValue("date1904");
                        date1904[0] = "1".equals(value) || "true".equalsIgnoreCase(value);
                    }
                }
            });
            xmlReader.parse(new InputSource(workbook));
        }
        return date1904[0];
    }

    private ParsedImportFile parseXls(byte[] content) throws IOException {
        RowCollector collector = new RowCollector(properties);
        try (POIFSFileSystem fs = new POIFSFileSystem(new ByteArrayInputStream(content));
             HSSFWorkbook workbook = new HSSFWorkbook(fs.getRoot(), false)) {
            if (workbook.getNumberOfSheets() == 0) {
                throw RowCollector.fileError(HttpStatus.BAD_REQUEST, "The workbook does not contain a worksheet");
            }
            Sheet sheet = workbook.getSheetAt(0);
            for (Row row : sheet) {
                int width = Math.min(row.getLastCellNum() < 0 ? 0 : row.getLastCellNum(), collector.maxColumns() + 1);
                List<String> cells = new ArrayList<>(width);
                Map<Integer, RowError> errors = new HashMap<>();
                for (int index = 0; index < width; index++) {
                    Cell cell = row.getCell(index, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                    cells.add(cell == null ? null : readCell(cell, index, errors));
                }
                if (!collector.headerSeen()) {
                    if (cells.stream().allMatch(c -> c == null || c.isBlank())) continue;
                    collector.header(cells);
                    continue;
                }
                collector.row(row.getRowNum() + 1, cells, errors);
            }
        }
        return collector.finish(ImportFileFormat.XLS);
    }

    private String readCell(Cell cell, int index, Map<Integer, RowError> errors) {
        CellType type = cell.getCellType();
        return switch (type) {
            case STRING -> cell.getStringCellValue();
            case BOOLEAN -> Boolean.toString(cell.getBooleanCellValue());
            case NUMERIC -> DateUtil.isCellDateFormatted(cell)
                    ? cell.getLocalDateTimeCellValue().toLocalDate().toString()
                    : plainNumber(cell.getNumericCellValue());
            case FORMULA -> {
                errors.put(index, new RowError(null, RowCollector.FORMULA,
                        "Formulas are not allowed; enter a plain value"));
                yield "";
            }
            case ERROR -> {
                errors.put(index, new RowError(null, RowCollector.CELL_ERROR, "Cell contains an error value"));
                yield "";
            }
            default -> "";
        };
    }

    static String plainNumber(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return "";
        if (value == Math.rint(value) && Math.abs(value) < 1e15) return Long.toString((long) value);
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private static boolean startsWith(byte[] content, byte[] magic) {
        return content.length >= magic.length
                && Arrays.equals(Arrays.copyOf(content, magic.length), magic);
    }

    private static boolean containsNul(byte[] content) {
        int limit = Math.min(content.length, 8192);
        for (int i = 0; i < limit; i++) if (content[i] == 0) return true;
        return false;
    }

    /** Converts date-styled numeric cells to ISO dates and keeps other numbers in plain notation. */
    static final class IsoDataFormatter extends DataFormatter {
        private final boolean date1904;

        IsoDataFormatter(boolean date1904) {
            super(Locale.ROOT);
            this.date1904 = date1904;
        }

        @Override
        public String formatRawCellContents(double value, int formatIndex, String formatString, boolean use1904) {
            if (DateUtil.isADateFormat(formatIndex, formatString)) {
                if (!DateUtil.isValidExcelDate(value)) return "";
                LocalDateTime dateTime = DateUtil.getLocalDateTime(value, date1904 || use1904);
                return dateTime == null ? "" : dateTime.toLocalDate().toString();
            }
            return plainNumber(value);
        }
    }

    /** Tracks {@code <f>} elements so formula cells are reported instead of silently using cached results. */
    static final class FormulaAwareSheetHandler extends XSSFSheetXMLHandler {
        private final StreamingSheetHandler contents;
        private String currentCell;

        FormulaAwareSheetHandler(StylesTable styles, ReadOnlySharedStringsTable strings,
                                 StreamingSheetHandler contents, DataFormatter formatter) {
            super(styles, null, strings, contents, formatter, false);
            this.contents = contents;
        }

        @Override
        public void startElement(String uri, String localName, String qName, Attributes attributes)
                throws SAXException {
            if ("c".equals(localName)) {
                currentCell = attributes.getValue("r");
            } else if ("f".equals(localName) && currentCell != null) {
                contents.formula(currentCell);
            }
            super.startElement(uri, localName, qName, attributes);
        }
    }

    /** Receives streamed cells and feeds completed rows to the collector; aborts parsing when limits are hit. */
    static final class StreamingSheetHandler implements XSSFSheetXMLHandler.SheetContentsHandler {
        private final RowCollector collector;
        private final Map<Integer, String> cells = new HashMap<>();
        private final Map<Integer, RowError> errors = new HashMap<>();
        private int currentRow = -1;
        private int maxIndex = -1;

        StreamingSheetHandler(RowCollector collector) {
            this.collector = collector;
        }

        @Override
        public void startRow(int rowNum) {
            currentRow = rowNum;
            cells.clear();
            errors.clear();
            maxIndex = -1;
        }

        void formula(String cellReference) {
            int column = new CellReference(cellReference).getCol();
            if (column <= collector.maxColumns()) {
                errors.put(column, new RowError(null, RowCollector.FORMULA,
                        "Formulas are not allowed; enter a plain value"));
            }
        }

        @Override
        public void cell(String cellReference, String formattedValue, Comment comment) {
            if (cellReference == null) return;
            int column = new CellReference(cellReference).getCol();
            if (column > collector.maxColumns()) return;
            cells.put(column, formattedValue);
            maxIndex = Math.max(maxIndex, column);
        }

        @Override
        public void endRow(int rowNum) {
            List<String> values = new ArrayList<>();
            for (int index = 0; index <= maxIndex; index++) values.add(cells.get(index));
            boolean blank = values.stream().allMatch(v -> v == null || v.isBlank()) && errors.isEmpty();
            if (!collector.headerSeen()) {
                if (blank) return;
                collector.header(values);
                return;
            }
            collector.row(rowNum + 1, values, Map.copyOf(errors));
        }

    }
}
