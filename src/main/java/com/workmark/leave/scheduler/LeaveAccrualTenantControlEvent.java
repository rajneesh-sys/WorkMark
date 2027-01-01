package com.workmark.leave.scheduler;

import com.workmark.common.entity.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "leave_accrual_tenant_control_events")
public class LeaveAccrualTenantControlEvent extends AuditedEntity {
    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "previous_mode", length = 16, updatable = false)
    private LeaveAccrualProcessingMode previousMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "new_mode", nullable = false, length = 16, updatable = false)
    private LeaveAccrualProcessingMode newMode;

    @Column(name = "actor_id", updatable = false)
    private UUID actorId;

    @Column(name = "platform_actor_id", updatable = false)
    private UUID platformActorId;

    @Column(nullable = false, length = 1000, updatable = false)
    private String reason;

    @Column(name = "effective_at", nullable = false, updatable = false)
    private Instant effectiveAt;

    protected LeaveAccrualTenantControlEvent() {}

    public LeaveAccrualTenantControlEvent(UUID companyId, LeaveAccrualProcessingMode previousMode,
                                          LeaveAccrualProcessingMode newMode, UUID actorId, String reason,
                                          Instant effectiveAt) {
        this.id = UUID.randomUUID();
        this.companyId = companyId;
        this.previousMode = previousMode;
        this.newMode = newMode;
        this.actorId = actorId;
        this.platformActorId = null;
        this.reason = reason;
        this.effectiveAt = effectiveAt;
    }

    public UUID getId() { return id; }
    public UUID getCompanyId() { return companyId; }
    public LeaveAccrualProcessingMode getPreviousMode() { return previousMode; }
    public LeaveAccrualProcessingMode getNewMode() { return newMode; }
    public UUID getActorId() { return actorId; }
    public UUID getPlatformActorId() { return platformActorId; }
    public String getReason() { return reason; }
    public Instant getEffectiveAt() { return effectiveAt; }
}
