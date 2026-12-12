package com.workmark.reporting;

import com.workmark.common.exception.ApiException;
import org.springframework.http.HttpStatus;

enum ExportFormat {
    CSV("text/csv; charset=UTF-8", "csv"),
    XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xlsx");

    final String contentType;
    final String extension;

    ExportFormat(String contentType, String extension) {
        this.contentType = contentType;
        this.extension = extension;
    }

    static ExportFormat parse(String value) {
        if (value == null) throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid export format");
        return switch (value) {
            case "csv" -> CSV;
            case "xlsx" -> XLSX;
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid export format");
        };
    }
}
