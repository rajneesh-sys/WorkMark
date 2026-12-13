package com.workmark.holiday.repository;

import com.workmark.holiday.entity.Holiday;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for Holiday entity.
 */
@Repository
public interface HolidayRepository extends JpaRepository<Holiday, UUID> {
    
    /**
     * Find all holidays for a calendar
     */
    List<Holiday> findByCalendarIdOrderByHolidayDateAsc(UUID calendarId);
    
    /**
     * Find holidays in a date range for a calendar
     */
    @Query("SELECT h FROM Holiday h WHERE h.calendar.id = :calendarId " +
           "AND h.holidayDate BETWEEN :startDate AND :endDate " +
           "ORDER BY h.holidayDate ASC")
    List<Holiday> findHolidaysInRange(UUID calendarId, LocalDate startDate, LocalDate endDate);
    
    /**
     * Check if holiday exists on specific date in calendar
     */
    boolean existsByCalendarIdAndHolidayDate(UUID calendarId, LocalDate holidayDate);
    
    /**
     * Find holiday by calendar and date
     */
    Optional<Holiday> findByCalendarIdAndHolidayDate(UUID calendarId, LocalDate holidayDate);
    
    /**
     * Count holidays in calendar
     */
    long countByCalendarId(UUID calendarId);
}
