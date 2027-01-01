package com.workmark.company.service;

import com.workmark.common.exception.ApiException;
import com.workmark.company.dto.CompanyRequest;
import com.workmark.company.entity.Company;
import com.workmark.company.entity.CompanyStatus;
import com.workmark.company.repository.CompanyRepository;
import com.workmark.auth.entity.UserRole;
import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.security.CurrentUser;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class CompanyServiceTest {
    @Test
    void rejectsInvalidCompanyTimezone() {
        CompanyRepository companies = mock(CompanyRepository.class);
        UUID companyId = UUID.randomUUID();
        Company company = new Company("Acme", "acme@example.com", null, null);
        when(companies.findById(companyId)).thenReturn(Optional.of(company));
        CompanyService service = new CompanyService(companies, mock(CompanyStatusHistoryWriter.class),
                mock(UserAccountRepository.class), mock(org.springframework.jdbc.core.JdbcTemplate.class));

        ApiException error = assertThrows(ApiException.class, () -> service.update(companyId,
                new CompanyRequest("Acme", "acme@example.com", null, null, "Not/A-Timezone")));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertEquals("UTC", company.getTimeZoneId());
    }

    @Test
    void companyAdminCannotChangeCompanyStatusAtServiceLayer() {
        CompanyRepository companies = mock(CompanyRepository.class);
        CompanyService service = new CompanyService(companies, mock(CompanyStatusHistoryWriter.class),
                mock(UserAccountRepository.class), mock(org.springframework.jdbc.core.JdbcTemplate.class));
        UUID companyId = UUID.randomUUID();
        CurrentUser admin = new CurrentUser(UUID.randomUUID(), companyId, null, "admin@example.com",
                "hash", UserRole.COMPANY_ADMIN, 0);

        ApiException error = assertThrows(ApiException.class,
                () -> service.setStatus(companyId, com.workmark.company.entity.CompanyStatus.INACTIVE, "reason", admin));

        assertEquals(HttpStatus.FORBIDDEN, error.getStatus());
        verifyNoInteractions(companies);
    }

    @Test
    void archiveUsesPlatformActorAndBoundsGeneratedControlReason() {
        CompanyRepository companies = mock(CompanyRepository.class);
        CompanyStatusHistoryWriter history = mock(CompanyStatusHistoryWriter.class);
        org.springframework.jdbc.core.JdbcTemplate jdbc = mock(org.springframework.jdbc.core.JdbcTemplate.class);
        Company company = new Company("Acme", "acme@example.com", null, null);
        UUID companyId = company.getId();
        UUID actorId = UUID.randomUUID();
        String reason = "r".repeat(1000);
        when(companies.findForUpdateById(companyId)).thenReturn(Optional.of(company));
        CompanyService service = new CompanyService(companies, history,
                mock(UserAccountRepository.class), jdbc);
        CurrentUser actor = new CurrentUser(actorId, null, null, "admin@example.com",
                "hash", UserRole.SUPER_ADMIN, 0);

        service.transition(companyId, CompanyStatus.ARCHIVED, reason, actor, null);

        assertEquals(CompanyStatus.ARCHIVED, company.getStatus());
        verify(history).record(companyId, actorId, CompanyStatus.ACTIVE, CompanyStatus.ARCHIVED, reason);
        verify(jdbc).update(contains("insert into leave_accrual_tenant_controls"),
                eq(companyId), argThat(value -> value instanceof String text && text.length() <= 1000),
                eq(actorId), any(java.sql.Timestamp.class), any(java.sql.Timestamp.class),
                any(java.sql.Timestamp.class));
    }
}
