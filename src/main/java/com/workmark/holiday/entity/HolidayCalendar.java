package com.workmark.holiday.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * Represents a holiday calendar for a company.
 * Calendars have a lifecycle: DRAFT (editable) -> PUBLISHED (immutable) -> ARCHIVED.
 * Only one PUBLISHED calendar per company per year is allowed.
 */
@Entity
@Table(name = "holiday_calendars", indexes = {
    @Index(name = "idx_holiday_calendars_company", columnList = "company_id"),
    @Index(name = "idx_holiday_calendars_year", columnList = "year"),
    @Index(name = "idx_holiday_calendars_status", columnList = "status")
})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class HolidayCalendar {
    
    @Id
    @Column(columnDefinition = "UUID")
    private UUID id;
    
    @Column(nullable = false, columnDefinition = "UUID")
    private UUID companyId;
    
    @Column(nullable = false, length = 200)
    private String calendarName;
    
    @Column(nullable = false)
    private Integer year;
    
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CalendarStatus status;
    
    @Column(nullable = false)
    private LocalDate effectiveFrom;
    
    @Column
    private LocalDate effectiveTo;
    
    @Column(nullable = false, columnDefinition = "UUID")
    private UUID createdBy;
    
    @Column(nullable = false, columnDefinition = "UUID")
    private UUID updatedBy;
    
    @Column(nullable = false)
    private OffsetDateTime createdAt;
    
    @Column(nullable = false)
    private OffsetDateTime updatedAt;
    
    @OneToMany(mappedBy = "calendar", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @lombok.Builder.Default
    private Set<Holiday> holidays = new HashSet<>();
    
    @OneToMany(mappedBy = "calendar", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @lombok.Builder.Default
    private Set<WeeklyOffConfig> weeklyOffConfigs = new HashSet<>();
    
    @OneToMany(mappedBy = "calendar", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @lombok.Builder.Default
    private Set<CalendarAssignment> assignments = new HashSet<>();
    
    public enum CalendarStatus {
        DRAFT,      // Calendar is being edited
        PUBLISHED,  // Calendar is immutable and in effect
        ARCHIVED    // Calendar is superseded
    }
    
    @PrePersist
    protected void onCreate() {
        if (id == null) {
            id = UUID.randomUUID();
        }
        if (createdAt == null) {
            createdAt = OffsetDateTime.now();
        }
        if (updatedAt == null) {
            updatedAt = OffsetDateTime.now();
        }
        if (status == null) {
            status = CalendarStatus.DRAFT;
        }
    }
    
    @PreUpdate
    protected void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }
    
    /**
     * Check if calendar is in an editable state
     */
    public boolean isEditable() {
        return status == CalendarStatus.DRAFT;
    }
    
    /**
     * Check if calendar is active (published and within effective date range)
     */
    public boolean isActive() {
        if (status != CalendarStatus.PUBLISHED) {
            return false;
        }
        LocalDate today = LocalDate.now();
        return !today.isBefore(effectiveFrom) && (effectiveTo == null || !today.isAfter(effectiveTo));
    }
}
