package com.workmark.database;

import com.workmark.testing.PostgresTestDatabase;
import com.workmark.testing.PostgresTestDatabaseCleanupExtension;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(PostgresTestDatabaseCleanupExtension.class)
class PasswordResetMigrationSafetyTest {
    private static final PostgresTestDatabase.Database POSTGRES =
            PostgresTestDatabase.forClass(PasswordResetMigrationSafetyTest.class);

    @Test
    void v17RefusesPendingProcessingAndExpiredLeaseWithoutModifyingData() {
        for (String state : new String[]{"PENDING", "PROCESSING", "EXPIRED_LEASE"}) {
            Fixture fixture = fixture();
            UUID id = UUID.randomUUID();
            insertV16Request(fixture.jdbc, id, state);
            fixture.jdbc.update("UPDATE password_reset_request_queue_state SET pending_count=1");
            Flyway upgrade = flyway(fixture.schema, null);
            FlywayException error = assertThrows(FlywayException.class, upgrade::migrate);
            assertTrue(error.getMessage().contains("Drain all pending and processing password reset requests"));
            assertEquals(1, fixture.jdbc.queryForObject(
                    "SELECT pending_count FROM password_reset_request_queue_state", Integer.class));
            assertEquals(1, fixture.jdbc.queryForObject("""
                    SELECT count(*) FROM password_reset_request_queue
                    WHERE id=? AND payload_nonce=decode('01','hex') AND payload_ciphertext=decode('02','hex')
                    """, Integer.class, id));
            assertEquals(MigrationVersion.fromVersion("16"), upgrade.info().current().getVersion());
            assertEquals(0, fixture.jdbc.queryForObject("""
                    SELECT count(*) FROM information_schema.columns
                    WHERE table_schema=? AND table_name='password_reset_request_queue' AND column_name='intake_snapshot'
                    """, Integer.class, fixture.schema));
        }
    }

    @Test
    void v16UpgradePreservesTerminalRowsAndRejectsLegacyEnqueue() {
        Fixture fixture = fixture();
        for (String state : new String[]{"COMPLETED", "EXPIRED", "FAILED"}) {
            fixture.jdbc.update("""
                    INSERT INTO password_reset_request_queue
                        (id, status, next_attempt_at, expires_at, created_at, updated_at)
                    VALUES (?, ?, now(), now(), now(), now())
                    """, UUID.randomUUID(), state);
        }
        Flyway upgrade = flyway(fixture.schema, null);
        upgrade.migrate();
        assertEquals(MigrationVersion.fromVersion("25"), upgrade.info().current().getVersion());
        assertEquals(3, fixture.jdbc.queryForObject("SELECT count(*) FROM password_reset_request_queue", Integer.class));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> new TransactionTemplate(new DataSourceTransactionManager(fixture.dataSource))
                        .executeWithoutResult(status -> {
                            fixture.jdbc.update("UPDATE password_reset_request_queue_state SET pending_count=pending_count+1");
                            insertV16Request(fixture.jdbc, UUID.randomUUID(), "PENDING");
                        }));
        assertEquals(0, fixture.jdbc.queryForObject(
                "SELECT pending_count FROM password_reset_request_queue_state", Integer.class));
        assertEquals(3, fixture.jdbc.queryForObject("SELECT count(*) FROM password_reset_request_queue", Integer.class));
    }

    @Test
    void attendanceStatusMigrationPreservesHistoricalRows() {
        Fixture fixture = fixture();
        flyway(fixture.schema, "19").migrate();
        UUID company = UUID.randomUUID();
        UUID employee = UUID.randomUUID();
        UUID record = UUID.randomUUID();
        fixture.jdbc.update("""
                insert into companies(id, company_name, email, created_at, updated_at)
                values (?, 'Company', 'company@example.test', now(), now())
                """, company);
        fixture.jdbc.update("""
                insert into employees(id, company_id, employee_code, first_name, last_name, email,
                    joining_date, created_at, updated_at)
                values (?, ?, 'E1', 'A', 'B', 'employee@example.test', date '2025-01-01', now(), now())
                """, employee, company);
        fixture.jdbc.update("""
                insert into attendance(id, company_id, employee_id, attendance_date, check_in_time, status,
                    created_at, updated_at)
                values (?, ?, ?, date '2026-01-01', timestamptz '2026-01-01 09:00:00+00', 'PRESENT', now(), now())
                """, record, company, employee);
        flyway(fixture.schema, null).migrate();
        assertEquals("PRESENT", fixture.jdbc.queryForObject(
                "select status from attendance where id = ?", String.class, record));
        fixture.jdbc.update("update attendance set status = 'IN_PROGRESS' where id = ?", record);
        assertEquals("IN_PROGRESS", fixture.jdbc.queryForObject(
                "select status from attendance where id = ?", String.class, record));
    }

    @Test
    void migrationLocksOutConcurrentLegacyEnqueueUntilCommit() throws Exception {
        Fixture fixture = fixture();
        String migration = new String(new ClassPathResource(
                "db/migration/V17__reset_request_transaction_visibility.sql").getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        CountDownLatch migrated = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var task = executor.submit(() -> new TransactionTemplate(new DataSourceTransactionManager(fixture.dataSource))
                    .executeWithoutResult(status -> {
                        fixture.jdbc.execute(migration);
                        migrated.countDown();
                        try {
                            if (!commit.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("Commit timed out");
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(exception);
                        }
                    }));
            try {
                assertTrue(migrated.await(20, TimeUnit.SECONDS));
                var error = assertThrows(org.springframework.dao.DataAccessException.class,
                        () -> new TransactionTemplate(new DataSourceTransactionManager(fixture.dataSource))
                                .executeWithoutResult(status -> {
                                    fixture.jdbc.execute("SET LOCAL lock_timeout='500ms'");
                                    fixture.jdbc.update(
                                            "UPDATE password_reset_request_queue_state SET pending_count=pending_count+1");
                                    insertV16Request(fixture.jdbc, UUID.randomUUID(), "PENDING");
                                }));
                assertInstanceOf(java.sql.SQLException.class, error.getRootCause());
                assertEquals("55P03", ((java.sql.SQLException) error.getRootCause()).getSQLState());
            } finally {
                commit.countDown();
            }
            task.get(20, TimeUnit.SECONDS);
        }
        assertEquals(0, fixture.jdbc.queryForObject(
                "SELECT pending_count FROM password_reset_request_queue_state", Integer.class));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> insertV16Request(fixture.jdbc, UUID.randomUUID(), "PENDING"));
    }

    @Test
    void migrationCannotPassAnAlreadyInflightLegacyEnqueue() throws Exception {
        Fixture fixture = fixture();
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var task = executor.submit(() -> new TransactionTemplate(new DataSourceTransactionManager(fixture.dataSource))
                    .executeWithoutResult(status -> {
                        fixture.jdbc.update("UPDATE password_reset_request_queue_state SET pending_count=pending_count+1");
                        insertV16Request(fixture.jdbc, UUID.randomUUID(), "PENDING");
                        inserted.countDown();
                        try {
                            if (!commit.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("Commit timed out");
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(exception);
                        }
                    }));
            try {
                assertTrue(inserted.await(20, TimeUnit.SECONDS));
                var error = assertThrows(org.springframework.dao.DataAccessException.class,
                        () -> new TransactionTemplate(new DataSourceTransactionManager(fixture.dataSource))
                                .executeWithoutResult(status -> fixture.jdbc.execute("""
                                        LOCK TABLE password_reset_request_queue_state,
                                            password_reset_request_queue IN ACCESS EXCLUSIVE MODE NOWAIT
                                        """)));
                assertInstanceOf(java.sql.SQLException.class, error.getRootCause());
                assertEquals("55P03", ((java.sql.SQLException) error.getRootCause()).getSQLState());
            } finally {
                commit.countDown();
            }
            task.get(20, TimeUnit.SECONDS);
        }
        assertThrows(FlywayException.class, () -> flyway(fixture.schema, null).migrate());
        assertEquals(1, fixture.jdbc.queryForObject("SELECT count(*) FROM password_reset_request_queue", Integer.class));
        assertEquals(1, fixture.jdbc.queryForObject(
                "SELECT pending_count FROM password_reset_request_queue_state", Integer.class));
    }

    private Fixture fixture() {
        String schema = "reset_migration_" + UUID.randomUUID().toString().replace("-", "");
        flyway(schema, "16").migrate();
        String url = POSTGRES.jdbcUrl() + (POSTGRES.jdbcUrl().contains("?") ? "&" : "?")
                + "currentSchema=" + schema;
        var dataSource = new DriverManagerDataSource(url, POSTGRES.username(), POSTGRES.password());
        return new Fixture(schema, dataSource, new JdbcTemplate(dataSource));
    }

    private Flyway flyway(String schema, String target) {
        var configuration = Flyway.configure()
                .dataSource(POSTGRES.jdbcUrl(), POSTGRES.username(), POSTGRES.password())
                .schemas(schema);
        if (target != null) configuration.target(MigrationVersion.fromVersion(target));
        return configuration.load();
    }

    private void insertV16Request(JdbcTemplate jdbc, UUID id, String state) {
        boolean processing = !state.equals("PENDING");
        jdbc.update("""
                INSERT INTO password_reset_request_queue
                    (id, payload_nonce, payload_ciphertext, status, lease_token, lease_until,
                     next_attempt_at, expires_at, created_at, updated_at)
                VALUES (?, decode('01','hex'), decode('02','hex'), ?, ?,
                        CASE WHEN ? = 'PENDING' THEN NULL
                             WHEN ? = 'EXPIRED_LEASE' THEN now()-interval '1 minute'
                             ELSE now()+interval '1 minute' END,
                        now(), now()+interval '1 hour', now(), now())
                """, id, processing ? "PROCESSING" : "PENDING", processing ? UUID.randomUUID() : null, state, state);
    }

    private record Fixture(String schema, DriverManagerDataSource dataSource, JdbcTemplate jdbc) {}
}
