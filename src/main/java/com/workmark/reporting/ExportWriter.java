package com.workmark.reporting;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import com.workmark.common.exception.ApiException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.streaming.DeferredSXSSFWorkbook;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

@Component
class ExportWriter {
    ReportingService.ExportGenerator generator(ExportFormat format, ExportReportType type,
                                                MultiValueMap<String, String> filters, ExportBuffer output) {
        return (metadata, totals, rows) -> {
            Map<String, Object> information = information(type, filters, metadata, totals);
            if (format == ExportFormat.CSV) {
                csv(type, output, information, rows);
            } else {
                excel(type, output, information, rows);
            }
        };
    }

    private Map<String, Object> information(ExportReportType type, MultiValueMap<String, String> filters,
                                             ReportModels.Metadata metadata, Map<String, Object> totals) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("reportType", type.name);
        info.put("generatedAt", metadata.generatedAt());
        info.put("timeZoneId", metadata.timeZoneId());
        info.put("scope", metadata.scope());
        info.put("departmentAttribution", "CURRENT");
        info.put("employmentStatus", "CURRENT");
        info.put("unknownValues", "Unavailable values are blank, not zero");
        StringJoiner applied = new StringJoiner("; ");
        filters.forEach((key, values) -> values.forEach(value -> applied.add(key + "=" + value)));
        info.put("filters", applied.toString());
        totals.forEach(info::put);
        return info;
    }

    private void csv(ExportReportType type, ExportBuffer output, Map<String, Object> info,
                     ReportingService.RowProducer rows) {
        try (CSVPrinter printer = new CSVPrinter(new OutputStreamWriter(output, StandardCharsets.UTF_8),
                CSVFormat.DEFAULT)) {
            for (var entry : info.entrySet()) printer.printRecord(safe(entry.getKey()), safe(entry.getValue()));
            printer.println();
            printer.printRecord(type.columns);
            rows.writeTo(row -> {
                try {
                    for (String column : type.columns) printer.print(safe(row.get(column)));
                    printer.println();
                } catch (IOException exception) {
                    throw new UncheckedIOException(exception);
                }
            });
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private Object safe(Object value) {
        if (value == null || value instanceof Number || value instanceof Boolean) return value;
        String text = value.toString();
        int index = 0;
        while (index < text.length() && (Character.isWhitespace(text.charAt(index))
                || Character.isSpaceChar(text.charAt(index)) || Character.isISOControl(text.charAt(index))
                || Character.getType(text.charAt(index)) == Character.FORMAT)) index++;
        if ((!text.isEmpty() && (Character.isISOControl(text.charAt(0))
                || Character.getType(text.charAt(0)) == Character.FORMAT))
                || (index < text.length() && "=+-@".indexOf(text.charAt(index)) >= 0)) {
            return "'" + text;
        }
        return text;
    }

    private void excel(ExportReportType type, ExportBuffer output, Map<String, Object> info,
                       ReportingService.RowProducer rows) {
        try (DeferredSXSSFWorkbook workbook = new DeferredSXSSFWorkbook(100)) {
            var sheet = workbook.createSheet("Report");
            for (int i = 0; i < type.columns.size(); i++) sheet.setColumnWidth(i, 20 * 256);
            sheet.setRowGenerator(streaming -> {
                int[] index = {0};
                for (var entry : info.entrySet()) {
                    Row row = streaming.createRow(index[0]++);
                    cell(row, 0, entry.getKey());
                    cell(row, 1, entry.getValue());
                }
                index[0]++;
                Row header = streaming.createRow(index[0]++);
                for (int i = 0; i < type.columns.size(); i++) cell(header, i, type.columns.get(i));
                rows.writeTo(values -> {
                    Row row = streaming.createRow(index[0]++);
                    for (int i = 0; i < type.columns.size(); i++) {
                        cell(row, i, values.get(type.columns.get(i)));
                    }
                });
            });
            workbook.writeAvoidingTempFiles(output);
        } catch (IOException exception) {
            if (exception.getCause() instanceof ApiException apiException) throw apiException;
            throw new UncheckedIOException(exception);
        }
    }

    private void cell(Row row, int column, Object value) {
        Cell cell = row.createCell(column);
        if (value instanceof Number number) cell.setCellValue(number.doubleValue());
        else if (value instanceof Boolean bool) cell.setCellValue(bool);
        else if (value != null) cell.setCellValue(value.toString());
    }
}
