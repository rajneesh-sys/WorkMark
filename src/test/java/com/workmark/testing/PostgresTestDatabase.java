package com.workmark.testing;

import org.springframework.test.context.DynamicPropertyRegistry;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public final class PostgresTestDatabase {
    private static final String JDBC_PREFIX = "jdbc:postgresql://";
    private static final String URL_VARIABLE = "WORKMARK_TEST_POSTGRES_URL";
    private static final String USER_VARIABLE = "WORKMARK_TEST_POSTGRES_USERNAME";
    private static final String PASSWORD_VARIABLE = "WORKMARK_TEST_POSTGRES_PASSWORD";
    private static final ConcurrentMap<Class<?>, Database> DATABASES = new ConcurrentHashMap<>();

    private PostgresTestDatabase() {}

    public static void registerProperties(DynamicPropertyRegistry registry, Class<?> testClass) {
        Database database = forClass(testClass);
        registry.add("spring.datasource.url", database::jdbcUrl);
        registry.add("spring.datasource.username", database::username);
        registry.add("spring.datasource.password", database::password);
    }

    public static Database forClass(Class<?> testClass) {
        return DATABASES.computeIfAbsent(testClass, PostgresTestDatabase::createDatabase);
    }

    public static void dropDatabase(Class<?> testClass) {
        Database database = DATABASES.get(testClass);
        if (database == null) {
            return;
        }
        Settings settings = settingsFrom(System.getenv());
        String databaseName = databaseNameFromUrl(database.jdbcUrl());
        try (Connection connection = DriverManager.getConnection(
                settings.url(), settings.username(), settings.password());
             Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE \"" + databaseName + "\"");
            DATABASES.remove(testClass, database);
        } catch (SQLException exception) {
            throw new IllegalStateException(
                    "Unable to drop the isolated PostgreSQL database for " + testClass.getSimpleName(),
                    exception);
        }
    }

    static Settings settingsFrom(Map<String, String> environment) {
        String url = required(environment, URL_VARIABLE);
        String username = required(environment, USER_VARIABLE);
        String password = required(environment, PASSWORD_VARIABLE);
        if (!url.startsWith(JDBC_PREFIX) || databasePathStart(url) < 0) {
            throw new IllegalStateException(URL_VARIABLE + " must be a PostgreSQL JDBC URL with a database name.");
        }
        return new Settings(url, username, password);
    }

    private static Database createDatabase(Class<?> testClass) {
        Settings settings = settingsFrom(System.getenv());
        String databaseName = databaseName(testClass);
        String databaseUrl = withDatabase(settings.url(), databaseName);
        try {
            try (Connection connection = DriverManager.getConnection(
                    settings.url(), settings.username(), settings.password());
                 Statement statement = connection.createStatement()) {
                statement.execute("CREATE DATABASE \"" + databaseName + "\"");
            }
            try (Connection connection = DriverManager.getConnection(
                    databaseUrl, settings.username(), settings.password());
                 Statement statement = connection.createStatement()) {
                statement.execute("CREATE EXTENSION IF NOT EXISTS btree_gist");
            }
            return new Database(databaseUrl, settings.username(), settings.password());
        } catch (SQLException exception) {
            dropDatabase(settings, databaseName, exception);
            throw new IllegalStateException(
                    "Unable to initialize the isolated PostgreSQL database for "
                            + testClass.getSimpleName()
                            + ". Verify the test service is ready and the configured user can create databases.",
                    exception);
        }
    }

    private static void dropDatabase(Settings settings, String databaseName, SQLException setupFailure) {
        try (Connection connection = DriverManager.getConnection(
                settings.url(), settings.username(), settings.password());
             Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS \"" + databaseName + "\"");
        } catch (SQLException cleanupFailure) {
            setupFailure.addSuppressed(cleanupFailure);
        }
    }

    private static String databaseName(Class<?> testClass) {
        String classPart = testClass.getSimpleName()
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "_");
        if (classPart.length() > 38) {
            classPart = classPart.substring(0, 38);
        }
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        return "wm_test_" + classPart + "_" + suffix;
    }

    private static String withDatabase(String url, String databaseName) {
        int pathStart = databasePathStart(url);
        int queryStart = url.indexOf('?', pathStart);
        String query = queryStart < 0 ? "" : url.substring(queryStart);
        return url.substring(0, pathStart + 1) + databaseName + query;
    }

    private static String databaseNameFromUrl(String url) {
        int pathStart = databasePathStart(url);
        int databaseStart = pathStart + 1;
        int queryStart = url.indexOf('?', databaseStart);
        int databaseEnd = queryStart < 0 ? url.length() : queryStart;
        return url.substring(databaseStart, databaseEnd);
    }

    private static int databasePathStart(String url) {
        int pathStart = url.indexOf('/', JDBC_PREFIX.length());
        if (pathStart < 0) {
            return -1;
        }
        int queryStart = url.indexOf('?', pathStart);
        int pathEnd = queryStart < 0 ? url.length() : queryStart;
        return pathStart + 1 < pathEnd ? pathStart : -1;
    }

    private static String required(Map<String, String> environment, String name) {
        String value = environment.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    "PostgreSQL integration tests require " + URL_VARIABLE + ", "
                            + USER_VARIABLE + ", and " + PASSWORD_VARIABLE
                            + ". Start the local service with scripts/test-postgres.ps1 or configure a dedicated test database.");
        }
        return value;
    }

    record Settings(String url, String username, String password) {}

    public record Database(String jdbcUrl, String username, String password) {}
}
