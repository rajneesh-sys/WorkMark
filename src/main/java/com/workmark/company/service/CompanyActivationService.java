package com.workmark.company.service;

import com.workmark.auth.entity.UserAccount;
import com.workmark.auth.entity.UserRole;
import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.auth.service.AccountTokenDelivery;
import com.workmark.auth.service.AccountTokenOutbox;
import com.workmark.auth.service.ActivationTokenService;
import com.workmark.common.exception.ApiException;
import com.workmark.company.entity.CompanyStatus;
import com.workmark.company.repository.CompanyRepository;
import com.workmark.security.CurrentUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Service
public class CompanyActivationService {
    private final CompanyRepository companies;
    private final UserAccountRepository users;
    private final ActivationTokenService tokens;
    private final AccountTokenOutbox outbox;
    private final AccountTokenDelivery delivery;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Duration cooldown;

    public CompanyActivationService(CompanyRepository companies, UserAccountRepository users,
                                    ActivationTokenService tokens, AccountTokenOutbox outbox, AccountTokenDelivery delivery,
                                    JdbcTemplate jdbc, Clock clock,
                                    @Value("${app.auth.activation-resend-cooldown:PT60S}") Duration cooldown) {
        if (cooldown == null || cooldown.isZero() || cooldown.isNegative()) {
            throw new IllegalArgumentException("Activation resend cooldown must be positive");
        }
        this.companies = companies;
        this.users = users;
        this.tokens = tokens;
        this.outbox = outbox;
        this.delivery = delivery;
        this.jdbc = jdbc;
        this.clock = clock;
        this.cooldown = cooldown;
    }

    @Transactional
    public void resend(UUID companyId, CurrentUser actor) {
        if (actor.getRole() != UserRole.SUPER_ADMIN || actor.getCompanyId() != null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a Super Admin can resend activation");
        }
        if (delivery.exposesDevelopmentToken()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SMTP delivery must be enabled for activation resend");
        }
        var company = companies.findForUpdateById(companyId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Company not found"));
        if (company.getStatus() != CompanyStatus.ACTIVE) {
            throw new ApiException(HttpStatus.CONFLICT, "Company must be active");
        }
        var admins = users.findCompanyAdminsForUpdate(companyId);
        if (admins.size() != 1) {
            throw new ApiException(HttpStatus.CONFLICT, "Company must have exactly one administrator");
        }
        UserAccount admin = admins.get(0);
        if (admin.isActive() || admin.getActivationTokenHash() == null || admin.getPasswordHash() != null) {
            throw new ApiException(HttpStatus.CONFLICT, "Company administrator is not pending activation");
        }
        Instant now = clock.instant();
        if (admin.getActivationResentAt() != null && now.isBefore(admin.getActivationResentAt().plus(cooldown))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Activation resend cooldown is active");
        }
        var token = tokens.issue();
        admin.resendActivation(token.hash(), token.expiresAt(), now);
        outbox.enqueue(admin.getEmail(), admin.getDisplayName(), token.value(), token.expiresAt(),
                AccountTokenDelivery.Purpose.PASSWORD_SETUP);
        jdbc.update("""
                INSERT INTO company_activation_resend_history(id, company_id, account_id, actor_id, occurred_at)
                VALUES (?, ?, ?, ?, ?)
                """, UUID.randomUUID(), companyId, admin.getId(), actor.getId(), Timestamp.from(now));
    }
}
