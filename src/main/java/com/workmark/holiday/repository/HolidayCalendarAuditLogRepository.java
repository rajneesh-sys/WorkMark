package com.workmark.holiday.repository;

import com.workmark.holiday.entity.HolidayCalendarAuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

/**
 * Repository for HolidayCalendarAuditLog entity.
 */
@Repository
public interface HolidayCalendarAuditLogRepository extends JpaRepository<HolidayCalendarAuditLog, UUID> {
    
    /**
     * Find all audit logs for a calendar, ordered by creation date descending
     */
    List<HolidayCalendarAuditLog> findByCalendarIdOrderByCreatedAtDesc(UUID calendarId);
    
    /**
     * Count audit entries for a calendar
     */
    long countByCalendarId(UUID calendarId);
}
