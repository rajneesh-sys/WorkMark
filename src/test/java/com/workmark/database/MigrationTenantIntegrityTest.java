package com.workmark.database;

import com.workmark.testing.PostgresTestDatabase;
import com.workmark.testing.PostgresTestDatabaseCleanupExtension;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(PostgresTestDatabaseCleanupExtension.class)
class MigrationTenantIntegrityTest {
    private static final PostgresTestDatabase.Database POSTGRES =
            PostgresTestDatabase.forClass(MigrationTenantIntegrityTest.class);

    @Test
    void freshDatabaseMigratesToCurrentVersion() {
        Flyway flyway = Flyway.configure()
                .dataSource(POSTGRES.jdbcUrl(), POSTGRES.username(), POSTGRES.password())
                .schemas("fresh_install")
                .load();
        flyway.migrate();

        assertNotNull(flyway.info().current());
        assertEquals(0, flyway.info().pending().length);
    }

    @Test
    void populatedV17UpgradeAddsImmutableTenantScopedExportAudit() {
        String schema = "export_upgrade";
        Flyway old = Flyway.configure().dataSource(POSTGRES.jdbcUrl(), POSTGRES.username(), POSTGRES.password())
                .schemas(schema).target(MigrationVersion.fromVersion("17")).load();
        old.migrate();
        String jdbcUrl = POSTGRES.jdbcUrl();
        jdbcUrl += (jdbcUrl.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                jdbcUrl, POSTGRES.username(), POSTGRES.password());
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        UUID company = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        jdbc.update("""
                insert into export_upgrade.companies(id, company_name, email, status, created_at, updated_at)
                values (?, 'Company', ?, 'ACTIVE', now(), now())
                """, company, company + "@example.test");
        jdbc.update("""
                insert into export_upgrade.user_accounts(id, company_id, display_name, email, password_hash,
                    role, active, token_version, created_at, updated_at)
                values (?, ?, 'Actor', ?, 'hash', 'HR', true, 0, now(), now())
                """, actor, company, actor + "@example.test");
        Flyway upgraded = Flyway.configure()
                .dataSource(POSTGRES.jdbcUrl(), POSTGRES.username(), POSTGRES.password())
                .schemas(schema).load();
        upgraded.migrate();
        assertEquals(MigrationVersion.fromVersion("27"), upgraded.info().current().getVersion());
        UUID event = UUID.randomUUID();
        jdbc.update("""
                insert into export_upgrade.report_export_audit_events(id, request_id, company_id, actor_id, actor_role,
                    report_type, export_format, event_type, event_at)
                values (?, ?, ?, ?, 'HR', 'attendance-records', 'CSV', 'REQUESTED', now())
                """, event, UUID.randomUUID(), company, actor);
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update(
                "delete from export_upgrade.report_export_audit_events where id = ?", event));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update(
                "update export_upgrade.report_export_audit_events set row_count = 1 where id = ?", event));
        UUID foreignCompany = UUID.randomUUID();
        jdbc.update("""
                insert into export_upgrade.companies(id, company_name, email, status, created_at, updated_at)
                values (?, 'Other', ?, 'ACTIVE', now(), now())
                """, foreignCompany, foreignCompany + "@example.test");
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
                insert into export_upgrade.report_export_audit_events(id, request_id, company_id, actor_id, actor_role,
                    report_type, export_format, event_type, event_at)
                values (?, ?, ?, ?, 'HR', 'attendance-records', 'CSV', 'REQUESTED', now())
                """, UUID.randomUUID(), UUID.randomUUID(), foreignCompany, actor));
        assertEquals(2, jdbc.queryForObject("select count(*) from export_upgrade.companies", Integer.class));
    }

    @Test
    void leaveApproverConstraintIsTenantScopedAndAllowsNull() {
        Flyway existingDatabase = Flyway.configure()
                .dataSource(POSTGRES.jdbcUrl(), POSTGRES.username(), POSTGRES.password())
                .target(MigrationVersion.fromVersion("11"))
                .load();
        existingDatabase.migrate();
        assertEquals(MigrationVersion.fromVersion("11"), existingDatabase.info().current().getVersion());

        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                POSTGRES.jdbcUrl(), POSTGRES.username(), POSTGRES.password());
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        UUID companyA = UUID.randomUUID();
        UUID companyB = UUID.randomUUID();
        UUID employeeA = UUID.randomUUID();
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();
        UUID leaveA = UUID.randomUUID();

        jdbc.update("""
                insert into companies(id, company_name, email, status, created_at, updated_at)
                values (?, 'A', ?, 'ACTIVE', now(), now())
                """, companyA, "a-" + companyA + "@example.com");
        jdbc.update("""
                insert into companies(id, company_name, email, status, created_at, updated_at)
                values (?, 'B', ?, 'ACTIVE', now(), now())
                """, companyB, "b-" + companyB + "@example.com");
        jdbc.update("""
                insert into employees(id, company_id, employee_code, first_name, last_name, email,
                                      joining_date, status, created_at, updated_at)
                values (?, ?, 'E1', 'A', 'B', ?, current_date, 'ACTIVE', now(), now())
                """, employeeA, companyA, "employee-" + employeeA + "@example.com");
        jdbc.update("""
                insert into user_accounts(id, company_id, display_name, email, password_hash, role,
                                          active, token_version, created_at, updated_at)
                values (?, ?, 'A', ?, 'hash', 'HR', true, 0, now(), now())
                """, userA, companyA, "hr-" + userA + "@example.com");
        jdbc.update("""
                insert into user_accounts(id, company_id, display_name, email, password_hash, role,
                                          active, token_version, created_at, updated_at)
                values (?, ?, 'B', ?, 'hash', 'HR', true, 0, now(), now())
                """, userB, companyB, "hr-" + userB + "@example.com");
        jdbc.update("""
                insert into leave_requests(id, company_id, employee_id, leave_type, start_date, end_date,
                                           number_of_days, reason, status, approved_by, created_at, updated_at)
                values (?, ?, ?, 'CASUAL', current_date, current_date, 1, 'pending', 'PENDING', null, now(), now())
                """, leaveA, companyA, employeeA);

        Flyway upgradedDatabase = Flyway.configure()
                .dataSource(POSTGRES.jdbcUrl(), POSTGRES.username(), POSTGRES.password())
                .load();
        upgradedDatabase.migrate();

        assertTrue(upgradedDatabase.info().current().getVersion().compareTo(MigrationVersion.fromVersion("11")) > 0);
        assertEquals(0, upgradedDatabase.info().pending().length);
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM companies", Integer.class));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM user_accounts", Integer.class));
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM leave_requests WHERE id = ? AND approved_by IS NULL", Integer.class, leaveA));

        jdbc.update("""
                update leave_requests set approved_by = ?, status = 'APPROVED'
                where id = ? and company_id = ?
                """, userA, leaveA, companyA);

        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbc.update("""
                        update leave_requests set approved_by = ?, status = 'APPROVED'
                        where id = ? and company_id = ?
                        """, userB, leaveA, companyA));
    }

    @Test
    void v21UpgradePreservesLedgerAndBackfillsDisabledLeavePolicyVersion() {
        String schema = "leave_policy_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        Flyway old = Flyway.configure()
                .dataSource(POSTGRES.jdbcUrl(), POSTGRES.username(), POSTGRES.password())
                .schemas(schema)
                .target(MigrationVersion.fromVersion("21"))
                .load();
        old.migrate();

        String jdbcUrl = POSTGRES.jdbcUrl();
        jdbcUrl += (jdbcUrl.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                jdbcUrl, POSTGRES.username(), POSTGRES.password()));

        UUID company = UUID.randomUUID();
        UUID employee = UUID.randomUUID();
        UUID policy = UUID.randomUUID();
        UUID unpaidPolicy = UUID.randomUUID();
        UUID ledgerEntry = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        jdbc.update("""
                insert into companies(id, company_name, email, status, time_zone_id, created_at, updated_at)
                values (?, 'Leave Policy Company', ?, 'ACTIVE', 'UTC', now(), now())
                """, company, company + "@example.test");
        UUID otherCompany = UUID.randomUUID();
        jdbc.update("""
                insert into companies(id, company_name, email, status, time_zone_id, created_at, updated_at)
                values (?, 'Other Leave Policy Company', ?, 'ACTIVE', 'UTC', now(), now())
                """, otherCompany, otherCompany + "@example.test");
        UUID department = UUID.randomUUID();
        jdbc.update("""
                insert into departments(id, company_id, department_name, status, created_at, updated_at)
                values (?, ?, 'Company Department', 'ACTIVE', now(), now())
                """, department, company);
        UUID otherDepartment = UUID.randomUUID();
        jdbc.update("""
                insert into departments(id, company_id, department_name, status, created_at, updated_at)
                values (?, ?, 'Other Department', 'ACTIVE', now(), now())
                """, otherDepartment, otherCompany);
        jdbc.update("""
                insert into employees(id, company_id, employee_code, first_name, last_name, email,
                                      joining_date, status, created_at, updated_at)
                values (?, ?, 'E-1', 'Leave', 'Employee', ?, current_date, 'ACTIVE', now(), now())
                """, employee, company, employee + "@example.test");
        jdbc.update("""
                insert into user_accounts(id, company_id, display_name, email, password_hash,
                                          role, active, token_version, created_at, updated_at)
                values (?, ?, 'HR', ?, 'hash', 'HR', true, 0, now(), now())
                """, actor, company, actor + "@example.test");
        jdbc.update("""
                insert into leave_policies(id, company_id, leave_type, annual_allocation_days,
                                           carry_forward_limit_days, carry_forward_expiry_months,
                                           allow_negative_balance, active, created_at, updated_at)
                values (?, ?, 'CASUAL', 24.00, 5.00, 12, false, true, now(), now())
                """, policy, company);
        jdbc.update("""
                insert into leave_policies(id, company_id, leave_type, annual_allocation_days,
                                           carry_forward_limit_days, carry_forward_expiry_months,
                                           allow_negative_balance, active, created_at, updated_at)
                values (?, ?, 'UNPAID', 8.00, 5.00, 12, false, true, now(), now())
                """, unpaidPolicy, company);
        jdbc.update("""
                insert into leave_balance_entries(id, company_id, employee_id, leave_type, transaction_type,
                                                  delta_days, reason, effective_at, created_at, updated_at)
                values (?, ?, ?, 'CASUAL', 'ALLOCATION', 7.50, 'Existing manual credit',
                        now(), now(), now())
                """, ledgerEntry, company, employee);

        Flyway upgraded = Flyway.configure()
                .dataSource(POSTGRES.jdbcUrl(), POSTGRES.username(), POSTGRES.password())
                .schemas(schema)
                .load();
        upgraded.migrate();

        assertEquals(MigrationVersion.fromVersion("27"), upgraded.info().current().getVersion());
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from leave_balance_entries where id = ? and delta_days = 7.50",
                Integer.class, ledgerEntry));
        assertEquals(24.00, jdbc.queryForObject(
                "select annual_allocation_days from leave_policies where id = ?", Double.class, policy));
        assertEquals(8.00, jdbc.queryForObject(
                "select annual_allocation_days from leave_policies where id = ?", Double.class, unpaidPolicy));
        UUID policyVersion = jdbc.queryForObject(
                "select id from leave_policy_versions where leave_policy_id = ? and version = 1",
                UUID.class, policy);
        LocalDate effectiveFrom = jdbc.queryForObject(
                "select effective_from from leave_policy_versions where id = ?", LocalDate.class, policyVersion);
        assertEquals(24.00, jdbc.queryForObject(
                "select annual_entitlement_days from leave_policy_versions where id = ?",
                Double.class, policyVersion));
        assertEquals(false, jdbc.queryForObject(
                "select automatic_allocation_enabled from leave_policy_versions where id = ?",
                Boolean.class, policyVersion));
        assertEquals(12, jdbc.queryForObject(
                "select carry_forward_expiry_months from leave_policy_versions where id = ?",
                Integer.class, policyVersion));
        UUID unpaidPolicyVersion = jdbc.queryForObject(
                "select id from leave_policy_versions where leave_policy_id = ? and version = 1",
                UUID.class, unpaidPolicy);
        assertEquals(0.0, jdbc.queryForObject(
                "select annual_entitlement_days from leave_policy_versions where id = ?",
                Double.class, unpaidPolicyVersion));
        assertEquals(0.0, jdbc.queryForObject(
                "select carry_forward_limit_days from leave_policy_versions where id = ?",
                Double.class, unpaidPolicyVersion));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
                insert into leave_policy_versions(id, leave_policy_id, company_id, leave_type, version,
                                                  annual_entitlement_days, effective_from)
                values (?, ?, ?, 'UNPAID', 2, 1.00, ?)
                """, UUID.randomUUID(), unpaidPolicy, company, effectiveFrom));
        assertEquals(0, jdbc.queryForObject("select count(*) from employee_employment_periods", Integer.class));
        assertEquals(0, jdbc.queryForObject("select count(*) from employee_employment_history", Integer.class));

        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
                insert into leave_policy_versions(id, leave_policy_id, company_id, leave_type, version,
                                                  annual_entitlement_days, effective_from)
                values (?, ?, ?, 'CASUAL', 2, 10.00, ?)
                """, UUID.randomUUID(), policy, company, effectiveFrom));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
                update leave_policy_versions
                set annual_entitlement_days = 30.00
                where id = ?
                """, policyVersion));

        LocalDate nextVersionStart = effectiveFrom.plusDays(2);
        jdbc.update("update leave_policy_versions set effective_to = ? where id = ?",
                nextVersionStart.minusDays(1), policyVersion);
        UUID departmentPolicyVersion = UUID.randomUUID();
        jdbc.update("""
                insert into leave_policy_versions(id, leave_policy_id, company_id, leave_type, version,
                                                  annual_entitlement_days, effective_from,
                                                  eligibility_scope, eligibility_finalized, active)
                values (?, ?, ?, 'CASUAL', 2, 24.00, ?, 'DEPARTMENTS', false, false)
                """, departmentPolicyVersion, policy, company, nextVersionStart);
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
                update leave_policy_versions set active = true where id = ?
                """, departmentPolicyVersion));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
                update leave_policy_versions set automatic_allocation_enabled = true where id = ?
                """, departmentPolicyVersion));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
                insert into leave_policy_version_departments(policy_version_id, company_id, department_id)
                values (?, ?, ?)
                """, departmentPolicyVersion, company, otherDepartment));
        jdbc.update("""
                insert into leave_policy_version_departments(policy_version_id, company_id, department_id)
                values (?, ?, ?)
                """, departmentPolicyVersion, company, department);
        jdbc.update("""
                update leave_policy_versions set eligibility_finalized = true where id = ?
                """, departmentPolicyVersion);
        jdbc.update("update leave_policy_versions set active = true where id = ?", departmentPolicyVersion);
        jdbc.update("""
                update leave_policy_versions set automatic_allocation_enabled = true where id = ?
                """, departmentPolicyVersion);
        assertEquals(true, jdbc.queryForObject(
                "select automatic_allocation_enabled from leave_policy_versions where id = ?",
                Boolean.class, departmentPolicyVersion));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
                update leave_policy_versions set automatic_allocation_enabled = false where id = ?
                """, departmentPolicyVersion));
        assertEquals(true, jdbc.queryForObject(
                "select active from leave_policy_versions where id = ?", Boolean.class, departmentPolicyVersion));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
                insert into employee_employment_history(
                    id, company_id, employee_id, event_type, effective_on, previous_status, new_status,
                    actor_id, reason, created_at, updated_at)
                values (?, ?, ?, 'HIRED', ?, null, null, ?, 'Invalid hire status', now(), now())
                """, UUID.randomUUID(), company, employee, LocalDate.of(2025, 1, 1), actor));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
                insert into leave_policy_version_departments(policy_version_id, company_id, department_id)
                values (?, ?, ?)
                """, departmentPolicyVersion, company, UUID.randomUUID()));

        UUID periodId = UUID.randomUUID();
        jdbc.update("""
                insert into employee_employment_periods(id, company_id, employee_id, effective_from,
                                                        effective_to, recorded_by, reason, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, 'Initial employment period', now(), now())
                """, periodId, company, employee, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 2, 1), actor);
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
                insert into employee_employment_periods(id, company_id, employee_id, effective_from,
                                                        effective_to, recorded_by, reason, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, 'Overlapping employment period', now(), now())
                """, UUID.randomUUID(), company, employee, LocalDate.of(2025, 1, 31),
                LocalDate.of(2025, 2, 15), actor));

        UUID adjacentPeriod = UUID.randomUUID();
        jdbc.update("""
                insert into employee_employment_periods(id, company_id, employee_id, effective_from,
                                                        effective_to, recorded_by, reason, created_at, updated_at)
                values (?, ?, ?, ?, null, ?, 'Reactivation period', now(), now())
                """, adjacentPeriod, company, employee, LocalDate.of(2025, 2, 1), actor);
        UUID employmentEvent = UUID.randomUUID();
        jdbc.update("""
                insert into employee_employment_history(id, company_id, employee_id, event_type, effective_on,
                                                        previous_status, new_status, actor_id, reason,
                                                        created_at, updated_at)
                values (?, ?, ?, 'HIRED', ?, null, 'ACTIVE', ?, 'Hire', now(), now())
                """, employmentEvent, company, employee, LocalDate.of(2025, 1, 1), actor);
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update(
                "delete from employee_employment_history where id = ?", employmentEvent));
    }
}
