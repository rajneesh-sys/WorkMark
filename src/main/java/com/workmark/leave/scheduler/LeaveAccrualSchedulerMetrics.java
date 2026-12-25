package com.workmark.leave.scheduler;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Low-cardinality operational metrics. Tags are limited to enum values (mode, outcome, reason, class);
 * tenant, employee and policy identifiers are never used as tags.
 */
@Component
public class LeaveAccrualSchedulerMetrics {
    static final String PREFIX = "workmark.leave_accrual.";
    private final MeterRegistry meters;
    private final AtomicLong backlogTenants = new AtomicLong();
    private final AtomicLong haltedTenants = new AtomicLong();

    public LeaveAccrualSchedulerMetrics(MeterRegistry meters) {
        this.meters = meters;
        Gauge.builder(PREFIX + "backlog_tenants", backlogTenants, AtomicLong::get)
                .description("Tenants whose last scheduler pass did not reach the end of their employee list")
                .register(meters);
        Gauge.builder(PREFIX + "halted_tenants", haltedTenants, AtomicLong::get)
                .description("Tenants halted after repeated failures and awaiting operator resume")
                .register(meters);
    }

    public void runFinished(LeaveAccrualProcessingMode mode, LeaveAccrualRunStatus status, Duration duration) {
        meters.counter(PREFIX + "runs", "mode", mode.name(), "status", status.name()).increment();
        Timer.builder(PREFIX + "run_duration").tag("mode", mode.name()).register(meters).record(duration);
    }

    public void runSkippedDisabled() {
        meters.counter(PREFIX + "runs", "mode", LeaveAccrualProcessingMode.DISABLED.name(), "status", "SKIPPED")
                .increment();
    }

    public void tenant(LeaveAccrualProcessingMode mode, String result) {
        meters.counter(PREFIX + "tenants", "mode", mode.name(), "result", result).increment();
    }

    public void item(LeaveAccrualProcessingMode mode, LeaveAccrualItemEventType eventType,
                     LeaveAccrualItemOutcome outcome, LeaveAccrualReasonCode reason) {
        meters.counter(PREFIX + "items", "mode", mode.name(), "event", eventType.name(),
                "outcome", outcome.name(), "reason", reason == null ? "NONE" : reason.name()).increment();
    }

    public void employee(LeaveAccrualProcessingMode mode, String result) {
        meters.counter(PREFIX + "employees", "mode", mode.name(), "result", result).increment();
    }

    public void duePeriods(LeaveAccrualProcessingMode mode, int discovered, int catchUp) {
        if (discovered > 0) {
            meters.counter(PREFIX + "due_periods", "mode", mode.name(), "kind", "discovered").increment(discovered);
        }
        if (catchUp > 0) {
            meters.counter(PREFIX + "due_periods", "mode", mode.name(), "kind", "catch_up").increment(catchUp);
        }
    }

    public void failure(LeaveAccrualFailureClass failureClass, String scope) {
        meters.counter(PREFIX + "failures", "class", failureClass.name(), "scope", scope).increment();
    }

    public void retry(LeaveAccrualFailureClass failureClass) {
        meters.counter(PREFIX + "retries", "class", failureClass.name()).increment();
    }

    public void backlog(long tenants) {
        backlogTenants.set(tenants);
    }

    public void halted(long tenants) {
        haltedTenants.set(tenants);
    }
}
