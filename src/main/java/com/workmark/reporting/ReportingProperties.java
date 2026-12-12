package com.workmark.reporting;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.reporting")
public class ReportingProperties {
    private int maxDateRangeDays = 366;
    private int defaultPageSize = 20;
    private int maxPageSize = 100;

    public int getMaxDateRangeDays() { return maxDateRangeDays; }
    public void setMaxDateRangeDays(int value) { maxDateRangeDays = value; }
    public int getDefaultPageSize() { return defaultPageSize; }
    public void setDefaultPageSize(int value) { defaultPageSize = value; }
    public int getMaxPageSize() { return maxPageSize; }
    public void setMaxPageSize(int value) { maxPageSize = value; }

    @PostConstruct
    void validate() {
        if (maxDateRangeDays < 1 || defaultPageSize < 1 || maxPageSize < 1 || defaultPageSize > maxPageSize) {
            throw new IllegalStateException("Reporting limits are invalid");
        }
    }
}
