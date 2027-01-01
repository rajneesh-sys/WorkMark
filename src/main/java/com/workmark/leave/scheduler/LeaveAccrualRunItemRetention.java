package com.workmark.leave.scheduler;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;

@Component
public class LeaveAccrualRunItemRetention {
    private static final Logger log = LoggerFactory.getLogger(LeaveAccrualRunItemRetention.class);

    private final LeaveAccrualRunItemRepository items;
    private final LeaveAccrualSchedulerProperties properties;
    private final Clock clock;

    public LeaveAccrualRunItemRetention(LeaveAccrualRunItemRepository items,
                                        LeaveAccrualSchedulerProperties properties, Clock clock) {
        this.items = items;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.leave.accrual.scheduler.retention-interval-ms:60000}",
            initialDelayString = "${app.leave.accrual.scheduler.retention-interval-ms:60000}")
    public void purgeExpiredItems() {
        int purged = items.purgeOlderThan(
                clock.instant().minus(properties.getItemRetention()),
                properties.getRetentionPurgeBatchSize());
        if (purged > 0) {
            log.info("Purged expired leave accrual run items: count={}", purged);
        }
    }
}
