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
 * Represents a single holiday within a calendar.
 * Once the parent calendar is PUBLISHED, holidays become immutable (enforced via trigger).
 */
@Entity
@Table(name = "holidays", indexes = {
    @Index(name = "idx_holidays_calendar", columnList = "calendar_id"),
    @Index(name = "idx_holidays_date", columnList = "holiday_date"),
    @Index(name = "idx_holidays_type", columnList = "holiday_type")
})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Holiday {

    @Id
    @Column(columnDefinition = "UUID")
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "calendar_id", nullable = false)
    @lombok.EqualsAndHashCode.Exclude
    @lombok.ToString.Exclude
    private HolidayCalendar calendar;

    @Column(nullable = false)
    private LocalDate holidayDate;

    @Column(nullable = false, length = 200)
    private String holidayName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private HolidayType holidayType;

    @Column(length = 500)
    private String description;

    @Column(nullable = false)
    private OffsetDateTime createdAt;

    public enum HolidayType {
        MANDATORY,  // Always reduces leave balance
        OPTIONAL    // Treated as working day unless explicitly selected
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
}
