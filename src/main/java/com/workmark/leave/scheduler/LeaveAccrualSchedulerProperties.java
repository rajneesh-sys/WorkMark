package com.workmark.leave.scheduler;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;

/**
 * Scheduler controls. Every default is fail-closed: the scheduler is {@code DISABLED} unless an operator
 * explicitly configures another mode, and {@code EXECUTE} is additionally blocked by the database gate.
 */
@ConfigurationProperties(prefix = "app.leave.accrual.scheduler")
public class LeaveAccrualSchedulerProperties {
    private LeaveAccrualProcessingMode mode = LeaveAccrualProcessingMode.DISABLED;
    private long intervalMs = 3_600_000L;
    private long initialDelayMs = 120_000L;
    private int tenantBatchSize = 10;
    private int employeeBatchSize = 100;
    private int maxEmployeesPerTenantPerRun = 1_000;
    private int maxPostingsPerEmployeePerRun = 12;
    private int maxLookbackDays = 1_095;
    private Duration leaseDuration = Duration.ofMinutes(10);
    private int maxConsecutiveTenantFailures = 5;
    private Duration baseRetryDelay = Duration.ofMinutes(1);
    private Duration maxRetryDelay = Duration.ofHours(6);
    private Duration itemRetention = Duration.ofDays(180);
    private int retentionPurgeBatchSize = 1_000;
    private String nodeId = defaultNodeId();

    void validate() {
        if (mode == null || tenantBatchSize < 1 || employeeBatchSize < 1 || maxEmployeesPerTenantPerRun < 1
                || maxPostingsPerEmployeePerRun < 1 || maxLookbackDays < 1 || maxConsecutiveTenantFailures < 1
                || retentionPurgeBatchSize < 1 || retentionPurgeBatchSize > 10_000
                || !positive(leaseDuration) || !positive(baseRetryDelay) || !positive(maxRetryDelay)
                || !positive(itemRetention) || maxRetryDelay.compareTo(baseRetryDelay) < 0
                || nodeId == null || nodeId.isBlank() || nodeId.length() > 100) {
            throw new IllegalStateException("Leave accrual scheduler configuration is invalid");
        }
    }

    private static boolean positive(Duration duration) {
        return duration != null && !duration.isNegative() && !duration.isZero();
    }

    private static String defaultNodeId() {
        try {
            String host = InetAddress.getLocalHost().getHostName();
            return host == null || host.isBlank() ? "unknown-node" : host.length() > 100 ? host.substring(0, 100) : host;
        } catch (UnknownHostException exception) {
            return "unknown-node";
        }
    }

    public LeaveAccrualProcessingMode getMode() { return mode; }
    public void setMode(LeaveAccrualProcessingMode mode) { this.mode = mode; }
    public long getIntervalMs() { return intervalMs; }
    public void setIntervalMs(long intervalMs) { this.intervalMs = intervalMs; }
    public long getInitialDelayMs() { return initialDelayMs; }
    public void setInitialDelayMs(long initialDelayMs) { this.initialDelayMs = initialDelayMs; }
    public int getTenantBatchSize() { return tenantBatchSize; }
    public void setTenantBatchSize(int tenantBatchSize) { this.tenantBatchSize = tenantBatchSize; }
    public int getEmployeeBatchSize() { return employeeBatchSize; }
    public void setEmployeeBatchSize(int employeeBatchSize) { this.employeeBatchSize = employeeBatchSize; }
    public int getMaxEmployeesPerTenantPerRun() { return maxEmployeesPerTenantPerRun; }
    public void setMaxEmployeesPerTenantPerRun(int value) { this.maxEmployeesPerTenantPerRun = value; }
    public int getMaxPostingsPerEmployeePerRun() { return maxPostingsPerEmployeePerRun; }
    public void setMaxPostingsPerEmployeePerRun(int value) { this.maxPostingsPerEmployeePerRun = value; }
    public int getMaxLookbackDays() { return maxLookbackDays; }
    public void setMaxLookbackDays(int maxLookbackDays) { this.maxLookbackDays = maxLookbackDays; }
    public Duration getLeaseDuration() { return leaseDuration; }
    public void setLeaseDuration(Duration leaseDuration) { this.leaseDuration = leaseDuration; }
    public int getMaxConsecutiveTenantFailures() { return maxConsecutiveTenantFailures; }
    public void setMaxConsecutiveTenantFailures(int value) { this.maxConsecutiveTenantFailures = value; }
    public Duration getBaseRetryDelay() { return baseRetryDelay; }
    public void setBaseRetryDelay(Duration baseRetryDelay) { this.baseRetryDelay = baseRetryDelay; }
    public Duration getMaxRetryDelay() { return maxRetryDelay; }
    public void setMaxRetryDelay(Duration maxRetryDelay) { this.maxRetryDelay = maxRetryDelay; }
    public Duration getItemRetention() { return itemRetention; }
    public void setItemRetention(Duration itemRetention) { this.itemRetention = itemRetention; }
    public int getRetentionPurgeBatchSize() { return retentionPurgeBatchSize; }
    public void setRetentionPurgeBatchSize(int value) { this.retentionPurgeBatchSize = value; }
    public String getNodeId() { return nodeId; }
    public void setNodeId(String nodeId) { this.nodeId = nodeId; }
}
