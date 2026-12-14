package com.workmark.holiday.security;

import com.workmark.common.exception.ApiException;
import com.workmark.security.CurrentTenant;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class HolidaySecurityContext {
    private final CurrentTenant tenant;

    public HolidaySecurityContext(CurrentTenant tenant) {
        this.tenant = tenant;
    }

    public UUID getCurrentUserId() {
        UUID userId = tenant.user().getId();
        if (userId == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Authentication is required");
        }
        return userId;
    }

    public void requireCompany(UUID companyId) {
        if (!tenant.companyId().equals(companyId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "This operation is not available for this company");
        }
    }
}
