package com.workmark.holiday.service;

import com.workmark.holiday.dto.HolidayCalendarDTO;
import com.workmark.holiday.dto.HolidayDTO;
import com.workmark.holiday.dto.WeeklyOffConfigDTO;
import com.workmark.holiday.dto.CalendarAssignmentDTO;
import com.workmark.holiday.entity.*;
import com.workmark.holiday.exception.CalendarNotEditableException;
import com.workmark.holiday.exception.CalendarNotFoundException;
import com.workmark.holiday.exception.InvalidHolidayException;
import com.workmark.holiday.mapper.HolidayCalendarMapper;
import com.workmark.holiday.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Service for managing holiday calendars, holidays, and assignments.
 * Enforces business rules: immutability of published calendars, single published calendar per year per company.
 */
@Service
@Slf4j
@RequiredArgsConstructor
@Transactional
public class HolidayCalendarService {
    
    private final HolidayCalendarRepository calendarRepository;
    private final HolidayRepository holidayRepository;
    private final WeeklyOffConfigRepository weeklyOffConfigRepository;
    private final CalendarAssignmentRepository assignmentRepository;
    private final HolidayCalendarAuditLogRepository auditRepository;
    private final HolidayCalendarMapper mapper;
    
    /**
     * Create a new holiday calendar in DRAFT state
     */
    public HolidayCalendarDTO createCalendar(UUID companyId, HolidayCalendarDTO dto, UUID createdBy) {
        log.info("Creating holiday calendar for company={}, year={}", companyId, dto.getYear());
        
        if (calendarRepository.existsByCompanyIdAndYear(companyId, dto.getYear())) {
            throw new InvalidHolidayException(
                String.format("Calendar already exists for company %s in year %d", companyId, dto.getYear())
            );
        }
        
        HolidayCalendar calendar = HolidayCalendar.builder()
            .id(UUID.randomUUID())
            .companyId(companyId)
            .calendarName(dto.getCalendarName())
            .year(dto.getYear())
            .status(HolidayCalendar.CalendarStatus.DRAFT)
            .effectiveFrom(dto.getEffectiveFrom())
            .effectiveTo(dto.getEffectiveTo())
            .createdBy(createdBy)
            .updatedBy(createdBy)
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();
        
        calendar = calendarRepository.save(calendar);
        log.info("Calendar created: id={}", calendar.getId());
        
        return mapper.toDTO(calendar);
    }
    
    /**
     * Get calendar by ID with validation for company ownership
     */
    @Transactional(readOnly = true)
    public HolidayCalendarDTO getCalendar(UUID calendarId, UUID companyId) {
        HolidayCalendar calendar = calendarRepository.findById(calendarId)
            .orElseThrow(() -> new CalendarNotFoundException("Calendar not found: " + calendarId));
        
        if (!calendar.getCompanyId().equals(companyId)) {
            throw new SecurityException("Unauthorized access to calendar");
        }
        
        return mapper.toDTO(calendar);
    }
    
    /**
     * Get all calendars for a company
     */
    @Transactional(readOnly = true)
    public List<HolidayCalendarDTO> getCompanyCalendars(UUID companyId) {
        return calendarRepository.findByCompanyIdOrderByYearDesc(companyId)
            .stream()
            .map(mapper::toDTO)
            .collect(Collectors.toList());
    }
    
    /**
     * Get active calendar for a company on a specific date
     */
    @Transactional(readOnly = true)
    public Optional<HolidayCalendarDTO> getActiveCalendar(UUID companyId, LocalDate date) {
        return calendarRepository.findActiveCalendarForDate(companyId, date)
            .map(mapper::toDTO);
    }
    
    /**
     * Publish calendar - transitions from DRAFT to PUBLISHED (immutable)
     * Only one published calendar per company per year allowed
     */
    public HolidayCalendarDTO publishCalendar(UUID calendarId, UUID companyId, UUID publishedBy) {
        HolidayCalendar calendar = calendarRepository.findById(calendarId)
            .orElseThrow(() -> new CalendarNotFoundException("Calendar not found: " + calendarId));
        
        if (!calendar.getCompanyId().equals(companyId)) {
            throw new SecurityException("Unauthorized access to calendar");
        }
        
        if (calendar.getStatus() != HolidayCalendar.CalendarStatus.DRAFT) {
            throw new CalendarNotEditableException(
                String.format("Cannot publish calendar in %s state", calendar.getStatus())
            );
        }
        
        // Validate calendar has at least one holiday
        if (calendar.getHolidays().isEmpty()) {
            throw new InvalidHolidayException("Cannot publish calendar without any holidays");
        }
        
        calendar.setStatus(HolidayCalendar.CalendarStatus.PUBLISHED);
        calendar.setUpdatedBy(publishedBy);
        calendar.setUpdatedAt(OffsetDateTime.now());
        
        calendar = calendarRepository.save(calendar);
        log.info("Calendar published: id={}", calendar.getId());
        
        return mapper.toDTO(calendar);
    }
    
    /**
     * Archive calendar - transitions to ARCHIVED state
     */
    public HolidayCalendarDTO archiveCalendar(UUID calendarId, UUID companyId, UUID archivedBy) {
        HolidayCalendar calendar = calendarRepository.findById(calendarId)
            .orElseThrow(() -> new CalendarNotFoundException("Calendar not found: " + calendarId));
        
        if (!calendar.getCompanyId().equals(companyId)) {
            throw new SecurityException("Unauthorized access to calendar");
        }
        
        calendar.setStatus(HolidayCalendar.CalendarStatus.ARCHIVED);
        calendar.setUpdatedBy(archivedBy);
        calendar.setUpdatedAt(OffsetDateTime.now());
        
        calendar = calendarRepository.save(calendar);
        log.info("Calendar archived: id={}", calendar.getId());
        
        return mapper.toDTO(calendar);
    }
    
    /**
     * Add holiday to calendar (only allowed if calendar is DRAFT)
     */
    public HolidayDTO addHoliday(UUID calendarId, UUID companyId, HolidayDTO holidayDTO) {
        HolidayCalendar calendar = calendarRepository.findById(calendarId)
            .orElseThrow(() -> new CalendarNotFoundException("Calendar not found: " + calendarId));
        
        if (!calendar.getCompanyId().equals(companyId)) {
            throw new SecurityException("Unauthorized access to calendar");
        }
        
        if (!calendar.isEditable()) {
            throw new CalendarNotEditableException(
                String.format("Cannot add holidays to %s calendar", calendar.getStatus())
            );
        }
        
        // Check for duplicate date
        if (holidayRepository.existsByCalendarIdAndHolidayDate(calendarId, holidayDTO.getHolidayDate())) {
            throw new InvalidHolidayException(
                String.format("Holiday already exists on %s", holidayDTO.getHolidayDate())
            );
        }
        
        Holiday holiday = Holiday.builder()
            .id(UUID.randomUUID())
            .calendar(calendar)
            .holidayDate(holidayDTO.getHolidayDate())
            .holidayName(holidayDTO.getHolidayName())
            .holidayType(Holiday.HolidayType.valueOf(holidayDTO.getHolidayType()))
            .description(holidayDTO.getDescription())
            .createdAt(OffsetDateTime.now())
            .build();
        
        holiday = holidayRepository.save(holiday);
        log.info("Holiday added: id={}, date={}", holiday.getId(), holiday.getHolidayDate());
        
        return mapper.toDTO(holiday);
    }
    
    /**
     * Get all holidays for a calendar
     */
    @Transactional(readOnly = true)
    public List<HolidayDTO> getHolidaysForCalendar(UUID calendarId, UUID companyId) {
        HolidayCalendar calendar = calendarRepository.findById(calendarId)
            .orElseThrow(() -> new CalendarNotFoundException("Calendar not found: " + calendarId));
        
        if (!calendar.getCompanyId().equals(companyId)) {
            throw new SecurityException("Unauthorized access to calendar");
        }
        
        return holidayRepository.findByCalendarIdOrderByHolidayDateAsc(calendarId)
            .stream()
            .map(mapper::toDTO)
            .collect(Collectors.toList());
    }
    
    /**
     * Check if a date is a holiday in the given calendar
     */
    @Transactional(readOnly = true)
    public boolean isHoliday(UUID calendarId, LocalDate date) {
        return holidayRepository.existsByCalendarIdAndHolidayDate(calendarId, date);
    }
    
    /**
     * Check if a date is a weekly off in the given calendar
     */
    @Transactional(readOnly = true)
    public boolean isWeeklyOff(UUID calendarId, LocalDate date) {
        List<WeeklyOffConfig> configs = weeklyOffConfigRepository.findByCalendarId(calendarId);
        int dayOfWeek = date.getDayOfWeek().getValue();
        
        return configs.stream()
            .anyMatch(config -> config.getDayOfWeek().equals(dayOfWeek) && 
                               config.isEffectiveOn(date));
    }
    
    /**
     * Add weekly off configuration to calendar
     */
    public WeeklyOffConfigDTO addWeeklyOff(UUID calendarId, UUID companyId, WeeklyOffConfigDTO dto) {
        HolidayCalendar calendar = calendarRepository.findById(calendarId)
            .orElseThrow(() -> new CalendarNotFoundException("Calendar not found: " + calendarId));
        
        if (!calendar.getCompanyId().equals(companyId)) {
            throw new SecurityException("Unauthorized access to calendar");
        }
        
        if (!calendar.isEditable()) {
            throw new CalendarNotEditableException(
                String.format("Cannot modify %s calendar", calendar.getStatus())
            );
        }
        
        WeeklyOffConfig config = WeeklyOffConfig.builder()
            .id(UUID.randomUUID())
            .calendar(calendar)
            .dayOfWeek(dto.getDayOfWeek())
            .effectiveFrom(dto.getEffectiveFrom())
            .effectiveTo(dto.getEffectiveTo())
            .build();
        
        config = weeklyOffConfigRepository.save(config);
        log.info("Weekly off added: id={}, dayOfWeek={}", config.getId(), config.getDayOfWeek());
        
        return mapper.toDTO(config);
    }
    
    /**
     * Get calendar effective for an employee on a specific date
     * Uses assignment precedence: EMPLOYEE > DEPARTMENT > LOCATION > COMPANY
     */
    @Transactional(readOnly = true)
    public Optional<HolidayCalendarDTO> resolveCalendarForEmployee(
        UUID companyId, UUID employeeId, LocalDate date) {
        
        List<CalendarAssignment> assignments = assignmentRepository
            .findEffectiveAssignmentsForDate(companyId, date);
        
        if (assignments.isEmpty()) {
            return Optional.empty();
        }
        
        // Find highest precedence assignment
        CalendarAssignment assignment = assignments.stream()
            .min(Comparator.comparingInt(a -> a.getAssignmentLevel().getPrecedence()))
            .orElse(null);
        
        if (assignment == null) {
            return Optional.empty();
        }
        
        return calendarRepository.findById(assignment.getCalendar().getId())
            .map(mapper::toDTO);
    }
    
    /**
     * Assign calendar to employee
     */
    public CalendarAssignmentDTO assignCalendarToEmployee(
        UUID calendarId, UUID companyId, UUID employeeId, 
        CalendarAssignmentDTO dto, UUID assignedBy) {
        
        HolidayCalendar calendar = calendarRepository.findById(calendarId)
            .orElseThrow(() -> new CalendarNotFoundException("Calendar not found: " + calendarId));
        
        if (!calendar.getCompanyId().equals(companyId)) {
            throw new SecurityException("Unauthorized access to calendar");
        }
        
        CalendarAssignment assignment = CalendarAssignment.builder()
            .id(UUID.randomUUID())
            .calendar(calendar)
            .employeeId(employeeId)
            .companyId(companyId)
            .effectiveFrom(dto.getEffectiveFrom())
            .effectiveTo(dto.getEffectiveTo())
            .assignmentLevel(CalendarAssignment.AssignmentLevel.EMPLOYEE)
            .assignedBy(assignedBy)
            .createdAt(OffsetDateTime.now())
            .build();
        
        assignment = assignmentRepository.save(assignment);
        log.info("Calendar assigned to employee: calendarId={}, employeeId={}", calendarId, employeeId);
        
        return mapper.toDTO(assignment);
    }
    
    /**
     * Get audit log for calendar changes
     */
    @Transactional(readOnly = true)
    public List<HolidayCalendarAuditLog> getAuditLog(UUID calendarId, UUID companyId) {
        HolidayCalendar calendar = calendarRepository.findById(calendarId)
            .orElseThrow(() -> new CalendarNotFoundException("Calendar not found: " + calendarId));
        
        if (!calendar.getCompanyId().equals(companyId)) {
            throw new SecurityException("Unauthorized access to calendar");
        }
        
        return auditRepository.findByCalendarIdOrderByCreatedAtDesc(calendarId);
    }
}
