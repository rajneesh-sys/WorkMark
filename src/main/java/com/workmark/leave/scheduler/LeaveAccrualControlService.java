package com.workmark.leave.scheduler;

import com.workmark.auth.entity.UserRole;
import com.workmark.common.exception.ApiException;
import com.workmark.employee.service.EmployeeAccessPolicy;
import com.workmark.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;

@Service
public class LeaveAccrualControlService {
    private final LeaveAccrualTenantControlRepository controls;
    private final LeaveAccrualTenantControlEventRepository events;
    private final LeaveAccrualTenantClaimService claims;
    private final EmployeeAccessPolicy accessPolicy;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public LeaveAccrualControlService(LeaveAccrualTenantControlRepository controls,
                                      LeaveAccrualTenantControlEventRepository events,
                                      LeaveAccrualTenantClaimService claims,
                                      EmployeeAccessPolicy accessPolicy,
                                      JdbcTemplate jdbc, Clock clock) {
        this.controls = controls;
        this.events = events;
        this.claims = claims;
        this.accessPolicy = accessPolicy;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public LeaveAccrualTenantControlView get(UUID companyId, CurrentUser actor) {
        requireCompanyStaff(companyId, actor);
        LeaveAccrualTenantControl control = controls.findById(companyId).orElse(null);
        return view(companyId, control);
    }

    @Transactional
    public LeaveAccrualTenantControlView setMode(UUID companyId, LeaveAccrualProcessingMode mode,
                                                  String reason, CurrentUser actor) {
        requireCompanyStaff(companyId, actor);
        if (mode == null || reason == null || reason.isBlank() || reason.length() > 1000) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "A valid mode and an audit reason of at most 1000 characters are required");
        }
        if (mode == LeaveAccrualProcessingMode.EXECUTE) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "EXECUTE mode is not authorized by this implementation phase");
        }
        LeaveAccrualTenantControl existing = controls.findForUpdate(companyId).orElse(null);
        LeaveAccrualProcessingMode previous = existing == null
                ? LeaveAccrualProcessingMode.DISABLED : existing.getProcessingMode();
        java.time.Instant now = clock.instant();
        LeaveAccrualTenantControl saved;
        if (existing == null) {
            saved = controls.saveAndFlush(new LeaveAccrualTenantControl(
                    companyId, mode, reason.trim(), actor.getId(), now));
        } else {
            existing.change(mode, reason.trim(), actor.getId(), now);
            saved = controls.saveAndFlush(existing);
        }
        events.saveAndFlush(new LeaveAccrualTenantControlEvent(
                companyId, previous, mode, actor.getId(), reason.trim(), now));
        if (mode == LeaveAccrualProcessingMode.DISABLED) {
            jdbc.update("""
                    update leave_accrual_tenant_claims
                    set lease_run_id = null, lease_expires_at = null, halted = true,
                        row_version = row_version + 1, updated_at = ?
                    where company_id = ?
                    """, Timestamp.from(now), companyId);
        } else {
            jdbc.update("""
                    update leave_accrual_tenant_claims
                    set halted = false, next_eligible_at = null,
                        row_version = row_version + 1, updated_at = ?
                    where company_id = ?
                    """, Timestamp.from(now), companyId);
        }
        return view(companyId, saved);
    }

    @Transactional
    public boolean resume(UUID companyId, CurrentUser actor) {
        requireCompanyStaff(companyId, actor);
        return claims.resume(companyId, clock.instant());
    }

    private void requireCompanyStaff(UUID companyId, CurrentUser actor) {
        accessPolicy.requireCompanyStaff(actor, companyId);
        if (actor.getRole() != UserRole.COMPANY_ADMIN && actor.getRole() != UserRole.HR) {
            throw new ApiException(HttpStatus.FORBIDDEN,
                    "Only company administrators or HR can manage leave accrual controls");
        }
    }

    private LeaveAccrualTenantControlView view(UUID companyId, LeaveAccrualTenantControl control) {
        LeaveAccrualProcessingMode mode = control == null
                ? LeaveAccrualProcessingMode.DISABLED : control.getProcessingMode();
        return new LeaveAccrualTenantControlView(companyId, mode,
                control == null ? null : control.getReason(),
                control == null ? null : control.getAuthorizedBy(),
                control == null ? null : control.getEffectiveAt());
    }

    public record LeaveAccrualTenantControlView(UUID companyId, LeaveAccrualProcessingMode mode,
                                                String reason, UUID authorizedBy,
                                                java.time.Instant effectiveAt) {}
}
