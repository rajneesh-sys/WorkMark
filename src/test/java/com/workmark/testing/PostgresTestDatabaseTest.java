package com.workmark.testing;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PostgresTestDatabaseTest {
    @Test
    void missingPostgresConfigurationFailsWithSetupInstructions() {
        IllegalStateException error = assertThrows(
                IllegalStateException.class,
                () -> PostgresTestDatabase.settingsFrom(Map.of()));

        assertTrue(error.getMessage().contains("scripts/test-postgres.ps1"));
    }

    @Test
    void nonPostgresJdbcUrlIsRejected() {
        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                PostgresTestDatabase.settingsFrom(Map.of(
                        "WORKMARK_TEST_POSTGRES_URL", "jdbc:h2:mem:test",
                        "WORKMARK_TEST_POSTGRES_USERNAME", "tester",
                        "WORKMARK_TEST_POSTGRES_PASSWORD", "test-only")));

        assertTrue(error.getMessage().contains("PostgreSQL JDBC URL"));
    }
}
