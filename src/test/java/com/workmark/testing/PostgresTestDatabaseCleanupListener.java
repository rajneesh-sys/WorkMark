package com.workmark.testing;

import org.springframework.core.Ordered;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;
import org.springframework.test.annotation.DirtiesContext.HierarchyMode;

public final class PostgresTestDatabaseCleanupListener implements TestExecutionListener, Ordered {
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public void afterTestClass(TestContext testContext) {
        testContext.markApplicationContextDirty(HierarchyMode.EXHAUSTIVE);
        PostgresTestDatabase.dropDatabase(testContext.getTestClass());
    }
}
