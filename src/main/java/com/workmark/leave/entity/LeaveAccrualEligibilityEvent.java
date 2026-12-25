package com.workmark.leave.entity;

import com.workmark.common.entity.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.util.UUID;

@Entity
@Immutable
@Table(name = "leave_accrual_eligibility_events")
public class LeaveAccrualEligibilityEvent extends AuditedEntity {
    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "leave_type", nullable = false, length = 20, updatable = false)
    private LeaveType leaveType;

    @Enumerated(EnumType.STRING)
    @Column(name = "previous_status", length = 24, updatable = false)
    private LeaveAccrualEligibilityStatus previousStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "new_status", nullable = false, length = 24, updatable = false)
    private LeaveAccrualEligibilityStatus newStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24, updatable = false)
    private LeaveAccrualEligibilitySource source;

    @Column(name = "actor_id", updatable = false)
    private UUID actorId;

    @Column(nullable = false, length = 1000, updatable = false)
    private String reason;

    protected LeaveAccrualEligibilityEvent() {}

    public LeaveAccrualEligibilityEvent(UUID companyId, UUID employeeId, LeaveType leaveType,
                                        LeaveAccrualEligibilityStatus previousStatus,
                                        LeaveAccrualEligibilityStatus newStatus,
                                        LeaveAccrualEligibilitySource source,
                                        UUID actorId, String reason) {
        this.id = UUID.randomUUID();
        this.companyId = companyId;
        this.employeeId = employeeId;
        this.leaveType = leaveType;
        this.previousStatus = previousStatus;
        this.newStatus = newStatus;
        this.source = source;
        this.actorId = actorId;
        this.reason = reason;
    }

    public UUID getId() { return id; }
    public UUID getCompanyId() { return companyId; }
    public UUID getEmployeeId() { return employeeId; }
    public LeaveType getLeaveType() { return leaveType; }
    public LeaveAccrualEligibilityStatus getPreviousStatus() { return previousStatus; }
    public LeaveAccrualEligibilityStatus getNewStatus() { return newStatus; }
    public LeaveAccrualEligibilitySource getSource() { return source; }
    public UUID getActorId() { return actorId; }
    public String getReason() { return reason; }
}
