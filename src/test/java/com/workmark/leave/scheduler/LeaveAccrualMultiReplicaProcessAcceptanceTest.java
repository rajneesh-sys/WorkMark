package com.workmark.leave.scheduler;

import com.workmark.auth.entity.UserAccount;
import com.workmark.auth.entity.UserRole;
import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.company.entity.Company;
import com.workmark.company.repository.CompanyRepository;
import com.workmark.testing.CloseTestContextAfterClass;
import com.workmark.testing.PostgresTestDatabase;
import com.workmark.testing.acceptance.Phase33ReplicaWorkerMain;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(properties = "app.jwt.secret=phase33-multi-process-acceptance-secret-32")
@CloseTestContextAfterClass
class LeaveAccrualMultiReplicaProcessAcceptanceTest {
    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.registerProperties(registry, LeaveAccrualMultiReplicaProcessAcceptanceTest.class);
    }

    @Autowired CompanyRepository companies;
    @Autowired UserAccountRepository users;
    @Autowired LeaveAccrualTenantControlRepository controls;
    @Autowired JdbcTemplate jdbc;

    @Test
    void separateJvmReplicasClaimOnceAndRecoverAfterAbruptTermination() throws Exception {
        Path evidencePath = Path.of("build", "reports", "phase-3-3", "independent-process-evidence.txt");
        Files.createDirectories(evidencePath.getParent());
        List<String> evidence = new ArrayList<>();
        int parentBackendPid = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        evidence.add("parentBackendPid=" + parentBackendPid);

        Tenant twoReplicaTenant = createTenant("two-replica");
        List<Worker> twoReplicas = startReadyWorkers(2, twoReplicaTenant.runIds(), null);
        try {
            assertDistinctProcessesAndConnections(twoReplicas, parentBackendPid);
            releaseWorkers(twoReplicas);
            List<List<UUID>> twoClaims = collectClaims(twoReplicas);
            assertSingleUniqueClaim(twoReplicaTenant.company().getId(), twoClaims);
            evidence.add("twoReplicaPids=" + workerIdentity(twoReplicas));
            evidence.add("twoReplicaClaims=" + twoClaims);
        } finally {
            stopWorkers(twoReplicas);
        }
        halt(twoReplicaTenant.company().getId());

        Tenant threeReplicaTenant = createTenant("three-replica");
        List<Worker> threeReplicas = startReadyWorkers(3, threeReplicaTenant.runIds(), null);
        try {
            assertDistinctProcessesAndConnections(threeReplicas, parentBackendPid);
            releaseWorkers(threeReplicas);
            List<List<UUID>> threeClaims = collectClaims(threeReplicas);
            assertSingleUniqueClaim(threeReplicaTenant.company().getId(), threeClaims);
            evidence.add("threeReplicaPids=" + workerIdentity(threeReplicas));
            evidence.add("threeReplicaClaims=" + threeClaims);
        } finally {
            stopWorkers(threeReplicas);
        }
        halt(threeReplicaTenant.company().getId());

        Tenant rollbackTenant = createTenant("rollback");
        Worker heldClaim = startWorker("HOLD_CLAIM", rollbackTenant.runIds().get(0),
                rollbackTenant.company().getId(), true);
        try {
            String held = heldClaim.await("ACCEPTANCE_CLAIMED", 90);
            evidence.add("preCommitTermination=pid=" + heldClaim.process.pid() + " "
                    + heldClaim.identity + " " + held);
            heldClaim.process.destroyForcibly();
            assertTrue(heldClaim.process.waitFor(30, TimeUnit.SECONDS));
            assertEquals(0, jdbc.queryForObject("""
                    select count(*) from leave_accrual_tenant_claims
                    where company_id = ? and lease_run_id is not null
                    """, Integer.class, rollbackTenant.company().getId()));
            jdbc.update("""
                    insert into leave_accrual_tenant_claims
                        (company_id, halted, created_at, updated_at)
                    values (?, true, ?, ?)
                    on conflict (company_id) do update set halted = true, lease_run_id = null,
                        lease_expires_at = null
                    """, rollbackTenant.company().getId(), Timestamp.from(Instant.now()),
                    Timestamp.from(Instant.now()));
            evidence.add("preCommitRollback=PASS");
        } finally {
            stopWorker(heldClaim);
        }

        Tenant committedTenant = createTenant("post-commit");
        Worker committedClaim = startWorker("CLAIM_AFTER_COMMIT_HOLD",
                committedTenant.runIds().get(0), committedTenant.company().getId(), true);
        try {
            String committed = committedClaim.await("ACCEPTANCE_CLAIMED", 90);
            evidence.add("postCommitTermination=pid=" + committedClaim.process.pid() + " "
                    + committedClaim.identity + " " + committed);
            assertEquals(committedTenant.runIds().get(0), jdbc.queryForObject("""
                    select lease_run_id from leave_accrual_tenant_claims where company_id = ?
                    """, UUID.class, committedTenant.company().getId()));
            committedClaim.process.destroyForcibly();
            assertTrue(committedClaim.process.waitFor(30, TimeUnit.SECONDS));
            jdbc.update("""
                    update leave_accrual_tenant_claims
                    set lease_expires_at = ?, updated_at = ?
                    where company_id = ?
                    """, Timestamp.from(Instant.now().minusSeconds(1)), Timestamp.from(Instant.now()),
                    committedTenant.company().getId());
            UUID takeoverRun = committedTenant.runIds().get(1);
            Worker takeover = startWorker("CLAIM", takeoverRun, committedTenant.company().getId(), false);
            try {
                String takeoverResult = takeover.await("ACCEPTANCE_CLAIMED", 90);
                assertTrue(takeoverResult.contains(committedTenant.company().getId().toString()));
                evidence.add("expiredLeaseTakeover=pid=" + takeover.process.pid() + " "
                        + takeover.identity + " " + takeoverResult);
            } finally {
                stopWorker(takeover);
            }
            Worker staleRenewal = startWorker("RENEW", committedTenant.runIds().get(0),
                    committedTenant.company().getId(), false);
            try {
                String renewal = staleRenewal.await("ACCEPTANCE_RENEWED", 90);
                assertTrue(renewal.endsWith("value=false"));
                assertEquals(takeoverRun, jdbc.queryForObject("""
                        select lease_run_id from leave_accrual_tenant_claims where company_id = ?
                        """, UUID.class, committedTenant.company().getId()));
                evidence.add("staleRenewal=pid=" + staleRenewal.process.pid() + " "
                        + renewal);
            } finally {
                stopWorker(staleRenewal);
            }
        } finally {
            stopWorker(committedClaim);
        }
        Files.write(evidencePath, evidence, StandardCharsets.UTF_8);
    }

    private Tenant createTenant(String prefix) {
        String suffix = prefix + "-" + UUID.randomUUID();
        Company company = companies.saveAndFlush(
                new Company("Acceptance " + suffix, suffix + "@example.com", null, null));
        UserAccount actor = users.saveAndFlush(new UserAccount(company.getId(),
                "Acceptance", "actor-" + suffix + "@example.com", "test-only-hash", UserRole.HR));
        controls.saveAndFlush(new LeaveAccrualTenantControl(company.getId(),
                LeaveAccrualProcessingMode.DRY_RUN, "Isolated independent-process acceptance",
                actor.getId(), Instant.now()));
        List<UUID> runIds = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        Instant now = Instant.now();
        for (int i = 0; i < runIds.size(); i++) {
            jdbc.update("""
                    insert into leave_accrual_scheduler_runs
                        (id, processing_mode, node_id, status, started_at, created_at, updated_at)
                    values (?, 'DRY_RUN', ?, 'RUNNING', ?, ?, ?)
                    """, runIds.get(i), "phase33-worker-" + i, Timestamp.from(now),
                    Timestamp.from(now), Timestamp.from(now));
        }
        return new Tenant(company, runIds);
    }

    private List<Worker> startReadyWorkers(int count, List<UUID> runIds, UUID companyId) throws Exception {
        List<Worker> workers = new ArrayList<>();
        try {
            for (int i = 0; i < count; i++) {
                workers.add(startWorker("CLAIM", runIds.get(i), companyId, true));
            }
            return workers;
        } catch (Exception exception) {
            stopWorkers(workers);
            throw exception;
        }
    }

    private Worker startWorker(String action, UUID runId, UUID companyId, boolean barrier) throws Exception {
        Path directory = Files.createTempDirectory("phase33-worker-");
        Path releaseFile = directory.resolve("release");
        String classpath = System.getProperty("workmark.test.runtimeClasspath");
        if (classpath == null || classpath.isBlank()) {
            throw new IllegalStateException("Gradle test runtime classpath was not provided to the test JVM");
        }
        String url;
        String username;
        try (var connection = jdbc.getDataSource().getConnection()) {
            url = connection.getMetaData().getURL();
            username = connection.getMetaData().getUserName();
        }
        String password = System.getenv("WORKMARK_TEST_POSTGRES_PASSWORD");
        if (password == null || password.isBlank()) {
            throw new IllegalStateException("WORKMARK_TEST_POSTGRES_PASSWORD is required for child replicas");
        }
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", classpath, Phase33ReplicaWorkerMain.class.getName(),
                "--server.port=0",
                "--app.jwt.secret=phase33-child-worker-test-secret-32",
                "--app.leave.accrual.scheduler.mode=DISABLED",
                "--workmark.acceptance.worker.enabled=true",
                "--workmark.acceptance.worker.action=" + action,
                "--workmark.acceptance.worker.run-id=" + runId));
        if (companyId != null) {
            command.add("--workmark.acceptance.worker.company-id=" + companyId);
        }
        if (barrier) {
            command.add("--workmark.acceptance.worker.release-file=" + releaseFile);
        }
        ProcessBuilder processBuilder = new ProcessBuilder(command).redirectErrorStream(true);
        processBuilder.environment().put("SPRING_DATASOURCE_URL", url);
        processBuilder.environment().put("SPRING_DATASOURCE_USERNAME", username);
        processBuilder.environment().put("SPRING_DATASOURCE_PASSWORD", password);
        Process process = processBuilder.start();
        BlockingQueue<String> markers = new LinkedBlockingQueue<>();
        Thread outputReader = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    markers.offer(line);
                }
            } catch (IOException exception) {
                markers.offer("Worker output reader failed: " + exception.getMessage());
            }
        }, "phase33-worker-output-" + process.pid());
        outputReader.setDaemon(true);
        outputReader.start();
        return new Worker(process, markers, releaseFile, directory, action);
    }

    private void assertDistinctProcessesAndConnections(List<Worker> workers, int parentBackendPid)
            throws Exception {
        List<Long> processIds = new ArrayList<>();
        List<Integer> backendPids = new ArrayList<>();
        for (Worker worker : workers) {
            String ready = worker.await("ACCEPTANCE_READY", 90);
            worker.identity = ready;
            processIds.add(parseLong(ready, "pid="));
            backendPids.add(parseInt(ready, "backendPid="));
        }
        assertEquals(workers.size(), processIds.stream().distinct().count());
        assertEquals(workers.size(), backendPids.stream().distinct().count());
        assertFalse(backendPids.contains(parentBackendPid));
    }

    private void assertSingleUniqueClaim(UUID companyId, List<List<UUID>> results) {
        List<UUID> all = results.stream().flatMap(List::stream).toList();
        assertEquals(List.of(companyId), all);
        assertEquals(all.size(), all.stream().distinct().count());
    }

    private List<List<UUID>> collectClaims(List<Worker> workers) throws Exception {
        List<List<UUID>> results = new ArrayList<>();
        for (Worker worker : workers) {
            String line = worker.await("ACCEPTANCE_CLAIMED", 90);
            assertEquals(parseInt(worker.identity, "backendPid="), parseInt(line, "backendPid="));
            worker.claimIdentity = line;
            results.add(parseCompanyIds(line));
            assertTrue(worker.process.waitFor(90, TimeUnit.SECONDS),
                    "Replica process did not exit after completing its claim");
            assertEquals(0, worker.process.exitValue(), worker.output());
        }
        return results;
    }

    private List<UUID> parseCompanyIds(String line) {
        int start = line.indexOf("companies=") + "companies=".length();
        String value = line.substring(start);
        return value.isBlank() ? List.of() : List.of(value.split(",")).stream().map(UUID::fromString).toList();
    }

    private long parseLong(String line, String key) {
        return Long.parseLong(valueAfter(line, key).split(" ")[0]);
    }

    private int parseInt(String line, String key) {
        return Integer.parseInt(valueAfter(line, key).split(" ")[0]);
    }

    private String valueAfter(String line, String key) {
        int start = line.indexOf(key);
        assertNotEquals(-1, start, "Missing " + key + " from " + line);
        return line.substring(start + key.length());
    }

    private String workerIdentity(List<Worker> workers) {
        return workers.stream().map(worker -> worker.identity + " claim=" + worker.claimIdentity).toList().toString();
    }

    private void releaseBarrier(Path releaseFile) throws Exception {
        Files.createDirectories(releaseFile.getParent());
        Files.writeString(releaseFile, "release", StandardCharsets.UTF_8);
    }

    private void releaseWorkers(List<Worker> workers) throws Exception {
        for (Worker worker : workers) {
            releaseBarrier(worker.barrier);
        }
    }

    private void halt(UUID companyId) {
        jdbc.update("""
                update leave_accrual_tenant_claims set halted = true, lease_run_id = null,
                    lease_expires_at = null where company_id = ?
                """, companyId);
    }

    private void stopWorkers(List<Worker> workers) {
        workers.forEach(this::stopWorker);
    }

    private void stopWorker(Worker worker) {
        if (worker == null) {
            return;
        }
        if (worker.process.isAlive()) {
            worker.process.destroyForcibly();
            try {
                worker.process.waitFor(30, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            Files.deleteIfExists(worker.barrier);
            Files.deleteIfExists(worker.directory);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not remove process-test barrier files", exception);
        }
    }

    private record Tenant(Company company, List<UUID> runIds) {}

    private static final class Worker {
        private final Process process;
        private final BlockingQueue<String> markers;
        private final Path barrier;
        private final Path directory;
        private final String action;
        private final List<String> lines = new ArrayList<>();
        private String identity;
        private String claimIdentity;

        private Worker(Process process, BlockingQueue<String> markers, Path barrier, Path directory, String action) {
            this.process = process;
            this.markers = markers;
            this.barrier = barrier;
            this.directory = directory;
            this.action = action;
            this.identity = "action=" + action;
        }

        private String await(String prefix, long timeoutSeconds) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
            while (System.nanoTime() < deadline) {
                String marker = markers.poll(250, TimeUnit.MILLISECONDS);
                if (marker != null) {
                    lines.add(marker);
                    if (marker.startsWith(prefix)) {
                        return marker;
                    }
                }
                if (!process.isAlive() && marker == null) {
                    break;
                }
            }
            throw new AssertionError("Timed out waiting for " + prefix + " from " + identity
                    + "; observed=" + lines + "; exit="
                    + (process.isAlive() ? "running" : process.exitValue()));
        }

        private String output() {
            return identity + "; observed=" + lines;
        }
    }
}
