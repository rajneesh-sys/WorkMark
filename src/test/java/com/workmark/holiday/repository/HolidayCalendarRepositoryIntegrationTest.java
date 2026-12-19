package com.workmark.holiday.repository;

import com.workmark.testing.CloseTestContextAfterClass;
import com.workmark.holiday.entity.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for Holiday Calendar repositories
 * Tests database constraints and query behavior with PostgreSQL and Flyway migrations
 */
@SpringBootTest(properties = {
    "app.jwt.secret=holiday-repository-test-secret-32-character-minimum-length",
    "app.auth.outbox.encryption-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
    "app.cors.allowed-origins=https://frontend.example.test",
    "app.frontend.base-url=https://frontend.example.test",
    "app.mail.from=test@example.test",
    "spring.mail.host=mail.example.test",
    "spring.mail.port=587",
    "spring.mail.username=test@example.test",
    "spring.mail.password=test-password",
    "spring.datasource.hikari.data-source-properties.sslmode=disable",
    "spring.flyway.enabled=true",
    "spring.flyway.locations=classpath:db/migration"
})
@Testcontainers
@ActiveProfiles("prod")
@CloseTestContextAfterClass
public class HolidayCalendarRepositoryIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
        .withInitScript("postgres-test-init.sql");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private HolidayCalendarRepository calendarRepository;

    @Autowired
    private HolidayRepository holidayRepository;

    @Autowired
    private WeeklyOffConfigRepository weeklyOffConfigRepository;

    @Autowired
    private CalendarAssignmentRepository assignmentRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID companyId;
    private UUID userId;

    @BeforeEach
    void setUp() {
        companyId = UUID.randomUUID();
        userId = UUID.randomUUID();

        // Create company record for this test (required by foreign key)
        jdbc.update("INSERT INTO companies (id, company_name, email, status, created_at, updated_at) " +
            "VALUES (?, ?, ?, 'ACTIVE', NOW(), NOW())",
            companyId, "Test Company " + companyId, companyId + "@example.com");
    }

    @AfterEach
    void tearDown() {
        // Clean up all test data for THIS company only
        jdbc.update("DELETE FROM calendar_assignments WHERE company_id = ?", companyId);
        jdbc.update("DELETE FROM weekly_off_configs WHERE calendar_id IN " +
            "(SELECT id FROM holiday_calendars WHERE company_id = ?)", companyId);
        jdbc.update("DELETE FROM holidays WHERE calendar_id IN " +
            "(SELECT id FROM holiday_calendars WHERE company_id = ?)", companyId);
        jdbc.update("DELETE FROM holiday_calendars WHERE company_id = ?", companyId);
        jdbc.update("DELETE FROM companies WHERE id = ?", companyId);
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
        });
    }

    /**
     * Test: Add holidays to calendar
     */
    @Test
    void testAddHolidayToCalendar() {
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

        // Query assignments for the company on a date
        List<CalendarAssignment> assignments = assignmentRepository
            .findEffectiveAssignmentsForDate(companyId, LocalDate.of(2026, 6, 15));

        System.out.println("DEBUG: Found " + assignments.size() + " assignments");
        for (CalendarAssignment a : assignments) {
            System.out.println("  - " + a.getAssignmentLevel() + ": employeeId=" + a.getEmployeeId() + ", departmentId=" + a.getDepartmentId());
        }

        assertEquals(2, assignments.size(), "Should find exactly 2 assignments");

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
