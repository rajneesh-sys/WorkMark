package com.workmark.leave.scheduler;

import com.workmark.auth.entity.UserAccount;
import com.workmark.auth.entity.UserRole;
import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.company.entity.Company;
import com.workmark.company.repository.CompanyRepository;
import com.workmark.employee.entity.EmployeeStatus;
import com.workmark.leave.entity.LeaveAccrualFrequency;
import com.workmark.leave.entity.LeaveCreditMethod;
import com.workmark.leave.entity.LeaveJoiningDateRule;
import com.workmark.leave.entity.LeavePolicy;
import com.workmark.leave.entity.LeavePolicyRoundingMode;
import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeavePolicyYearType;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeavePolicyRepository;
import com.workmark.leave.repository.LeavePolicyVersionRepository;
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
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(properties = "app.jwt.secret=phase33-workload-acceptance-secret-32")
@CloseTestContextAfterClass
class LeaveAccrualApplicationWorkloadAcceptanceTest {
    private static final LocalDate POLICY_START = LocalDate.of(2024, 1, 1);

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.registerProperties(registry, LeaveAccrualApplicationWorkloadAcceptanceTest.class);
    }

    @Autowired CompanyRepository companies;
    @Autowired UserAccountRepository users;
    @Autowired LeaveAccrualTenantControlRepository controls;
    @Autowired LeavePolicyRepository policies;
    @Autowired LeavePolicyVersionRepository policyVersions;
    @Autowired JdbcTemplate jdbc;

    @Test
    void syntheticTenantsExerciseApplicationSchedulerAtOneAndTenThousandEmployees() throws Exception {
        Path evidencePath = Path.of("build", "reports", "phase-3-3", "application-workload-evidence.txt");
        Files.createDirectories(evidencePath.getParent());
        List<String> evidence = new ArrayList<>();
        boolean queryStatsAvailable = enableQueryStats();
        evidence.add("database=" + jdbc.queryForObject("select version()", String.class));
        evidence.add("queryStatsAvailable=" + queryStatsAvailable);

        Workload small = createWorkload("1k", new int[] {100, 300, 600});
        WorkloadResult smallResult = executeWorkload(small, "1k");
        assertEquals(1_000, smallResult.employeesEvaluated());
        assertDryRunDidNotMutateLedger(small, smallResult);
        evidence.add(smallResult.reportLine());
        disableTenants(small);

        Workload large = createWorkload("10k", new int[] {100, 900, 9_000});
        WorkloadResult largeResult = executeWorkload(large, "10k");
        assertEquals(10_000, largeResult.employeesEvaluated());
        assertDryRunDidNotMutateLedger(large, largeResult);
        evidence.add(largeResult.reportLine());

        Files.write(evidencePath, evidence, StandardCharsets.UTF_8);
    }

    private Workload createWorkload(String label, int[] employeeCounts) {
        List<Tenant> tenants = new ArrayList<>();
        for (int i = 0; i < employeeCounts.length; i++) {
            String suffix = label + "-" + i + "-" + UUID.randomUUID();
            Company company = companies.saveAndFlush(
                    new Company("Synthetic " + suffix, suffix + "@example.com", null, null));
            UserAccount actor = users.saveAndFlush(new UserAccount(company.getId(), "Synthetic HR",
                    "actor-" + suffix + "@example.com", "test-only-hash", UserRole.HR));
            controls.saveAndFlush(new LeaveAccrualTenantControl(company.getId(),
                    LeaveAccrualProcessingMode.DRY_RUN, "Isolated synthetic scheduler workload",
                    actor.getId(), Instant.now()));
            createPolicies(company, actor, i);
            seedEmployees(company, actor, employeeCounts[i]);
            tenants.add(new Tenant(company.getId(), actor.getId(), employeeCounts[i]));
        }
        return new Workload(label, List.copyOf(tenants));
    }

    private void createPolicies(Company company, UserAccount actor, int tenantIndex) {
        LeaveAccrualFrequency[] frequencies = {
                LeaveAccrualFrequency.MONTHLY, LeaveAccrualFrequency.QUARTERLY, LeaveAccrualFrequency.ANNUAL
        };
        LeaveType[] leaveTypes = {LeaveType.CASUAL, LeaveType.SICK, LeaveType.EARNED};
        for (int i = 0; i < leaveTypes.length; i++) {
            LeaveType leaveType = leaveTypes[i];
            LeavePolicy policy = policies.saveAndFlush(new LeavePolicy(company.getId(), leaveType,
                    new java.math.BigDecimal("12.00"), new java.math.BigDecimal("3.00"),
                    12, false, true));
            LeaveAccrualFrequency frequency = frequencies[(i + tenantIndex) % frequencies.length];
            policyVersions.saveAndFlush(new LeavePolicyVersion(policy.getId(), company.getId(), leaveType, 1,
                    new java.math.BigDecimal("12.00"), frequency, LeaveCreditMethod.PERIODIC, true,
                    LeavePolicyYearType.CALENDAR, 1, 1, POLICY_START, null,
                    LeaveJoiningDateRule.PRORATE, null, null, LeavePolicyRoundingMode.HALF_UP, 2,
                    null, new java.math.BigDecimal("3.00"), 12, false, true, false,
                    com.workmark.leave.entity.LeaveEligibilityScope.ALL_EMPLOYEES,
                    true, true, actor.getId()));
        }
    }

    private void seedEmployees(Company company, UserAccount actor, int count) {
        Instant now = Instant.now();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        LocalDate historicalHire = today.minusYears(2);
        LocalDate recentHire = today.minusMonths(2);
        LocalDate deactivationDate = today.minusMonths(1);
        List<EmployeeSeed> employeesToInsert = new ArrayList<>(count);
        List<EligibilitySeed> eligibilityToInsert = new ArrayList<>(count * 3);
        for (int i = 0; i < count; i++) {
            boolean newHire = i % 10 == 0;
            boolean inactive = i % 50 == 49;
            LocalDate joiningDate = newHire ? recentHire : historicalHire;
            employeesToInsert.add(new EmployeeSeed(UUID.randomUUID(), i, joiningDate, inactive));
            String status = newHire ? "VERIFIED_NEW_HIRE" : i % 10 == 1 ? "RECONCILED" : "PENDING";
            String source = newHire ? "VERIFIED_HIRE" : i % 10 == 1 ? "REVIEW" : "LEGACY_BACKFILL";
            for (String leaveType : List.of("CASUAL", "SICK", "EARNED")) {
                eligibilityToInsert.add(new EligibilitySeed(
                        UUID.randomUUID(), company.getId(), employeesToInsert.get(i).id(), leaveType,
                        status, source, status.equals("RECONCILED") ? actor.getId() : null,
                        status.equals("RECONCILED") ? now : null));
            }
        }

        jdbc.batchUpdate("""
                insert into employees
                    (id, company_id, employee_code, first_name, last_name, email, joining_date,
                     status, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, employeesToInsert, 500, (statement, employee) -> {
            statement.setObject(1, employee.id());
            statement.setObject(2, company.getId());
            statement.setString(3, "SYN-" + employee.sequence());
            statement.setString(4, "Synthetic");
            statement.setString(5, "Employee " + employee.sequence());
            statement.setString(6, "synthetic-" + employee.sequence() + "@"
                    + company.getId() + ".example.invalid");
            statement.setObject(7, employee.joiningDate());
            statement.setString(8, employee.inactive() ? EmployeeStatus.INACTIVE.name()
                    : EmployeeStatus.ACTIVE.name());
            statement.setTimestamp(9, Timestamp.from(now));
            statement.setTimestamp(10, Timestamp.from(now));
        });

        List<EmploymentSeed> employmentEvents = new ArrayList<>(count * 2);
        List<PeriodSeed> employmentPeriods = new ArrayList<>(count);
        for (EmployeeSeed employee : employeesToInsert) {
            employmentEvents.add(new EmploymentSeed(UUID.randomUUID(), company.getId(), employee.id(),
                    "HIRED", employee.joiningDate(), null, "ACTIVE", null, employee.joiningDate(),
                    actor.getId(), now));
            LocalDate periodEnd = employee.inactive() ? deactivationDate : null;
            if (employee.inactive()) {
                employmentEvents.add(new EmploymentSeed(UUID.randomUUID(), company.getId(), employee.id(),
                        "DEACTIVATED", deactivationDate, "ACTIVE", "INACTIVE", null, null,
                        actor.getId(), now));
            }
            employmentPeriods.add(new PeriodSeed(UUID.randomUUID(), company.getId(), employee.id(),
                    employee.joiningDate(), periodEnd, actor.getId(), now));
        }
        jdbc.batchUpdate("""
                insert into employee_employment_history
                    (id, company_id, employee_id, event_type, effective_on, previous_status,
                     new_status, previous_joining_date, new_joining_date, actor_id, reason, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'Synthetic acceptance employment history', ?, ?)
                """, employmentEvents, 500, (statement, event) -> {
            statement.setObject(1, event.id());
            statement.setObject(2, event.companyId());
            statement.setObject(3, event.employeeId());
            statement.setString(4, event.eventType());
            statement.setObject(5, event.effectiveOn());
            statement.setString(6, event.previousStatus());
            statement.setString(7, event.newStatus());
            statement.setObject(8, event.previousJoiningDate());
            statement.setObject(9, event.newJoiningDate());
            statement.setObject(10, event.actorId());
            statement.setTimestamp(11, Timestamp.from(event.createdAt()));
            statement.setTimestamp(12, Timestamp.from(event.createdAt()));
        });
        jdbc.batchUpdate("""
                insert into employee_employment_periods
                    (id, company_id, employee_id, effective_from, effective_to, recorded_by,
                     reason, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, 'Synthetic acceptance employment period', ?, ?)
                """, employmentPeriods, 500, (statement, period) -> {
            statement.setObject(1, period.id());
            statement.setObject(2, period.companyId());
            statement.setObject(3, period.employeeId());
            statement.setObject(4, period.effectiveFrom());
            statement.setObject(5, period.effectiveTo());
            statement.setObject(6, period.actorId());
            statement.setTimestamp(7, Timestamp.from(period.createdAt()));
            statement.setTimestamp(8, Timestamp.from(period.createdAt()));
        });

        jdbc.batchUpdate("""
                insert into leave_accrual_eligibility
                    (id, company_id, employee_id, leave_type, status, source, reason,
                     last_reviewed_by, last_reviewed_at, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, 'Synthetic scheduler workload eligibility', ?, ?, ?, ?)
                """, eligibilityToInsert, 500, (statement, eligibility) -> {
            statement.setObject(1, eligibility.id());
            statement.setObject(2, eligibility.companyId());
            statement.setObject(3, eligibility.employeeId());
            statement.setString(4, eligibility.leaveType());
            statement.setString(5, eligibility.status());
            statement.setString(6, eligibility.source());
            statement.setObject(7, eligibility.actorId());
            statement.setTimestamp(8, eligibility.reviewedAt() == null
                    ? null : Timestamp.from(eligibility.reviewedAt()));
            statement.setTimestamp(9, Timestamp.from(now));
            statement.setTimestamp(10, Timestamp.from(now));
        });

        List<EligibilityEventSeed> eligibilityEvents = eligibilityToInsert.stream()
                .map(value -> new EligibilityEventSeed(UUID.randomUUID(), value.companyId(),
                        value.employeeId(), value.leaveType(), value.status(), value.source(),
                        value.status().equals("RECONCILED") ? value.actorId() : null, now))
                .toList();
        jdbc.batchUpdate("""
                insert into leave_accrual_eligibility_events
                    (id, company_id, employee_id, leave_type, previous_status, new_status, source,
                     actor_id, reason, created_at, updated_at)
                values (?, ?, ?, ?, null, ?, ?, ?, 'Synthetic scheduler workload eligibility',
                        ?, ?)
                """, eligibilityEvents, 500, (statement, event) -> {
            statement.setObject(1, event.id());
            statement.setObject(2, event.companyId());
            statement.setObject(3, event.employeeId());
            statement.setString(4, event.leaveType());
            statement.setString(5, event.status());
            statement.setString(6, event.source());
            statement.setObject(7, event.actorId());
            statement.setTimestamp(8, Timestamp.from(event.createdAt()));
            statement.setTimestamp(9, Timestamp.from(event.createdAt()));
        });
    }

    private WorkloadResult executeWorkload(Workload workload, String label) throws Exception {
        if (queryStatsAvailable()) {
            jdbc.queryForObject("select pg_stat_statements_reset()", Object.class);
        }
        long operationCountBefore = count("select count(*) from leave_balance_operations");
        long entryCountBefore = count("select count(*) from leave_balance_entries");
        long heapBefore = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
        long cpuBefore = processCpuTime();
        List<Worker> workers = startWorkers(workload);
        Sampler sampler = new Sampler();
        sampler.start();
        long startNanos = System.nanoTime();
        try {
            workers.forEach(Worker::release);
            List<SchedulerResult> results = new ArrayList<>();
            for (Worker worker : workers) {
                results.add(worker.awaitResult(900));
            }
            for (Worker worker : workers) {
                assertTrue(worker.process.waitFor(900, TimeUnit.SECONDS), worker.output());
                assertEquals(0, worker.process.exitValue(), worker.output());
            }
            sampler.stop();
            long elapsedNanos = System.nanoTime() - startNanos;
            List<UUID> runIds = results.stream().map(SchedulerResult::runId).toList();
            int employeesEvaluated = results.stream().mapToInt(SchedulerResult::employees).sum();
            int posted = results.stream().mapToInt(SchedulerResult::posted).sum();
            int proposed = results.stream().mapToInt(SchedulerResult::proposed).sum();
            int retries = results.stream().mapToInt(SchedulerResult::retries).sum();
            int duplicates = results.stream().mapToInt(SchedulerResult::duplicates).sum();
            int failed = results.stream().mapToInt(SchedulerResult::failed).sum();
            long workerCpuNanos = workers.stream().mapToLong(Worker::cpuTimeNanos).sum();
            List<String> workerHeap = results.stream().map(SchedulerResult::heap).toList();
            long queryCalls = queryStatsAvailable() ? queryCalls() : -1;
            long heapAfter = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
            long cpuAfter = processCpuTime();
            List<Long> runDurations = runDurations(runIds);
            List<String> employeesPerTenant = employeesPerTenant(runIds);
            long ledgerOperationsAfter = count("select count(*) from leave_balance_operations");
            long ledgerEntriesAfter = count("select count(*) from leave_balance_entries");
            return new WorkloadResult(label, workload, elapsedNanos, employeesEvaluated, proposed, posted,
                    retries, duplicates, failed, queryCalls, sampler.lockWaitSamples.get(),
                    sampler.transactionAgeSamples(),
                    runDurations, employeesPerTenant, ledgerOperationsAfter - operationCountBefore,
                    ledgerEntriesAfter - entryCountBefore, heapBefore, heapAfter, cpuBefore, cpuAfter,
                    workerCpuNanos, workers.stream().map(Worker::identity).toList(), workerHeap);
        } finally {
            sampler.stop();
            workers.forEach(Worker::stop);
        }
    }

    private List<Worker> startWorkers(Workload workload) throws Exception {
        List<Worker> workers = new ArrayList<>();
        try {
            for (int i = 0; i < workload.tenants().size(); i++) {
                workers.add(startWorker(workload.tenants().get(i), i));
            }
            for (Worker worker : workers) {
                worker.awaitReady(180);
            }
            return workers;
        } catch (Exception exception) {
            workers.forEach(Worker::stop);
            throw exception;
        }
    }

    private Worker startWorker(Tenant tenant, int index) throws Exception {
        Path directory = Files.createTempDirectory("phase33-workload-");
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
                "-Xms128m", "-Xmx512m", "-cp", classpath, Phase33ReplicaWorkerMain.class.getName(),
                "--server.port=0",
                "--app.jwt.secret=phase33-child-workload-test-secret-32",
                "--app.leave.accrual.scheduler.mode=DRY_RUN",
                "--app.leave.accrual.scheduler.initial-delay-ms=3600000",
                "--app.leave.accrual.scheduler.interval-ms=3600000",
                "--app.leave.accrual.scheduler.tenant-batch-size=1",
                "--app.leave.accrual.scheduler.employee-batch-size=100",
                "--app.leave.accrual.scheduler.max-employees-per-tenant-per-run=10000",
                "--workmark.acceptance.worker.enabled=true",
                "--workmark.acceptance.worker.action=SCHEDULER_DRY_RUN",
                "--workmark.acceptance.worker.run-id=" + UUID.randomUUID(),
                "--workmark.acceptance.worker.release-file=" + releaseFile));
        ProcessBuilder processBuilder = new ProcessBuilder(command).redirectErrorStream(true);
        processBuilder.environment().put("SPRING_DATASOURCE_URL", url);
        processBuilder.environment().put("SPRING_DATASOURCE_USERNAME", username);
        processBuilder.environment().put("SPRING_DATASOURCE_PASSWORD", password);
        Process process = processBuilder.start();
        BlockingQueue<String> output = new LinkedBlockingQueue<>();
        Thread reader = new Thread(() -> drain(process, output), "phase33-workload-output-" + process.pid());
        reader.setDaemon(true);
        reader.start();
        return new Worker(tenant, index, process, output, releaseFile, directory);
    }

    private void drain(Process process, BlockingQueue<String> output) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.offer(line);
            }
        } catch (IOException exception) {
            output.offer("Worker output reader failed: " + exception.getMessage());
        }
    }

    private boolean enableQueryStats() {
        try {
            jdbc.execute("create extension if not exists pg_stat_statements");
            return queryStatsAvailable();
        } catch (org.springframework.dao.DataAccessException unavailable) {
            return false;
        }
    }

    private boolean queryStatsAvailable() {
        return jdbc.queryForObject("""
                select exists (
                    select 1
                    from pg_extension extension
                    cross join pg_settings setting
                    where extension.extname = 'pg_stat_statements'
                      and setting.name = 'shared_preload_libraries'
                      and 'pg_stat_statements' = any(
                          string_to_array(replace(setting.setting, ' ', ''), ',')
                      )
                )
                """, Boolean.class);
    }

    private long queryCalls() {
        Long calls = jdbc.queryForObject("""
                select coalesce(sum(calls), 0)
                from pg_stat_statements
                where dbid = (select oid from pg_database where datname = current_database())
                  and query not ilike '%pg_stat_activity%'
                  and query not ilike '%pg_stat_statements%'
                """, Long.class);
        return calls == null ? 0 : calls;
    }

    private List<Long> runDurations(List<UUID> runIds) {
        String placeholders = String.join(",", java.util.Collections.nCopies(runIds.size(), "?"));
        return jdbc.query("""
                select greatest(0, (extract(epoch from (finished_at - started_at)) * 1000)::bigint)
                from leave_accrual_scheduler_runs where id in (%s)
                """.formatted(placeholders), (rs, row) -> rs.getLong(1), runIds.toArray());
    }

    private List<String> employeesPerTenant(List<UUID> runIds) {
        String placeholders = String.join(",", java.util.Collections.nCopies(runIds.size(), "?"));
        return jdbc.query("""
                select items.company_id, count(distinct items.employee_id),
                       greatest(0, (extract(epoch from (max(run.finished_at) - min(run.started_at))) * 1000)::bigint)
                from leave_accrual_run_items items
                join leave_accrual_scheduler_runs run on run.id = items.run_id
                where items.run_id in (%s) and items.employee_id is not null
                group by items.company_id order by items.company_id
                """.formatted(placeholders),
                (rs, row) -> rs.getString(1) + ":" + rs.getLong(2) + ":" + rs.getLong(3),
                runIds.toArray());
    }

    private void assertDryRunDidNotMutateLedger(Workload workload, WorkloadResult result) {
        assertEquals(0, result.posted());
        assertEquals(0, result.ledgerOperationDelta());
        assertEquals(0, result.ledgerEntryDelta());
        assertEquals(0, countForCompanies("""
                select count(*) from leave_accrual_tenant_claims
                where company_id in (%s)
                  and (dry_run_cursor_employee_id is not null or execute_cursor_employee_id is not null)
                """, workload.companyIds()));
        assertEquals(0, countForCompanies("""
                select count(*) from leave_accrual_run_items
                where company_id in (%s) and processing_mode = 'DRY_RUN' and outcome = 'POSTED'
                """, workload.companyIds()));
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }

    private void disableTenants(Workload workload) {
        for (UUID companyId : workload.companyIds()) {
            jdbc.update("update leave_accrual_tenant_controls set processing_mode = 'DISABLED' "
                    + "where company_id = ?", companyId);
            jdbc.update("update leave_accrual_tenant_claims set halted = true where company_id = ?",
                    companyId);
        }
    }

    private long countForCompanies(String sqlTemplate, List<UUID> companyIds) {
        String placeholders = String.join(",", java.util.Collections.nCopies(companyIds.size(), "?"));
        Long value = jdbc.queryForObject(sqlTemplate.formatted(placeholders), Long.class,
                companyIds.toArray());
        return value == null ? 0 : value;
    }

    private long processCpuTime() {
        var bean = ManagementFactory.getOperatingSystemMXBean();
        return bean instanceof com.sun.management.OperatingSystemMXBean extended
                ? extended.getProcessCpuTime() : -1;
    }

    private record Tenant(UUID companyId, UUID actorId, int employeeCount) {}
    private record Workload(String label, List<Tenant> tenants) {
        private List<UUID> companyIds() {
            return tenants.stream().map(Tenant::companyId).toList();
        }
    }
    private record EmployeeSeed(UUID id, int sequence, LocalDate joiningDate, boolean inactive) {}
    private record EligibilitySeed(UUID id, UUID companyId, UUID employeeId, String leaveType,
                                   String status, String source, UUID actorId, Instant reviewedAt) {}
    private record EligibilityEventSeed(UUID id, UUID companyId, UUID employeeId, String leaveType,
                                        String status, String source, UUID actorId, Instant createdAt) {}
    private record EmploymentSeed(UUID id, UUID companyId, UUID employeeId, String eventType,
                                  LocalDate effectiveOn, String previousStatus, String newStatus,
                                  LocalDate previousJoiningDate, LocalDate newJoiningDate,
                                  UUID actorId, Instant createdAt) {}
    private record PeriodSeed(UUID id, UUID companyId, UUID employeeId, LocalDate effectiveFrom,
                              LocalDate effectiveTo, UUID actorId, Instant createdAt) {}

    private record SchedulerResult(UUID runId, int employees, int proposed, int posted,
                                   int retries, int duplicates, int failed, String heap) {}

    private record WorkloadResult(String label, Workload workload, long elapsedNanos,
                                  int employeesEvaluated, int proposed, int posted,
                                  int retries, int duplicates, int failed, long queryCalls,
                                  long lockWaitSamples, List<Long> transactionAgeSamples,
                                  List<Long> runDurations, List<String> employeesPerTenant,
                                  long ledgerOperationDelta, long ledgerEntryDelta,
                                  long heapBefore, long heapAfter, long cpuBefore, long cpuAfter,
                                  long workerCpuNanos, List<String> workerIdentities,
                                  List<String> workerHeap) {
        private String reportLine() {
            double seconds = elapsedNanos / 1_000_000_000.0;
            double rate = seconds == 0 ? 0 : employeesEvaluated / seconds;
            Summary transactionAges = summarize(transactionAgeSamples);
            Summary schedulerRuns = summarize(runDurations);
            return "workload=" + label + " tenants=" + workload.tenants().stream()
                    .map(Tenant::employeeCount).toList() + " employees=" + employeesEvaluated
                    + " elapsedSeconds=" + seconds + " employeesPerSecond=" + rate
                    + " proposed=" + proposed + " posted=" + posted + " queryCalls=" + queryCalls
                    + " retries=" + retries + " duplicatesPrevented=" + duplicates + " failed=" + failed
                    + " lockWaitSamples=" + lockWaitSamples
                    + " sampledTransactionAgeMs(p50,p95,max)=" + transactionAges
                    + " schedulerRunDurationsMs(p50,p95,max)=" + schedulerRuns
                    + " employeesPerTenant=" + employeesPerTenant
                    + " ledgerOperationDelta=" + ledgerOperationDelta
                    + " ledgerEntryDelta=" + ledgerEntryDelta
                    + " parentJvmHeapBeforeAfter=" + heapBefore + "/" + heapAfter
                    + " parentJvmCpuTimeBeforeAfterNs=" + cpuBefore + "/" + cpuAfter
                    + " childJvmCpuTimeNs=" + workerCpuNanos
                    + " workerIdentities=" + workerIdentities + " childHeapUsedPeakMax=" + workerHeap;
        }
    }

    private record Summary(int samples, long p50, long p95, long maximum) {}

    private static Summary summarize(List<Long> values) {
        if (values.isEmpty()) {
            return new Summary(0, 0, 0, 0);
        }
        List<Long> sorted = values.stream().sorted().toList();
        int p50Index = (int) Math.ceil(sorted.size() * 0.50) - 1;
        int p95Index = (int) Math.ceil(sorted.size() * 0.95) - 1;
        return new Summary(sorted.size(), sorted.get(p50Index), sorted.get(p95Index),
                sorted.get(sorted.size() - 1));
    }

    private final class Sampler {
        private final AtomicBoolean running = new AtomicBoolean();
        private final AtomicInteger lockWaitSamples = new AtomicInteger();
        private final List<Long> transactionAgeMillis = new java.util.concurrent.CopyOnWriteArrayList<>();
        private Thread thread;

        private void start() {
            running.set(true);
            thread = new Thread(() -> {
                while (running.get()) {
                    Integer lockWaits = jdbc.queryForObject("""
                            select count(*) from pg_stat_activity
                            where datname = current_database() and wait_event_type = 'Lock'
                            """, Integer.class);
                    if (lockWaits != null && lockWaits > 0) {
                        lockWaitSamples.addAndGet(lockWaits);
                    }
                    transactionAgeMillis.addAll(jdbc.query("""
                            select greatest(0, (extract(epoch from (clock_timestamp() - xact_start)) * 1000)::bigint)
                            from pg_stat_activity
                            where datname = current_database() and pid <> pg_backend_pid()
                              and xact_start is not null and state = 'active'
                            """, (rs, row) -> rs.getLong(1)));
                    try {
                        Thread.sleep(10);
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        running.set(false);
                    }
                }
            }, "phase33-postgres-sampler");
            thread.setDaemon(true);
            thread.start();
        }

        private void stop() {
            running.set(false);
            if (thread != null) {
                try {
                    thread.join(TimeUnit.SECONDS.toMillis(10));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while stopping workload sampler", exception);
                }
            }
        }

        private List<Long> transactionAgeSamples() {
            return List.copyOf(transactionAgeMillis);
        }
    }

    private static final class Worker {
        private final Tenant tenant;
        private final int index;
        private final Process process;
        private final BlockingQueue<String> output;
        private final Path releaseFile;
        private final Path directory;
        private final List<String> lines = new ArrayList<>();
        private String identity;
        private long cpuTimeNanos = -1;

        private Worker(Tenant tenant, int index, Process process, BlockingQueue<String> output,
                       Path releaseFile, Path directory) {
            this.tenant = tenant;
            this.index = index;
            this.process = process;
            this.output = output;
            this.releaseFile = releaseFile;
            this.directory = directory;
        }

        private void awaitReady(long timeoutSeconds) throws Exception {
            identity = awaitMarker("ACCEPTANCE_READY", timeoutSeconds);
        }

        private SchedulerResult awaitResult(long timeoutSeconds) throws Exception {
            String line = awaitMarker("ACCEPTANCE_SCHEDULER", timeoutSeconds);
            UUID runId = UUID.fromString(field(line, "result="));
            int employees = Integer.parseInt(field(line, "employees="));
            int proposed = Integer.parseInt(field(line, "proposed="));
            int posted = Integer.parseInt(field(line, "posted="));
            int retries = Integer.parseInt(field(line, "retries="));
            int duplicates = Integer.parseInt(field(line, "duplicates="));
            int failed = Integer.parseInt(field(line, "failed="));
            String heap = "used:" + field(line, "heapUsed=")
                    + ",peak:" + field(line, "peakHeap=") + ",max:" + field(line, "maxHeap=");
            cpuTimeNanos = process.info().totalCpuDuration().map(java.time.Duration::toNanos).orElse(-1L);
            return new SchedulerResult(runId, employees, proposed, posted, retries, duplicates, failed, heap);
        }

        private String awaitMarker(String prefix, long timeoutSeconds) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
            while (System.nanoTime() < deadline) {
                String line = output.poll(250, TimeUnit.MILLISECONDS);
                if (line != null) {
                    lines.add(line);
                    if (line.startsWith(prefix)) {
                        return line;
                    }
                }
                if (!process.isAlive() && line == null) {
                    break;
                }
            }
            throw new AssertionError("Timed out waiting for " + prefix + " from replica " + index
                    + " tenant=" + tenant.companyId() + "; output=" + lines
                    + "; exit=" + (process.isAlive() ? "running" : process.exitValue()));
        }

        private String field(String line, String name) {
            int start = line.indexOf(name);
            if (start < 0) {
                throw new AssertionError("Missing " + name + " in scheduler result: " + line);
            }
            return line.substring(start + name.length()).split(" ")[0];
        }

        private void release() {
            try {
                Files.writeString(releaseFile, "release", StandardCharsets.UTF_8);
            } catch (IOException exception) {
                throw new IllegalStateException("Could not release synchronized workload workers", exception);
            }
        }

        private String output() {
            return "replica=" + index + " tenant=" + tenant.companyId() + " output=" + lines;
        }

        private String identity() {
            return identity;
        }

        private long cpuTimeNanos() {
            return cpuTimeNanos;
        }

        private void stop() {
            if (process.isAlive()) {
                process.destroyForcibly();
                try {
                    process.waitFor(30, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            }
            try {
                Files.deleteIfExists(releaseFile);
                Files.deleteIfExists(directory);
            } catch (IOException exception) {
                throw new IllegalStateException("Could not clean workload worker barrier files", exception);
            }
        }
    }
}
