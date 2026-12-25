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

import java.time.LocalDate;
import java.util.UUID;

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
