package com.workmark.testing;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

public final class PostgresTestDatabaseCleanupExtension implements AfterAllCallback {
    @Override
    public void afterAll(ExtensionContext context) {
        PostgresTestDatabase.dropDatabase(context.getRequiredTestClass());
    }
}
