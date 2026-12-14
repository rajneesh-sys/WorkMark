package com.workmark.holiday.repository;

import com.workmark.holiday.entity.CalendarAssignment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for CalendarAssignment entity.
 */
@Repository
public interface CalendarAssignmentRepository extends JpaRepository<CalendarAssignment, UUID> {

    /**
     * Find assignments for a calendar
     */
    List<CalendarAssignment> findByCalendarId(UUID calendarId);

    /**
     * Find assignments for a specific employee on a date (considering effective periods and precedence)
     * Returns assignments ordered by precedence (EMPLOYEE > DEPARTMENT > LOCATION > COMPANY)
     * Critical: Filters by both company AND employee to ensure tenant isolation and correct resolution
     */
    @Query("SELECT ca FROM CalendarAssignment ca WHERE ca.companyId = :companyId " +
           "AND ca.employeeId = :employeeId " +
           "AND ca.effectiveFrom <= :date " +
           "AND (ca.effectiveTo IS NULL OR ca.effectiveTo >= :date) " +
           "AND ca.assignmentLevel = 'EMPLOYEE' " +
           "ORDER BY ca.effectiveFrom DESC")
    Optional<CalendarAssignment> findEffectiveAssignmentForEmployee(UUID companyId, UUID employeeId, LocalDate date);

    /**
     * Find assignments for a specific department on a date (considering effective periods)
     * Returns assignments ordered by precedence (EMPLOYEE < DEPARTMENT < LOCATION < COMPANY)
     * @deprecated Use resolveCalendarForEmployee with proper precedence resolution in service layer
     */
    @Query(value = "SELECT * FROM calendar_assignments ca WHERE ca.company_id = ?1 " +
           "AND ca.effective_from <= ?2 " +
           "AND (ca.effective_to IS NULL OR ca.effective_to >= ?2) " +
           "ORDER BY CASE ca.assignment_level " +
           "  WHEN 'EMPLOYEE' THEN 1 " +
           "  WHEN 'DEPARTMENT' THEN 2 " +
           "  WHEN 'LOCATION' THEN 3 " +
           "  WHEN 'COMPANY' THEN 4 " +
           "END ASC", nativeQuery = true)
    List<CalendarAssignment> findEffectiveAssignmentsForDate(UUID companyId, LocalDate date);

    /**
     * Find employee-level assignment for a specific employee on a date
     */
    @Query("SELECT ca FROM CalendarAssignment ca WHERE ca.employeeId = :employeeId " +
           "AND ca.effectiveFrom <= :date " +
           "AND (ca.effectiveTo IS NULL OR ca.effectiveTo >= :date) " +
           "AND ca.assignmentLevel = 'EMPLOYEE'")
    Optional<CalendarAssignment> findEmployeeLevelAssignment(UUID employeeId, LocalDate date);

    /**
     * Find all assignments for an employee (across all effective periods)
     */
    List<CalendarAssignment> findByEmployeeIdOrderByEffectiveFromDesc(UUID employeeId);

    /**
     * Find assignments for a department
     */
    List<CalendarAssignment> findByDepartmentIdAndAssignmentLevel(
        UUID departmentId,
        CalendarAssignment.AssignmentLevel level
    );

    /**
     * Find assignments for a location
     */
    List<CalendarAssignment> findByLocationIdAndAssignmentLevel(
        UUID locationId,
        CalendarAssignment.AssignmentLevel level
    );

    /**
     * Find company-level assignment for a company
     */
    Optional<CalendarAssignment> findByCompanyIdAndAssignmentLevel(
        UUID companyId,
        CalendarAssignment.AssignmentLevel level
    );
}
