package com.workmark.employee.entity;

import com.workmark.common.entity.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "employee_employment_history")
public class EmployeeEmploymentEvent extends AuditedEntity {
    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 32, updatable = false)
    private EmploymentEventType eventType;

    @Column(name = "effective_on", nullable = false, updatable = false)
    private LocalDate effectiveOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "previous_status", length = 20, updatable = false)
    private EmployeeStatus previousStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "new_status", length = 20, updatable = false)
    private EmployeeStatus newStatus;

    @Column(name = "previous_joining_date", updatable = false)
    private LocalDate previousJoiningDate;

    @Column(name = "new_joining_date", updatable = false)
    private LocalDate newJoiningDate;

    @Column(name = "actor_id", nullable = false, updatable = false)
    private UUID actorId;

    @Column(nullable = false, length = 1000, updatable = false)
    private String reason;

    protected EmployeeEmploymentEvent() {}

    public EmployeeEmploymentEvent(UUID companyId, UUID employeeId, EmploymentEventType eventType,
                                   LocalDate effectiveOn, EmployeeStatus previousStatus,
                                   EmployeeStatus newStatus, LocalDate previousJoiningDate,
                                   LocalDate newJoiningDate, UUID actorId, String reason) {
        this.id = UUID.randomUUID();
        this.companyId = companyId;
        this.employeeId = employeeId;
        this.eventType = eventType;
        this.effectiveOn = effectiveOn;
        this.previousStatus = previousStatus;
        this.newStatus = newStatus;
        this.previousJoiningDate = previousJoiningDate;
        this.newJoiningDate = newJoiningDate;
        this.actorId = actorId;
        this.reason = reason;
    }

    public UUID getId() { return id; }
    public UUID getCompanyId() { return companyId; }
    public UUID getEmployeeId() { return employeeId; }
    public EmploymentEventType getEventType() { return eventType; }
    public LocalDate getEffectiveOn() { return effectiveOn; }
    public EmployeeStatus getPreviousStatus() { return previousStatus; }
    public EmployeeStatus getNewStatus() { return newStatus; }
    public LocalDate getPreviousJoiningDate() { return previousJoiningDate; }
    public LocalDate getNewJoiningDate() { return newJoiningDate; }
    public UUID getActorId() { return actorId; }
    public String getReason() { return reason; }

    public enum EmploymentEventType {
        HIRED,
        DEACTIVATED,
        REACTIVATED,
        JOINING_DATE_CORRECTED
    }
}
