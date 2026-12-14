package com.workmark.holiday.repository;

import com.workmark.holiday.entity.HolidayCalendar;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for HolidayCalendar entity.
 * Enforces tenant isolation via company_id in all queries.
 */
@Repository
public interface HolidayCalendarRepository extends JpaRepository<HolidayCalendar, UUID> {

    Optional<HolidayCalendar> findByIdAndCompanyId(UUID id, UUID companyId);

    /**
     * Find published calendar for a company in a specific year
     */
    Optional<HolidayCalendar> findByCompanyIdAndYearAndStatus(
        UUID companyId,
        Integer year,
        HolidayCalendar.CalendarStatus status
    );

    /**
     * Find all calendars for a company
     */
    List<HolidayCalendar> findByCompanyIdOrderByYearDesc(UUID companyId);

    /**
     * Find all calendars for a company in a specific year
     */
    List<HolidayCalendar> findByCompanyIdAndYear(UUID companyId, Integer year);

    /**
     * Find active (PUBLISHED) calendars for a company within effective date range
     */
    @Query("SELECT hc FROM HolidayCalendar hc WHERE hc.companyId = :companyId " +
           "AND hc.status = 'PUBLISHED' " +
           "AND hc.effectiveFrom <= :date " +
           "AND (hc.effectiveTo IS NULL OR hc.effectiveTo >= :date) " +
           "ORDER BY hc.year DESC LIMIT 1")
    Optional<HolidayCalendar> findActiveCalendarForDate(UUID companyId, LocalDate date);

    /**
     * Find all published calendars for a company
     */
    List<HolidayCalendar> findByCompanyIdAndStatus(
        UUID companyId,
        HolidayCalendar.CalendarStatus status
    );

    /**
     * Check if calendar exists for company and year
     */
    boolean existsByCompanyIdAndYear(UUID companyId, Integer year);
}
