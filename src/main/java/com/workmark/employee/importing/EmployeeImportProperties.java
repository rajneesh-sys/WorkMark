package com.workmark.employee.importing;

import jakarta.annotation.PostConstruct;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
@ConfigurationProperties(prefix = "app.employee-import")
public class EmployeeImportProperties {
    private int maxFileBytes = 2 * 1024 * 1024;
    private int maxRows = 1_000;
    private int maxColumns = 64;
    private int maxCellLength = 1_000;
    private int maxExpandedSpreadsheetBytes = 64 * 1024 * 1024;
    private Duration stagingTtl = Duration.ofHours(24);
    private Duration retention = Duration.ofDays(90);
    private int historyPageSize = 20;

    public int getMaxFileBytes() { return maxFileBytes; }
    public void setMaxFileBytes(int value) { maxFileBytes = value; }
    public int getMaxRows() { return maxRows; }
    public void setMaxRows(int value) { maxRows = value; }
    public int getMaxColumns() { return maxColumns; }
    public void setMaxColumns(int value) { maxColumns = value; }
    public int getMaxCellLength() { return maxCellLength; }
    public void setMaxCellLength(int value) { maxCellLength = value; }
    public int getMaxExpandedSpreadsheetBytes() { return maxExpandedSpreadsheetBytes; }
    public void setMaxExpandedSpreadsheetBytes(int value) { maxExpandedSpreadsheetBytes = value; }
    public Duration getStagingTtl() { return stagingTtl; }
    public void setStagingTtl(Duration value) { stagingTtl = value; }
    public Duration getRetention() { return retention; }
    public void setRetention(Duration value) { retention = value; }
    public int getHistoryPageSize() { return historyPageSize; }
    public void setHistoryPageSize(int value) { historyPageSize = value; }

    @PostConstruct
    void validate() {
        if (maxFileBytes < 1024 || maxFileBytes > 32 * 1024 * 1024
                || maxRows < 1 || maxRows > 10_000
                || maxColumns < 9 || maxColumns > 256
                || maxCellLength < 60 || maxCellLength > 10_000
                || maxExpandedSpreadsheetBytes < maxFileBytes || maxExpandedSpreadsheetBytes > 512 * 1024 * 1024
                || stagingTtl.isNegative() || stagingTtl.isZero() || stagingTtl.compareTo(Duration.ofDays(7)) > 0
                || retention.compareTo(stagingTtl) < 0
                || historyPageSize < 1 || historyPageSize > 100) {
            throw new IllegalStateException("Employee import limits are invalid");
        }
        // Process-wide POI zip-bomb guards for every OOXML workbook this service opens.
        ZipSecureFile.setMinInflateRatio(0.01d);
        ZipSecureFile.setMaxEntrySize(maxExpandedSpreadsheetBytes);
        ZipSecureFile.setMaxTextSize(Math.max(ZipSecureFile.getMaxTextSize(),
                (long) maxRows * maxColumns * maxCellLength));
        ZipSecureFile.setMaxFileCount(1_000);
    }
}
