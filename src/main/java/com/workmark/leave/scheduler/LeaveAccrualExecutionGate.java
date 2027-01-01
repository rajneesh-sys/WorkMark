package com.workmark.leave.scheduler;

import com.workmark.company.entity.Company;
import com.workmark.company.entity.CompanyStatus;
import com.workmark.company.repository.CompanyRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Fail-closed resolution of the mode a tenant may be processed in. Every input must agree:
 * configured mode, tenant control row, company lifecycle status and — for EXECUTE only — the
 * V25 database rollout gate. Any missing or disagreeing input yields DISABLED.
 */
@Component
public class LeaveAccrualExecutionGate {
    private final LeaveAccrualSchedulerProperties properties;
    private final LeaveAccrualTenantControlRepository controls;
    private final CompanyRepository companies;
    private final JdbcTemplate jdbc;

    public LeaveAccrualExecutionGate(LeaveAccrualSchedulerProperties properties,
                                     LeaveAccrualTenantControlRepository controls,
                                     CompanyRepository companies, JdbcTemplate jdbc) {
        this.properties = properties;
        this.controls = controls;
        this.companies = companies;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Decision evaluate(UUID companyId) {
        return evaluate(companyId, properties.getMode());
    }

    @Transactional(readOnly = true)
    public Decision evaluate(UUID companyId, LeaveAccrualProcessingMode configuredMode) {
        if (configuredMode == null || configuredMode == LeaveAccrualProcessingMode.DISABLED) {
            return Decision.disabled(LeaveAccrualReasonCode.TENANT_CONTROL_DISABLED, null);
        }
        Optional<Company> company = companies.findById(companyId);
        if (company.isEmpty() || company.get().getStatus() != CompanyStatus.ACTIVE) {
            return Decision.disabled(LeaveAccrualReasonCode.COMPANY_NOT_ACTIVE, null);
        }
        Optional<LeaveAccrualTenantControl> control = controls.findById(companyId);
        if (control.isEmpty() || control.get().getProcessingMode() == LeaveAccrualProcessingMode.DISABLED) {
            return Decision.disabled(LeaveAccrualReasonCode.TENANT_CONTROL_DISABLED, control.orElse(null));
        }
        LeaveAccrualProcessingMode effective = LeaveAccrualProcessingMode.min(configuredMode,
                control.get().getProcessingMode());
        if (effective == LeaveAccrualProcessingMode.EXECUTE && !globalRolloutEnabled()) {
            return Decision.disabled(LeaveAccrualReasonCode.GLOBAL_ROLLOUT_GATE_CLOSED, control.get());
        }
        return new Decision(effective, null, control.get());
    }

    public boolean globalRolloutEnabled() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select automatic_allocation_enabled from leave_accrual_rollout_configuration where id = 1",
                Boolean.class));
    }

    public record Decision(LeaveAccrualProcessingMode mode, LeaveAccrualReasonCode blockedReason,
                           LeaveAccrualTenantControl control) {
        static Decision disabled(LeaveAccrualReasonCode reason, LeaveAccrualTenantControl control) {
            return new Decision(LeaveAccrualProcessingMode.DISABLED, reason, control);
        }

        public boolean allowed() {
            return mode != LeaveAccrualProcessingMode.DISABLED;
        }

        public UUID authorizedActor() {
            return control == null ? null : control.getAuthorizedBy();
        }
    }
}
