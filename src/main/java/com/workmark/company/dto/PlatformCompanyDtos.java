package com.workmark.company.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class PlatformCompanyDtos {
    private PlatformCompanyDtos() {}

    public record CompanyAdmin(UUID id, String name, String email, String activationStatus) {}

    public record CompanyDetails(UUID id, String companyName, String email, String phone, String address,
                                 String timeZoneId, String status, Instant createdAt, Instant updatedAt,
                                 CompanyAdmin companyAdmin, long employeeCount) {}

    public record Summary(long totalCompanies, long activeCompanies, long suspendedCompanies,
                          long archivedCompanies, long pendingAdminActivationCompanies) {}

    public record History(UUID id, UUID companyId, String previousStatus, String newStatus,
                          UUID actorId, Instant changedAt, String reason) {}

    public record LifecycleRequest(@NotBlank @Size(max = 1000) String reason) {}
}
