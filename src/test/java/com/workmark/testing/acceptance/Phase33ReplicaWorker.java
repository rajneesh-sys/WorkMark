package com.workmark.testing.acceptance;

import com.workmark.leave.scheduler.LeaveAccrualScheduler;
import com.workmark.leave.scheduler.LeaveAccrualTenantClaimService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

@Component
@ConditionalOnProperty(name = "workmark.acceptance.worker.enabled", havingValue = "true")
public class Phase33ReplicaWorker implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final LeaveAccrualTenantClaimService claims;
    private final LeaveAccrualScheduler scheduler;
    private final TransactionTemplate transactions;
    private final Environment environment;

    public Phase33ReplicaWorker(JdbcTemplate jdbc, LeaveAccrualTenantClaimService claims,
                                LeaveAccrualScheduler scheduler,
                                PlatformTransactionManager transactionManager, Environment environment) {
        this.jdbc = jdbc;
        this.claims = claims;
        this.scheduler = scheduler;
        this.transactions = new TransactionTemplate(transactionManager);
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        String action = required("workmark.acceptance.worker.action");
        long processId = ProcessHandle.current().pid();
        int backendPid = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        emit("ACCEPTANCE_READY pid=" + processId + " backendPid=" + backendPid
                + " action=" + action);

        UUID runId = UUID.fromString(required("workmark.acceptance.worker.run-id"));
        switch (action) {
            case "CLAIM" -> {
                if (environment.getProperty("workmark.acceptance.worker.release-file") != null) {
                    awaitReleaseFile();
                }
                claim(runId);
            }
            case "HOLD_CLAIM" -> transactions.execute(status -> {
                claim(runId);
                awaitReleaseFile();
                return null;
            });
            case "CLAIM_AFTER_COMMIT_HOLD" -> {
                claim(runId);
                awaitReleaseFile();
            }
            case "RENEW" -> emit("ACCEPTANCE_RENEWED value="
                    + claims.renew(runId, UUID.fromString(required("workmark.acceptance.worker.company-id")),
                    Instant.now()));
            case "SCHEDULER_DRY_RUN" -> {
                if (environment.getProperty("workmark.acceptance.worker.release-file") != null) {
                    awaitReleaseFile();
                }
                PeakHeapMonitor heapMonitor = new PeakHeapMonitor();
                heapMonitor.start();
                try {
                    var result = scheduler.processPendingRun();
                    heapMonitor.sample();
                    long heapUsed = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
                    long maxHeap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getMax();
                    emit("ACCEPTANCE_SCHEDULER result=" + (result == null ? "null" : result.getId())
                            + " employees=" + (result == null ? 0 : result.getEmployeesEvaluated())
                            + " eligible=" + (result == null ? 0 : result.getEligibleEmployees())
                            + " pending=" + (result == null ? 0 : result.getPendingReconciliation())
                            + " due=" + (result == null ? 0 : result.getDuePeriodsDiscovered())
                            + " proposed=" + (result == null ? 0 : result.getProposedCredits())
                            + " posted=" + (result == null ? 0 : result.getPostedOperations())
                            + " duplicates=" + (result == null ? 0 : result.getDuplicatesPrevented())
                            + " retries=" + (result == null ? 0 : result.getRetryAttempts())
                            + " failed=" + (result == null ? 0 : result.getFailedItems())
                            + " tenants=" + (result == null ? 0 : result.getTenantsClaimed())
                            + " heapUsed=" + heapUsed + " peakHeap=" + heapMonitor.peakHeap()
                            + " maxHeap=" + maxHeap);
                } finally {
                    heapMonitor.stop();
                }
            }
            default -> throw new IllegalArgumentException("Unsupported acceptance worker action: " + action);
        }
    }

    private void claim(UUID runId) {
        List<UUID> claimed = claims.claim(runId, Instant.now(), 10);
        Integer backendPid = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        emit("ACCEPTANCE_CLAIMED runId=" + runId + " backendPid=" + backendPid + " companies="
                + String.join(",", claimed.stream().map(UUID::toString).toList()));
    }

    private void awaitReleaseFile() {
        Path releaseFile = Path.of(required("workmark.acceptance.worker.release-file"));
        while (!Files.exists(releaseFile)) {
            try {
                Thread.sleep(20);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Acceptance worker was interrupted at its barrier", exception);
            }
        }
        emit("ACCEPTANCE_RELEASED pid=" + ProcessHandle.current().pid());
    }

    private String required(String name) {
        String value = environment.getProperty(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing acceptance worker property: " + name);
        }
        return value;
    }

    private void emit(String line) {
        System.out.println(line);
        System.out.flush();
    }

    private static final class PeakHeapMonitor {
        private final AtomicBoolean running = new AtomicBoolean();
        private final AtomicLong peakHeap = new AtomicLong();
        private Thread thread;

        private void start() {
            running.set(true);
            sample();
            thread = new Thread(() -> {
                while (running.get()) {
                    sample();
                    try {
                        Thread.sleep(20);
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        running.set(false);
                    }
                }
            }, "phase33-heap-sampler");
            thread.setDaemon(true);
            thread.start();
        }

        private void sample() {
            peakHeap.accumulateAndGet(ManagementFactory.getMemoryMXBean()
                    .getHeapMemoryUsage().getUsed(), Math::max);
        }

        private void stop() {
            running.set(false);
            if (thread != null) {
                try {
                    thread.join(5_000);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while stopping heap sampler", exception);
                }
            }
        }

        private long peakHeap() {
            return peakHeap.get();
        }
    }
}
