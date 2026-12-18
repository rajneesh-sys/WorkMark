package com.workmark.employee.importing;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

/** Expires unconfirmed previews and purges staged row payloads once the retention window has passed. */
@Component
public class EmployeeImportMaintenance {
    private static final Logger log = LoggerFactory.getLogger(EmployeeImportMaintenance.class);
    private final EmployeeImportRepository imports;
    private final EmployeeImportProperties properties;
    private final Clock clock;

    public EmployeeImportMaintenance(EmployeeImportRepository imports, EmployeeImportProperties properties,
                                     Clock clock) {
        this.imports = imports;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.employee-import.maintenance-interval-ms:3600000}",
            initialDelayString = "${app.employee-import.maintenance-initial-delay-ms:60000}")
    @Transactional
    public void run() {
        Instant now = clock.instant();
        int expired = imports.expirePending(now);
        int purged = imports.purgeRowDetail(now.minus(properties.getRetention()));
        if (expired > 0 || purged > 0) {
            log.info("Employee import maintenance expired {} preview(s) and purged {} row payload(s)", expired, purged);
        }
    }
}
