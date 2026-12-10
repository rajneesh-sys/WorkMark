package com.workmark.reporting;

import com.workmark.common.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Component
class ExportLimiter {
    private final ExportProperties properties;
    private final Map<UUID, Integer> tenants = new HashMap<>();
    private int total;

    ExportLimiter(ExportProperties properties) {
        this.properties = properties;
    }

    synchronized void acquire(UUID companyId) {
        int tenantCount = tenants.getOrDefault(companyId, 0);
        if (total >= properties.getMaxConcurrentGlobal()
                || tenantCount >= properties.getMaxConcurrentPerTenant()) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Export capacity is temporarily unavailable");
        }
        total++;
        tenants.put(companyId, tenantCount + 1);
    }

    synchronized void release(UUID companyId) {
        int tenantCount = tenants.getOrDefault(companyId, 0);
        if (tenantCount < 1 || total < 1) throw new IllegalStateException("Export permit not held");
        if (tenantCount == 1) tenants.remove(companyId);
        else tenants.put(companyId, tenantCount - 1);
        total--;
    }
}
