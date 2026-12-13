package com.workmark.holiday.repository;

import com.workmark.holiday.entity.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for Holiday Calendar repositories
 * Tests database constraints and query behavior
 */
@DataJpaTest
@ActiveProfiles("test")
public class HolidayCalendarRepositoryIntegrationTest {
    
    @Autowired
    private TestEntityManager entityManager;
    
    @Autowired
    private HolidayCalendarRepository calendarRepository;
    
    @Autowired
    private HolidayRepository holidayRepository;
    
    @Autowired
    private WeeklyOffConfigRepository weeklyOffConfigRepository;
    
    @Autowired
    private CalendarAssignmentRepository assignmentRepository;
    
    private UUID companyId;
    private UUID userId;
    
    @BeforeEach
    void setUp() {
        companyId = UUID.randomUUID();
        userId = UUID.randomUUID();
    }
    
    /**
     * Test: Create and persist calendar
     */
    @Test
    void testCreateCalendarPersist() {
        HolidayCalendar calendar = HolidayCalendar.builder()
            .id(UUID.randomUUID())
            .companyId(companyId)
            .calendarName("India 2026")
            .year(2026)
            .status(HolidayCalendar.CalendarStatus.DRAFT)
            .effectiveFrom(LocalDate.of(2026, 1, 1))
            .effectiveTo(LocalDate.of(2026, 12, 31))
            .createdBy(userId)
            .updatedBy(userId)
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();
        
        calendarRepository.saveAndFlush(calendar);
        entityManager.clear();
        
        HolidayCalendar retrieved = calendarRepository.findById(calendar.getId()).orElseThrow();
        
        assertEquals(calendar.getId(), retrieved.getId());
        assertEquals("India 2026", retrieved.getCalendarName());
        assertEquals(2026, retrieved.getYear());
        assertEquals(HolidayCalendar.CalendarStatus.DRAFT, retrieved.getStatus());
    }
    
    /**
     * Test: Unique constraint on published calendar per company per year
     */
    @Test
    void testUniquePublishedCalendarConstraint() {
        HolidayCalendar calendar1 = HolidayCalendar.builder()
            .id(UUID.randomUUID())
            .companyId(companyId)
            .calendarName("India 2026 v1")
            .year(2026)
            .status(HolidayCalendar.CalendarStatus.PUBLISHED)
            .effectiveFrom(LocalDate.of(2026, 1, 1))
            .createdBy(userId)
            .updatedBy(userId)
            .build();
        
        HolidayCalendar calendar2 = HolidayCalendar.builder()
            .id(UUID.randomUUID())
            .companyId(companyId)
            .calendarName("India 2026 v2")
            .year(2026)
            .status(HolidayCalendar.CalendarStatus.PUBLISHED)
            .effectiveFrom(LocalDate.of(2026, 1, 1))
            .createdBy(userId)
            .updatedBy(userId)
            .build();
        
        calendarRepository.saveAndFlush(calendar1);
        
        // Attempting to save another published calendar for same year should fail
        assertThrows(Exception.class, () -> {
            calendarRepository.saveAndFlush(calendar2);
            entityManager.flush();
        });
    }
    
    /**
     * Test: Add holidays to calendar
     */
    @Test
    void testAddHolidayToCaendar() {
        HolidayCalendar calendar = createAndPersistCalendar(2026);
        
        Holiday holiday = Holiday.builder()
            .id(UUID.randomUUID())
            .calendar(calendar)
            .holidayDate(LocalDate.of(2026, 1, 26))
            .holidayName("Republic Day")
            .holidayType(Holiday.HolidayType.MANDATORY)
            .createdAt(OffsetDateTime.now())
            .build();
        
        holidayRepository.saveAndFlush(holiday);
        entityManager.clear();
        
        List<Holiday> holidays = holidayRepository.findByCalendarIdOrderByHolidayDateAsc(calendar.getId());
        
        assertEquals(1, holidays.size());
        assertEquals("Republic Day", holidays.get(0).getHolidayName());
    }
    
    /**
     * Test: Unique constraint on holiday date within calendar
     */
    @Test
    void testUniqueHolidayDateConstraint() {
        HolidayCalendar calendar = createAndPersistCalendar(2026);
        
        Holiday holiday1 = Holiday.builder()
            .id(UUID.randomUUID())
            .calendar(calendar)
            .holidayDate(LocalDate.of(2026, 1, 26))
            .holidayName("Republic Day")
            .holidayType(Holiday.HolidayType.MANDATORY)
            .createdAt(OffsetDateTime.now())
            .build();
        
        Holiday holiday2 = Holiday.builder()
            .id(UUID.randomUUID())
            .calendar(calendar)
            .holidayDate(LocalDate.of(2026, 1, 26))  // Duplicate date
            .holidayName("Another Holiday")
            .holidayType(Holiday.HolidayType.OPTIONAL)
            .createdAt(OffsetDateTime.now())
            .build();
        
        holidayRepository.saveAndFlush(holiday1);
        
        assertThrows(Exception.class, () -> {
            holidayRepository.saveAndFlush(holiday2);
            entityManager.flush();
        });
    }
    
    /**
     * Test: Weekly off configuration
     */
    @Test
    void testAddWeeklyOffConfiguration() {
        HolidayCalendar calendar = createAndPersistCalendar(2026);
        
        WeeklyOffConfig config = WeeklyOffConfig.builder()
            .id(UUID.randomUUID())
            .calendar(calendar)
            .dayOfWeek(6)  // Saturday
            .build();
        
        weeklyOffConfigRepository.saveAndFlush(config);
        entityManager.clear();
        
        boolean exists = weeklyOffConfigRepository.existsByCalendarIdAndDayOfWeek(calendar.getId(), 6);
        
        assertTrue(exists);
    }
    
    /**
     * Test: Calendar assignment with precedence levels
     */
    @Test
    void testCalendarAssignmentPrecedence() {
        HolidayCalendar calendar = createAndPersistCalendar(2026);
        
        UUID employeeId = UUID.randomUUID();
        UUID departmentId = UUID.randomUUID();
        
        // Create employee-level assignment (highest precedence)
        CalendarAssignment employeeAssignment = CalendarAssignment.builder()
            .id(UUID.randomUUID())
            .calendar(calendar)
            .employeeId(employeeId)
            .companyId(companyId)
            .effectiveFrom(LocalDate.of(2026, 1, 1))
            .assignmentLevel(CalendarAssignment.AssignmentLevel.EMPLOYEE)
            .assignedBy(userId)
            .createdAt(OffsetDateTime.now())
            .build();
        
        // Create department-level assignment (lower precedence)
        CalendarAssignment departmentAssignment = CalendarAssignment.builder()
            .id(UUID.randomUUID())
            .calendar(calendar)
            .departmentId(departmentId)
            .companyId(companyId)
            .effectiveFrom(LocalDate.of(2026, 1, 1))
            .assignmentLevel(CalendarAssignment.AssignmentLevel.DEPARTMENT)
            .assignedBy(userId)
            .createdAt(OffsetDateTime.now())
            .build();
        
        assignmentRepository.saveAndFlush(employeeAssignment);
        assignmentRepository.saveAndFlush(departmentAssignment);
        entityManager.clear();
        
        // Query assignments for the company on a date
        List<CalendarAssignment> assignments = assignmentRepository
            .findEffectiveAssignmentsForDate(companyId, LocalDate.of(2026, 6, 15));
        
        assertEquals(2, assignments.size());
        
        // First assignment should be EMPLOYEE (lowest precedence value = highest priority)
        assertEquals(CalendarAssignment.AssignmentLevel.EMPLOYEE, assignments.get(0).getAssignmentLevel());
    }
    
    /**
     * Test: Find employee-level assignment
     */
    @Test
    void testFindEmployeeLevelAssignment() {
        HolidayCalendar calendar = createAndPersistCalendar(2026);
        UUID employeeId = UUID.randomUUID();
        
        CalendarAssignment assignment = CalendarAssignment.builder()
            .id(UUID.randomUUID())
            .calendar(calendar)
            .employeeId(employeeId)
            .companyId(companyId)
            .effectiveFrom(LocalDate.of(2026, 1, 1))
            .effectiveTo(LocalDate.of(2026, 12, 31))
            .assignmentLevel(CalendarAssignment.AssignmentLevel.EMPLOYEE)
            .assignedBy(userId)
            .createdAt(OffsetDateTime.now())
            .build();
        
        assignmentRepository.saveAndFlush(assignment);
        entityManager.clear();
        
        Optional<CalendarAssignment> found = assignmentRepository
            .findEmployeeLevelAssignment(employeeId, LocalDate.of(2026, 6, 15));
        
        assertTrue(found.isPresent());
        assertEquals(employeeId, found.get().getEmployeeId());
    }
    
    /**
     * Test: Assignment effective date validation
     */
    @Test
    void testAssignmentEffectiveDateValidation() {
        HolidayCalendar calendar = createAndPersistCalendar(2026);
        UUID employeeId = UUID.randomUUID();
        
        CalendarAssignment assignment = CalendarAssignment.builder()
            .id(UUID.randomUUID())
            .calendar(calendar)
            .employeeId(employeeId)
            .companyId(companyId)
            .effectiveFrom(LocalDate.of(2026, 6, 1))
            .effectiveTo(LocalDate.of(2026, 6, 30))
            .assignmentLevel(CalendarAssignment.AssignmentLevel.EMPLOYEE)
            .assignedBy(userId)
            .createdAt(OffsetDateTime.now())
            .build();
        
        assignmentRepository.saveAndFlush(assignment);
        entityManager.clear();
        
        // Should find assignment on effective date
        Optional<CalendarAssignment> onDate = assignmentRepository
            .findEmployeeLevelAssignment(employeeId, LocalDate.of(2026, 6, 15));
        assertTrue(onDate.isPresent());
        
        // Should not find assignment before effective date
        Optional<CalendarAssignment> beforeDate = assignmentRepository
            .findEmployeeLevelAssignment(employeeId, LocalDate.of(2026, 5, 15));
        assertTrue(beforeDate.isEmpty());
        
        // Should not find assignment after effective date
        Optional<CalendarAssignment> afterDate = assignmentRepository
            .findEmployeeLevelAssignment(employeeId, LocalDate.of(2026, 7, 15));
        assertTrue(afterDate.isEmpty());
    }
    
    // Helper methods
    
    private HolidayCalendar createAndPersistCalendar(int year) {
        HolidayCalendar calendar = HolidayCalendar.builder()
            .id(UUID.randomUUID())
            .companyId(companyId)
            .calendarName("Calendar " + year)
            .year(year)
            .status(HolidayCalendar.CalendarStatus.DRAFT)
            .effectiveFrom(LocalDate.of(year, 1, 1))
            .effectiveTo(LocalDate.of(year, 12, 31))
            .createdBy(userId)
            .updatedBy(userId)
            .build();
        
        return calendarRepository.saveAndFlush(calendar);
    }
}
