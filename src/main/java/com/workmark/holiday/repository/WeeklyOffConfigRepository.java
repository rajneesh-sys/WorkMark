package com.workmark.holiday.repository;

import com.workmark.holiday.entity.WeeklyOffConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Repository for WeeklyOffConfig entity.
 */
@Repository
public interface WeeklyOffConfigRepository extends JpaRepository<WeeklyOffConfig, UUID> {
    
    /**
     * Find all weekly off configurations for a calendar
     */
    List<WeeklyOffConfig> findByCalendarId(UUID calendarId);
    
    /**
     * Check if a specific day of week is a weekly off for calendar
     */
    boolean existsByCalendarIdAndDayOfWeek(UUID calendarId, Integer dayOfWeek);
}
