package com.workmark.holiday.controller;

import com.workmark.holiday.dto.*;
import com.workmark.holiday.entity.HolidayCalendarAuditLog;
import com.workmark.holiday.security.HolidaySecurityContext;
import com.workmark.holiday.service.HolidayCalendarService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * REST API for Holiday Calendar Management
 * Base path: /api/v1/companies/{companyId}/holiday-calendars
 */
@RestController
@RequestMapping("/api/v1/companies/{companyId}/holiday-calendars")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Holiday Calendars", description = "Holiday calendar management APIs")
public class HolidayCalendarController {

    private final HolidayCalendarService calendarService;
    private final HolidaySecurityContext securityContext;

    /**
     * Create a new holiday calendar
     */
    @PostMapping
    @PreAuthorize("hasAnyRole('HR', 'COMPANY_ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Create a new holiday calendar",
               description = "Creates a new holiday calendar in DRAFT state")
    @ApiResponse(responseCode = "201", description = "Calendar created")
    @ApiResponse(responseCode = "400", description = "Invalid request")
    @ApiResponse(responseCode = "403", description = "Unauthorized")
    public ResponseEntity<HolidayCalendarDTO> createCalendar(
        @PathVariable UUID companyId,
        @RequestBody @Valid HolidayCalendarDTO dto) {

        securityContext.requireCompany(companyId);
        UUID userId = securityContext.getCurrentUserId();
        HolidayCalendarDTO created = calendarService.createCalendar(companyId, dto, userId);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    /**
     * Get calendar by ID
     */
    @GetMapping("/{calendarId}")
    @Operation(summary = "Get holiday calendar",
               description = "Retrieves a specific holiday calendar by ID")
    @ApiResponse(responseCode = "200", description = "Calendar found")
    @ApiResponse(responseCode = "404", description = "Calendar not found")
    @ApiResponse(responseCode = "403", description = "Unauthorized")
    public ResponseEntity<HolidayCalendarDTO> getCalendar(
        @PathVariable UUID companyId,
        @PathVariable UUID calendarId) {

        securityContext.requireCompany(companyId);
        HolidayCalendarDTO calendar = calendarService.getCalendar(calendarId, companyId);
        return ResponseEntity.ok(calendar);
    }

    /**
     * Get all calendars for company
     */
    @GetMapping
    @Operation(summary = "List holiday calendars",
               description = "Retrieves all holiday calendars for a company, ordered by year (descending)")
    @ApiResponse(responseCode = "200", description = "Calendars retrieved")
    public ResponseEntity<List<HolidayCalendarDTO>> listCalendars(
        @PathVariable UUID companyId) {

        securityContext.requireCompany(companyId);
        List<HolidayCalendarDTO> calendars = calendarService.getCompanyCalendars(companyId);
        return ResponseEntity.ok(calendars);
    }

    /**
     * Get active calendar for company on a specific date
     */
    @GetMapping("/active")
    @Operation(summary = "Get active calendar",
               description = "Retrieves the active calendar for a company on a specific date")
    @ApiResponse(responseCode = "200", description = "Calendar found or empty")
    public ResponseEntity<?> getActiveCalendar(
        @PathVariable UUID companyId,
        @RequestParam(required = false) LocalDate date) {

        securityContext.requireCompany(companyId);
        LocalDate targetDate = date != null ? date : LocalDate.now();
        return calendarService.getActiveCalendar(companyId, targetDate)
            .map(ResponseEntity::ok)
            .orElse(ResponseEntity.noContent().build());
    }

    /**
     * Publish calendar - transitions from DRAFT to PUBLISHED
     */
    @PostMapping("/{calendarId}/publish")
    @PreAuthorize("hasAnyRole('HR', 'COMPANY_ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Publish calendar",
               description = "Transitions calendar from DRAFT to PUBLISHED state (immutable)")
    @ApiResponse(responseCode = "200", description = "Calendar published")
    @ApiResponse(responseCode = "404", description = "Calendar not found")
    @ApiResponse(responseCode = "400", description = "Cannot publish (invalid state or no holidays)")
    public ResponseEntity<HolidayCalendarDTO> publishCalendar(
        @PathVariable UUID companyId,
        @PathVariable UUID calendarId) {

        securityContext.requireCompany(companyId);
        UUID userId = securityContext.getCurrentUserId();
        HolidayCalendarDTO published = calendarService.publishCalendar(calendarId, companyId, userId);
        return ResponseEntity.ok(published);
    }

    /**
     * Archive calendar
     */
    @PostMapping("/{calendarId}/archive")
    @PreAuthorize("hasAnyRole('HR', 'COMPANY_ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Archive calendar",
               description = "Transitions calendar to ARCHIVED state")
    @ApiResponse(responseCode = "200", description = "Calendar archived")
    @ApiResponse(responseCode = "404", description = "Calendar not found")
    public ResponseEntity<HolidayCalendarDTO> archiveCalendar(
        @PathVariable UUID companyId,
        @PathVariable UUID calendarId) {

        securityContext.requireCompany(companyId);
        UUID userId = securityContext.getCurrentUserId();
        HolidayCalendarDTO archived = calendarService.archiveCalendar(calendarId, companyId, userId);
        return ResponseEntity.ok(archived);
    }

    /**
     * Add holiday to calendar
     */
    @PostMapping("/{calendarId}/holidays")
    @PreAuthorize("hasAnyRole('HR', 'COMPANY_ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Add holiday to calendar",
               description = "Adds a new holiday to a calendar (calendar must be in DRAFT state)")
    @ApiResponse(responseCode = "201", description = "Holiday added")
    @ApiResponse(responseCode = "404", description = "Calendar not found")
    @ApiResponse(responseCode = "400", description = "Cannot add holiday (calendar not editable or duplicate date)")
    public ResponseEntity<HolidayDTO> addHoliday(
        @PathVariable UUID companyId,
        @PathVariable UUID calendarId,
        @RequestBody @Valid HolidayDTO dto) {

        securityContext.requireCompany(companyId);
        HolidayDTO created = calendarService.addHoliday(calendarId, companyId, dto);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    /**
     * Get all holidays for calendar
     */
    @GetMapping("/{calendarId}/holidays")
    @Operation(summary = "List holidays",
               description = "Retrieves all holidays for a calendar, ordered by date")
    @ApiResponse(responseCode = "200", description = "Holidays retrieved")
    public ResponseEntity<List<HolidayDTO>> getHolidays(
        @PathVariable UUID companyId,
        @PathVariable UUID calendarId) {

        securityContext.requireCompany(companyId);
        List<HolidayDTO> holidays = calendarService.getHolidaysForCalendar(calendarId, companyId);
        return ResponseEntity.ok(holidays);
    }

    /**
     * Check if a date is a holiday
     */
    @GetMapping("/{calendarId}/holidays/{date}/is-holiday")
    @Operation(summary = "Check if date is holiday",
               description = "Checks if a specific date is a holiday in the calendar")
    @ApiResponse(responseCode = "200", description = "Result: true/false")
    public ResponseEntity<Boolean> isHoliday(
        @PathVariable UUID companyId,
        @PathVariable UUID calendarId,
        @PathVariable LocalDate date) {

        securityContext.requireCompany(companyId);
        boolean isHoliday = calendarService.isHoliday(calendarId, companyId, date);
        return ResponseEntity.ok(isHoliday);
    }

    /**
     * Check if a date is a weekly off
     */
    @GetMapping("/{calendarId}/weekly-offs/{date}/is-weekly-off")
    @Operation(summary = "Check if date is weekly off",
               description = "Checks if a specific date is a weekly off in the calendar")
    @ApiResponse(responseCode = "200", description = "Result: true/false")
    public ResponseEntity<Boolean> isWeeklyOff(
        @PathVariable UUID companyId,
        @PathVariable UUID calendarId,
        @PathVariable LocalDate date) {

        securityContext.requireCompany(companyId);
        boolean isWeeklyOff = calendarService.isWeeklyOff(calendarId, companyId, date);
        return ResponseEntity.ok(isWeeklyOff);
    }

    /**
     * Add weekly off configuration
     */
    @PostMapping("/{calendarId}/weekly-offs")
    @PreAuthorize("hasAnyRole('HR', 'COMPANY_ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Add weekly off",
               description = "Adds a weekly off configuration to calendar (calendar must be in DRAFT state)")
    @ApiResponse(responseCode = "201", description = "Weekly off added")
    @ApiResponse(responseCode = "404", description = "Calendar not found")
    public ResponseEntity<WeeklyOffConfigDTO> addWeeklyOff(
        @PathVariable UUID companyId,
        @PathVariable UUID calendarId,
        @RequestBody @Valid WeeklyOffConfigDTO dto) {

        securityContext.requireCompany(companyId);
        WeeklyOffConfigDTO created = calendarService.addWeeklyOff(calendarId, companyId, dto);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    /**
     * Assign calendar to employee
     */
    @PostMapping("/{calendarId}/assignments/employee/{employeeId}")
    @PreAuthorize("hasAnyRole('HR', 'COMPANY_ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Assign calendar to employee",
               description = "Assigns a calendar to a specific employee")
    @ApiResponse(responseCode = "201", description = "Assignment created")
    @ApiResponse(responseCode = "404", description = "Calendar not found")
    public ResponseEntity<CalendarAssignmentDTO> assignToEmployee(
        @PathVariable UUID companyId,
        @PathVariable UUID calendarId,
        @PathVariable UUID employeeId,
        @RequestBody CalendarAssignmentDTO dto) {

        securityContext.requireCompany(companyId);
        UUID userId = securityContext.getCurrentUserId();
        CalendarAssignmentDTO assignment = calendarService.assignCalendarToEmployee(
            calendarId, companyId, employeeId, dto, userId
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(assignment);
    }

    /**
     * Get audit log for calendar
     */
    @GetMapping("/{calendarId}/audit-log")
    @PreAuthorize("hasAnyRole('HR', 'COMPANY_ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Get audit log",
               description = "Retrieves the immutable audit log for all calendar changes")
    @ApiResponse(responseCode = "200", description = "Audit log retrieved")
    public ResponseEntity<List<HolidayCalendarAuditLog>> getAuditLog(
        @PathVariable UUID companyId,
        @PathVariable UUID calendarId) {

        securityContext.requireCompany(companyId);
        List<HolidayCalendarAuditLog> auditLog = calendarService.getAuditLog(calendarId, companyId);
        return ResponseEntity.ok(auditLog);
    }
}
