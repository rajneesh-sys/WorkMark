package com.workmark.leave.scheduler;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
public class LeaveAccrualScheduler {
    private static final Logger log = LoggerFactory.getLogger(LeaveAccrualScheduler.class);
    private final LeaveAccrualSchedulerProperties properties;
    private final LeaveAccrualExecutionGate gate;
    private final LeaveAccrualTenantClaimService claims;
    private final LeaveAccrualTenantProcessor tenantProcessor;
    private final LeaveAccrualSchedulerRunRepository runs;
    private final LeaveAccrualSchedulerMetrics metrics;
    private final Clock clock;

    public LeaveAccrualScheduler(LeaveAccrualSchedulerProperties properties,
                                 LeaveAccrualExecutionGate gate,
                                 LeaveAccrualTenantClaimService claims,
                                 LeaveAccrualTenantProcessor tenantProcessor,
                                 LeaveAccrualSchedulerRunRepository runs,
                                 LeaveAccrualSchedulerMetrics metrics,
                                 Clock clock) {
        this.properties = properties;
        this.gate = gate;
        this.claims = claims;
        this.tenantProcessor = tenantProcessor;
        this.runs = runs;
        this.metrics = metrics;
        this.clock = clock;
    }

    @PostConstruct
    void validate() {
        properties.validate();
    }

    @Scheduled(fixedDelayString = "${app.leave.accrual.scheduler.interval-ms:3600000}",
            initialDelayString = "${app.leave.accrual.scheduler.initial-delay-ms:120000}")
    public void processScheduledRun() {
        processPendingRun();
    }

    /** Bounded scheduled tick or testable manual invocation. */
    public LeaveAccrualSchedulerRun processPendingRun() {
        if (properties.getMode() == LeaveAccrualProcessingMode.DISABLED) {
            metrics.runSkippedDisabled();
            return null;
        }
        Instant started = clock.instant();
        LeaveAccrualProcessingMode runMode = properties.getMode() == LeaveAccrualProcessingMode.EXECUTE
                ? LeaveAccrualProcessingMode.EXECUTE
                : LeaveAccrualProcessingMode.DRY_RUN;
        LeaveAccrualSchedulerRun run = runs.saveAndFlush(
                new LeaveAccrualSchedulerRun(runMode, properties.getNodeId(), started));
        LeaveAccrualRunCounters counters = new LeaveAccrualRunCounters();

        try {
            List<UUID> tenantIds = claims.claim(run.getId(), started, properties.getTenantBatchSize());
            for (UUID tenantId : tenantIds) {
                counters.tenantClaimed();
                tenantProcessor.process(run.getId(), tenantId, properties.getMode(), counters);
            }
            counters.setBacklogTenants((int) claims.countBacklog());
            Instant finished = clock.instant();
            String failure = counters.failedItems() > 0
                    ? counters.failedItems() + " accrual item(s) failed or were flagged"
                    : null;
            run.complete(counters, finished, failure);
            runs.saveAndFlush(run);
            metrics.backlog(claims.countBacklog());
            metrics.halted(claims.countHalted());
            metrics.duePeriods(runMode, counters.duePeriodsDiscovered(), counters.catchUpPeriods());
            metrics.runFinished(runMode, run.getStatus(),
                    Duration.ofMillis(Math.max(0, finished.toEpochMilli() - started.toEpochMilli())));
            return run;
        } catch (Throwable throwable) {
            Instant finished = clock.instant();
            String detail = throwable.getClass().getSimpleName()
                    + (throwable.getMessage() == null ? "" : ": " + throwable.getMessage());
            if (detail.length() > 1000) {
                detail = detail.substring(0, 1000);
            }
            run.complete(counters, finished, detail);
            runs.saveAndFlush(run);
            metrics.runFinished(runMode, LeaveAccrualRunStatus.FAILED,
                    Duration.ofMillis(Math.max(0, finished.toEpochMilli() - started.toEpochMilli())));
            log.warn("Leave accrual scheduler run failed: runId={} class={}",
                    run.getId(), throwable.getClass().getSimpleName());
            return run;
        }
    }
}
