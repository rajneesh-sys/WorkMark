package com.workmark.reporting;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

class ReportingPropertiesTest {
    @Test
    void rejectsInconsistentOrNonPositiveLimits() {
        ReportingProperties properties = new ReportingProperties();
        properties.setMaxDateRangeDays(0);
        assertThrows(IllegalStateException.class, properties::validate);
        properties.setMaxDateRangeDays(366);
        properties.setMaxPageSize(10);
        assertThrows(IllegalStateException.class, properties::validate);
    }
}
