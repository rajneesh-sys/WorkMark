package com.workmark.company.service;

import com.workmark.common.exception.ApiException;
import com.workmark.auth.entity.UserRole;
import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.company.dto.CompanyRequest;
import com.workmark.company.dto.CompanyView;
import com.workmark.company.entity.Company;
import com.workmark.company.entity.CompanyStatus;
import com.workmark.company.repository.CompanyRepository;
import com.workmark.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.time.DateTimeException;
import java.time.ZoneId;

@Service
public class CompanyService {
    private final CompanyRepository companies;
    private final CompanyStatusHistoryWriter statusHistory;
    private final UserAccountRepository users;

    public CompanyService(CompanyRepository companies, CompanyStatusHistoryWriter statusHistory,
                          UserAccountRepository users) {
        this.companies = companies;
        this.statusHistory = statusHistory;
        this.users = users;
    }

    @Transactional(readOnly = true)
    public CompanyView get(UUID companyId) { return view(find(companyId)); }

    @Transactional
    public CompanyView update(UUID companyId, CompanyRequest request) {
        Company company = find(companyId);
        if (!company.getEmail().equalsIgnoreCase(request.email())
                && companies.existsByEmailIgnoreCase(request.email())) {
            throw new ApiException(HttpStatus.CONFLICT, "Company email is already in use");
        }
        String timeZoneId = request.timeZoneId() == null ? company.getTimeZoneId() : request.timeZoneId();
        validateTimeZone(timeZoneId);
        company.update(request.companyName(), request.email(), request.phone(), request.address(), timeZoneId);
        return view(company);
    }

    @Transactional
    public CompanyView setStatus(UUID companyId, CompanyStatus status, String reason, CurrentUser actor) {
        return transition(companyId, status, reason, actor, null);
    }

    @Transactional
    public CompanyView transition(UUID companyId, CompanyStatus status, String reason, CurrentUser actor,
                                  CompanyStatus requiredPrevious) {
        if (actor.getRole() != UserRole.SUPER_ADMIN || actor.getCompanyId() != null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a Super Admin can change company status");
        }
        Company company = companies.findForUpdateById(companyId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Company not found"));
        CompanyStatus previous = company.getStatus();
        if (requiredPrevious != null && previous != requiredPrevious) {
            throw new ApiException(HttpStatus.CONFLICT, "Unsupported company status transition");
        }
        if (reason == null || reason.isBlank() || reason.length() > 1000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A reason of at most 1000 characters is required");
        }
        boolean allowed = switch (previous) {
            case ACTIVE -> status == CompanyStatus.INACTIVE || status == CompanyStatus.ARCHIVED;
            case INACTIVE -> status == CompanyStatus.ACTIVE || status == CompanyStatus.ARCHIVED;
            case ARCHIVED -> status == CompanyStatus.INACTIVE;
        };
        if (!allowed) {
            throw new ApiException(HttpStatus.CONFLICT, "Unsupported company status transition");
        }
        if (status != CompanyStatus.ACTIVE) users.invalidateCompanyTokens(companyId);
        statusHistory.record(companyId, actor.getId(), previous, status, reason.trim());
        company.setStatus(status);
        return view(company);
    }

    private Company find(UUID id) {
        return companies.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Company not found"));
    }
    private CompanyView view(Company c) {
        return new CompanyView(c.getId(), c.getCompanyName(), c.getEmail(), c.getPhone(), c.getAddress(),
                c.getTimeZoneId(), c.getStatus(), c.getCreatedAt(), c.getUpdatedAt());
    }

    private void validateTimeZone(String timeZoneId) {
        try {
            ZoneId.of(timeZoneId);
        } catch (DateTimeException | NullPointerException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Company timeZoneId must be a valid IANA timezone");
        }
    }
}
