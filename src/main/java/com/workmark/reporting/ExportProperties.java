package com.workmark.reporting;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.reporting.export")
public class ExportProperties {
    private int maxCsvRows = 50_000;
    private int maxExcelRows = 25_000;
    private int maxScopeEmployees = 50_000;
    private int maxBytes = 8 * 1024 * 1024;
    private int maxConcurrentPerTenant = 2;
    private int maxConcurrentGlobal = 2;
    private int queryTimeoutSeconds = 30;
    private int auditRetentionDays = 365;

    public int getMaxCsvRows() { return maxCsvRows; }
    public void setMaxCsvRows(int value) { maxCsvRows = value; }
    public int getMaxExcelRows() { return maxExcelRows; }
    public void setMaxExcelRows(int value) { maxExcelRows = value; }
    public int getMaxScopeEmployees() { return maxScopeEmployees; }
    public void setMaxScopeEmployees(int value) { maxScopeEmployees = value; }
    public int getMaxBytes() { return maxBytes; }
    public void setMaxBytes(int value) { maxBytes = value; }
    public int getMaxConcurrentPerTenant() { return maxConcurrentPerTenant; }
    public void setMaxConcurrentPerTenant(int value) { maxConcurrentPerTenant = value; }
    public int getMaxConcurrentGlobal() { return maxConcurrentGlobal; }
    public void setMaxConcurrentGlobal(int value) { maxConcurrentGlobal = value; }
    public int getQueryTimeoutSeconds() { return queryTimeoutSeconds; }
    public void setQueryTimeoutSeconds(int value) { queryTimeoutSeconds = value; }
    public int getAuditRetentionDays() { return auditRetentionDays; }
    public void setAuditRetentionDays(int value) { auditRetentionDays = value; }

    @PostConstruct
    void validate() {
        if (maxCsvRows < 1 || maxExcelRows < 1 || maxScopeEmployees < 1
                || maxCsvRows > 1_000_000 || maxExcelRows > 1_000_000 || maxScopeEmployees > 100_000
                || maxBytes < 1024 || maxBytes > 64 * 1024 * 1024
                || maxConcurrentPerTenant < 1 || maxConcurrentGlobal < 1 || maxConcurrentGlobal > 32
                || maxConcurrentPerTenant > maxConcurrentGlobal
                || queryTimeoutSeconds < 1 || queryTimeoutSeconds > 3600 || auditRetentionDays < 1
                || ((long) maxBytes * 2 + (long) maxScopeEmployees * 128) * maxConcurrentGlobal
                > Runtime.getRuntime().maxMemory() / 2) {
            throw new IllegalStateException("Export limits are invalid");
        }
    }
}
