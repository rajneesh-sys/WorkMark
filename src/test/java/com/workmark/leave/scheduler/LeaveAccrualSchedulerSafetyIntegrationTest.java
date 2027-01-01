package com.workmark.leave.scheduler;

import com.workmark.auth.entity.UserAccount;
import com.workmark.auth.entity.UserRole;
import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.company.entity.Company;
import com.workmark.company.repository.CompanyRepository;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.repository.EmployeeRepository;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeaveBalanceOperationRepository;
import com.workmark.testing.CloseTestContextAfterClass;
import com.workmark.testing.PostgresTestDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import java.time.LocalDate;
import java.util.UUID;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@SpringBootTest(properties = "app.jwt.secret=leave-accrual-scheduler-integration-secret-32-characters")
@CloseTestContextAfterClass
class LeaveAccrualSchedulerSafetyIntegrationTest {
    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.registerProperties(registry,
                LeaveAccrualSchedulerSafetyIntegrationTest.class);
    }

    @Autowired CompanyRepository companies;
    @Autowired EmployeeRepository employees;
    @Autowired UserAccountRepository users;
    @Autowired LeaveAccrualTenantControlRepository controls;
    @Autowired LeaveBalanceOperationRepository operations;
    @Autowired LeaveAccrualScheduler scheduler;
    @Autowired LeaveAccrualSchedulerProperties properties;
    @Autowired LeaveAccrualTenantClaimService claims;
    @Autowired JdbcTemplate jdbc;

    private Company company;
    private Employee employee;
    private UserAccount actor;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString();
        company = companies.save(new Company("Accrual " + suffix, suffix + "@example.com", null, null));
        employee = employees.save(new Employee(company.getId(), "EA-" + suffix, "Accrual", "Employee",
                "accrual-" + suffix + "@example.com", null, null, null, null,
                LocalDate.now().minusMonths(6)));
        actor = users.save(new UserAccount(company.getId(), "Accrual Admin",
                "accrual-admin-" + suffix + "@example.com", "stored-hash", UserRole.HR));
    }

    @Test
    void disabledModeProducesNoRunOrLedgerMutation() {
        properties.setMode(LeaveAccrualProcessingMode.DISABLED);
        long operationsBefore = operations.count();

        LeaveAccrualSchedulerRun result = scheduler.processPendingRun();

        assertEquals(null, result);
        assertEquals(operationsBefore, operations.count());
    }

    @Test
    void dryRunProducesNoLedgerMutationOrAccrualCompletion() {
        properties.setMode(LeaveAccrualProcessingMode.DRY_RUN);
        controls.saveAndFlush(new LeaveAccrualTenantControl(company.getId(),
                LeaveAccrualProcessingMode.DRY_RUN,
                "Isolated PostgreSQL dry-run test", actor.getId(), java.time.Instant.now()));
        long operationsBefore = operations.count();

        LeaveAccrualSchedulerRun result = scheduler.processPendingRun();

        assertNotNull(result);
        assertEquals(LeaveAccrualRunStatus.COMPLETED, result.getStatus());
        assertEquals(operationsBefore, operations.count());
    }

    @Test
    void twoIndependentWorkerTransactionsOnlyClaimOneTenantAndStaleWorkerCannotRenew() throws Exception {
        controls.saveAndFlush(new LeaveAccrualTenantControl(company.getId(),
                LeaveAccrualProcessingMode.DRY_RUN,
                "Independent replica lease test", actor.getId(), Instant.now()));
        jdbc.update("""
                insert into leave_accrual_tenant_claims
                    (company_id, created_at, updated_at)
                values (?, ?, ?)
                on conflict (company_id) do update set updated_at = excluded.updated_at
                """, company.getId(), Timestamp.from(Instant.now()), Timestamp.from(Instant.now()));

        UUID runA = UUID.randomUUID();
        UUID runB = UUID.randomUUID();
        jdbc.update("""
                insert into leave_accrual_scheduler_runs
                    (id, processing_mode, node_id, status, started_at, created_at, updated_at)
                values (?, 'DRY_RUN', 'replica-a', 'RUNNING', ?, ?, ?),
                       (?, 'DRY_RUN', 'replica-b', 'RUNNING', ?, ?, ?)
                """, runA, Timestamp.from(Instant.now()), Timestamp.from(Instant.now()),
                Timestamp.from(Instant.now()), runB, Timestamp.from(Instant.now()),
                Timestamp.from(Instant.now()), Timestamp.from(Instant.now()));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<List<UUID>> workerA = workers.submit(() -> {
                ready.countDown();
                start.await(10, TimeUnit.SECONDS);
                return claims.claim(runA, Instant.now(), 10);
            });
            Future<List<UUID>> workerB = workers.submit(() -> {
                ready.countDown();
                start.await(10, TimeUnit.SECONDS);
                return claims.claim(runB, Instant.now(), 10);
            });
            assertEquals(true, ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            List<UUID> a = workerA.get(20, TimeUnit.SECONDS);
            List<UUID> b = workerB.get(20, TimeUnit.SECONDS);

            Set<UUID> claimedA = new HashSet<>(a);
            Set<UUID> claimedB = new HashSet<>(b);
            assertEquals(false, claimedA.stream().anyMatch(claimedB::contains));
            UUID owner = a.isEmpty() ? runB : runA;
            UUID stale = owner.equals(runA) ? runB : runA;
            jdbc.update("""
                    update leave_accrual_tenant_claims
                    set lease_expires_at = ?, row_version = row_version + 1, updated_at = ?
                    where company_id = ?
                    """, Timestamp.from(Instant.now().minusSeconds(1)), Timestamp.from(Instant.now()),
                    company.getId());
            assertEquals(false, claims.renew(stale, company.getId(), Instant.now()));

            List<UUID> recovered = claims.claim(owner, Instant.now(), 10);
            assertEquals(true, recovered.contains(company.getId()));
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void executeRemainsBlockedByGlobalAndTenantRolloutControls() {
        properties.setMode(LeaveAccrualProcessingMode.EXECUTE);
        controls.saveAndFlush(new LeaveAccrualTenantControl(company.getId(),
                LeaveAccrualProcessingMode.EXECUTE,
                "Execution attempt in isolated test", actor.getId(), java.time.Instant.now()));
        long operationsBefore = operations.count();

        LeaveAccrualSchedulerRun result = scheduler.processPendingRun();

        assertNotNull(result);
        assertEquals(operationsBefore, operations.count());
        assertEquals(0, result.getPostedOperations());
    }
}
