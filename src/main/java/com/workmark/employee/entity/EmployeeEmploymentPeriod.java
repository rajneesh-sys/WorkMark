package com.workmark.employee.entity;

import com.workmark.common.entity.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "employee_employment_periods")
public class EmployeeEmploymentPeriod extends AuditedEntity {
    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Column(name = "recorded_by", nullable = false, updatable = false)
    private UUID recordedBy;

    @Column(nullable = false, length = 1000, updatable = false)
    private String reason;

    protected EmployeeEmploymentPeriod() {}

    public EmployeeEmploymentPeriod(UUID companyId, UUID employeeId, LocalDate effectiveFrom,
                                    UUID recordedBy, String reason) {
        this.id = UUID.randomUUID();
        this.companyId = companyId;
        this.employeeId = employeeId;
        this.effectiveFrom = effectiveFrom;
        this.recordedBy = recordedBy;
        this.reason = reason;
    }

    public void closeOn(LocalDate effectiveTo) {
        if (this.effectiveTo != null || effectiveTo.isBefore(effectiveFrom)) {
            throw new IllegalStateException("Employment period cannot be closed on the requested date");
        }
        this.effectiveTo = effectiveTo;
    }

    public UUID getId() { return id; }
    public UUID getCompanyId() { return companyId; }
    public UUID getEmployeeId() { return employeeId; }
    public LocalDate getEffectiveFrom() { return effectiveFrom; }
    public LocalDate getEffectiveTo() { return effectiveTo; }
    public UUID getRecordedBy() { return recordedBy; }
    public String getReason() { return reason; }
}
