package com.workmark.leave.scheduler;

import com.workmark.common.entity.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "leave_accrual_tenant_controls")
public class LeaveAccrualTenantControl extends AuditedEntity {
    @Id
    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "processing_mode", nullable = false, length = 16)
    private LeaveAccrualProcessingMode processingMode;

    @Column(nullable = false, length = 1000)
    private String reason;

    @Column(name = "authorized_by")
    private UUID authorizedBy;

    @Column(name = "platform_authorized_by")
    private UUID platformAuthorizedBy;

    @Column(name = "effective_at", nullable = false)
    private Instant effectiveAt;

    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    protected LeaveAccrualTenantControl() {}

    public LeaveAccrualTenantControl(UUID companyId, LeaveAccrualProcessingMode processingMode, String reason,
                                     UUID authorizedBy, Instant effectiveAt) {
        this.companyId = companyId;
        this.processingMode = processingMode;
        this.reason = reason;
        this.authorizedBy = authorizedBy;
        this.platformAuthorizedBy = null;
        this.effectiveAt = effectiveAt;
    }

    public void change(LeaveAccrualProcessingMode mode, String reason, UUID authorizedBy, Instant effectiveAt) {
        this.processingMode = mode;
        this.reason = reason;
        this.authorizedBy = authorizedBy;
        this.platformAuthorizedBy = null;
        this.effectiveAt = effectiveAt;
    }

    public UUID getCompanyId() { return companyId; }
    public LeaveAccrualProcessingMode getProcessingMode() { return processingMode; }
    public String getReason() { return reason; }
    public UUID getAuthorizedBy() { return authorizedBy; }
    public UUID getPlatformAuthorizedBy() { return platformAuthorizedBy; }
    public Instant getEffectiveAt() { return effectiveAt; }
    public long getRowVersion() { return rowVersion; }
}
