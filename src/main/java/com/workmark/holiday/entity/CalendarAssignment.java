package com.workmark.holiday.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Represents the assignment of a holiday calendar to employees/departments/locations/company.
 * Supports 4 levels of assignment with deterministic precedence:
 * 1. EMPLOYEE (highest)
 * 2. DEPARTMENT
 * 3. LOCATION
 * 4. COMPANY (lowest)
 */
@Entity
@Table(name = "calendar_assignments", indexes = {
    @Index(name = "idx_calendar_assignments_calendar", columnList = "calendar_id"),
    @Index(name = "idx_calendar_assignments_employee", columnList = "employee_id"),
    @Index(name = "idx_calendar_assignments_department", columnList = "department_id"),
    @Index(name = "idx_calendar_assignments_location", columnList = "location_id"),
    @Index(name = "idx_calendar_assignments_level", columnList = "assignment_level")
})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CalendarAssignment {
    
    @Id
    @Column(columnDefinition = "UUID")
    private UUID id;
    
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "calendar_id", nullable = false)
    private HolidayCalendar calendar;
    
    @Column(columnDefinition = "UUID")
    private UUID employeeId;  // Not null only if assignment_level = EMPLOYEE
    
    @Column(columnDefinition = "UUID")
    private UUID departmentId;  // Not null only if assignment_level = DEPARTMENT
    
    @Column(columnDefinition = "UUID")
    private UUID locationId;  // Not null only if assignment_level = LOCATION
    
    @Column(nullable = false, columnDefinition = "UUID")
    private UUID companyId;
    
    @Column(nullable = false)
    private LocalDate effectiveFrom;
    
    @Column
    private LocalDate effectiveTo;
    
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AssignmentLevel assignmentLevel;
    
    @Column(nullable = false, columnDefinition = "UUID")
    private UUID assignedBy;
    
    @Column(nullable = false)
    private OffsetDateTime createdAt;
    
    public enum AssignmentLevel {
        EMPLOYEE(1),      // Highest precedence
        DEPARTMENT(2),
        LOCATION(3),
        COMPANY(4);       // Lowest precedence
        
        private final int precedence;
        
        AssignmentLevel(int precedence) {
            this.precedence = precedence;
        }
        
        public int getPrecedence() {
            return precedence;
        }
    }
    
    @PrePersist
    protected void onCreate() {
        if (id == null) {
            id = UUID.randomUUID();
        }
        if (createdAt == null) {
            createdAt = OffsetDateTime.now();
        }
    }
    
    /**
     * Check if this assignment is effective on a specific date
     */
    public boolean isEffectiveOn(LocalDate date) {
        if (date.isBefore(effectiveFrom)) {
            return false;
        }
        if (effectiveTo != null && date.isAfter(effectiveTo)) {
            return false;
        }
        return true;
    }
}
