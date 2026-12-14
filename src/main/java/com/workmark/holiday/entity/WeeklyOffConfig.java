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
 * Represents configurable weekly off days for a holiday calendar.
 * Allows support for rotating shifts or company-specific working patterns.
 * Day of week is 1-7 (Monday-Sunday per ISO standard).
 */
@Entity
@Table(name = "weekly_off_configs", indexes = {
    @Index(name = "idx_weekly_off_calendar", columnList = "calendar_id"),
    @Index(name = "idx_weekly_off_dow", columnList = "day_of_week")
})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WeeklyOffConfig {

    @Id
    @Column(columnDefinition = "UUID")
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "calendar_id", nullable = false)
    @lombok.EqualsAndHashCode.Exclude
    @lombok.ToString.Exclude
    private HolidayCalendar calendar;

    @Column(nullable = false)
    private Integer dayOfWeek;  // 1=Monday, 2=Tuesday, ..., 7=Sunday (ISO standard)

    @Column
    private LocalDate effectiveFrom;

    @Column
    private LocalDate effectiveTo;

    @PrePersist
    protected void onCreate() {
        if (id == null) {
            id = UUID.randomUUID();
        }
    }

    /**
     * Check if this configuration is effective on a specific date
     */
    public boolean isEffectiveOn(LocalDate date) {
        if (effectiveFrom != null && date.isBefore(effectiveFrom)) {
            return false;
        }
        if (effectiveTo != null && date.isAfter(effectiveTo)) {
            return false;
        }
        return true;
    }
}