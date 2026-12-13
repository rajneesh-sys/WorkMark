package com.workmark.holiday.service;

import com.workmark.holiday.dto.HolidayCalendarDTO;
import com.workmark.holiday.dto.HolidayDTO;
import com.workmark.holiday.dto.WeeklyOffConfigDTO;
import com.workmark.holiday.entity.*;
import com.workmark.holiday.exception.CalendarNotEditableException;
import com.workmark.holiday.exception.CalendarNotFoundException;
import com.workmark.holiday.exception.InvalidHolidayException;
import com.workmark.holiday.mapper.HolidayCalendarMapper;
import com.workmark.holiday.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for HolidayCalendarService
 */
@ExtendWith(MockitoExtension.class)
public class HolidayCalendarServiceTest {
    
    @Mock
    private HolidayCalendarRepository calendarRepository;
    
    @Mock
    private HolidayRepository holidayRepository;
    
    @Mock
    private WeeklyOffConfigRepository weeklyOffConfigRepository;
    
    @Mock
    private CalendarAssignmentRepository assignmentRepository;
    
    @Mock
    private HolidayCalendarAuditLogRepository auditRepository;
    
    @Mock
    private HolidayCalendarMapper mapper;
    
    @InjectMocks
    private HolidayCalendarService service;
    
    private UUID companyId;
    private UUID userId;
    private HolidayCalendar testCalendar;
    private Holiday testHoliday;
    
    @BeforeEach
    void setUp() {
        companyId = UUID.randomUUID();
        userId = UUID.randomUUID();
        
        testCalendar = HolidayCalendar.builder()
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
            .holidays(new HashSet<>())
            .weeklyOffConfigs(new HashSet<>())
            .assignments(new HashSet<>())
            .build();
        
        testHoliday = Holiday.builder()
            .id(UUID.randomUUID())
            .calendar(testCalendar)
            .holidayDate(LocalDate.of(2026, 1, 26))
            .holidayName("Republic Day")
            .holidayType(Holiday.HolidayType.MANDATORY)
            .description("National holiday")
            .createdAt(OffsetDateTime.now())
            .build();
    }
    
    /**
     * Test: Create calendar successfully
     */
    @Test
    void testCreateCalendarSuccess() {
        HolidayCalendarDTO dto = HolidayCalendarDTO.builder()
            .calendarName("India 2026")
            .year(2026)
            .effectiveFrom(LocalDate.of(2026, 1, 1))
            .effectiveTo(LocalDate.of(2026, 12, 31))
            .build();
        
        when(calendarRepository.save(any(HolidayCalendar.class))).thenReturn(testCalendar);
        when(mapper.toDTO(testCalendar)).thenReturn(dto);
        
        HolidayCalendarDTO result = service.createCalendar(companyId, dto, userId);
        
        assertNotNull(result);
        assertEquals("India 2026", result.getCalendarName());
        assertEquals(2026, result.getYear());
        
        verify(calendarRepository).save(any(HolidayCalendar.class));
    }
    
    /**
     * Test: Create multiple calendars for same year is allowed
     * (Location-specific or role-specific calendar support)
     */
    @Test
    void testCreateCalendarMultiplePerYear() {
        HolidayCalendarDTO dto = HolidayCalendarDTO.builder()
            .calendarName("India 2026 - North Region")
            .year(2026)
            .effectiveFrom(LocalDate.of(2026, 1, 1))
            .effectiveTo(LocalDate.of(2026, 12, 31))
            .build();
        
        when(calendarRepository.save(any(HolidayCalendar.class))).thenReturn(testCalendar);
        when(mapper.toDTO(testCalendar)).thenReturn(dto);
        
        // Should allow creating multiple calendars for the same year
        HolidayCalendarDTO result1 = service.createCalendar(companyId, dto, userId);
        HolidayCalendarDTO result2 = service.createCalendar(companyId, dto, userId);

        assertNotNull(result1);
        assertNotNull(result2);

        // Verify calendarRepository.save was called twice (no uniqueness check)
        verify(calendarRepository, times(2)).save(any(HolidayCalendar.class));
    }
    
    /**
     * Test: Publish calendar successfully
     */
    @Test
    void testPublishCalendarSuccess() {
        testCalendar.getHolidays().add(testHoliday);  // Add at least one holiday
        
        when(calendarRepository.findById(testCalendar.getId())).thenReturn(Optional.of(testCalendar));
        when(calendarRepository.save(any(HolidayCalendar.class))).thenReturn(testCalendar);
        when(mapper.toDTO(testCalendar)).thenReturn(HolidayCalendarDTO.builder().build());
        
        HolidayCalendarDTO result = service.publishCalendar(testCalendar.getId(), companyId, userId);
        
        assertNotNull(result);
        assertEquals(HolidayCalendar.CalendarStatus.PUBLISHED, testCalendar.getStatus());
        
        verify(calendarRepository).save(any(HolidayCalendar.class));
    }
    
    /**
     * Test: Publish fails when calendar has no holidays
     */
    @Test
    void testPublishCalendarNoHolidays() {
        when(calendarRepository.findById(testCalendar.getId())).thenReturn(Optional.of(testCalendar));
        
        assertThrows(InvalidHolidayException.class, () ->
            service.publishCalendar(testCalendar.getId(), companyId, userId)
        );
        
        verify(calendarRepository, never()).save(any());
    }
    
    /**
     * Test: Add holiday successfully
     */
    @Test
    void testAddHolidaySuccess() {
        HolidayDTO holidayDto = HolidayDTO.builder()
            .holidayDate(LocalDate.of(2026, 1, 26))
            .holidayName("Republic Day")
            .holidayType("MANDATORY")
            .description("National holiday")
            .build();
        
        when(calendarRepository.findById(testCalendar.getId())).thenReturn(Optional.of(testCalendar));
        when(holidayRepository.existsByCalendarIdAndHolidayDate(testCalendar.getId(), holidayDto.getHolidayDate()))
            .thenReturn(false);
        when(holidayRepository.save(any(Holiday.class))).thenReturn(testHoliday);
        when(mapper.toDTO(testHoliday)).thenReturn(holidayDto);
        
        HolidayDTO result = service.addHoliday(testCalendar.getId(), companyId, holidayDto);
        
        assertNotNull(result);
        assertEquals("Republic Day", result.getHolidayName());
        
        verify(holidayRepository).save(any(Holiday.class));
    }
    
    /**
     * Test: Add holiday fails when calendar is not editable (published)
     */
    @Test
    void testAddHolidayToPublishedCalendarFails() {
        testCalendar.setStatus(HolidayCalendar.CalendarStatus.PUBLISHED);
        
        HolidayDTO holidayDto = HolidayDTO.builder()
            .holidayDate(LocalDate.of(2026, 1, 26))
            .holidayName("Republic Day")
            .holidayType("MANDATORY")
            .build();
        
        when(calendarRepository.findById(testCalendar.getId())).thenReturn(Optional.of(testCalendar));
        
        assertThrows(CalendarNotEditableException.class, () ->
            service.addHoliday(testCalendar.getId(), companyId, holidayDto)
        );
        
        verify(holidayRepository, never()).save(any());
    }
    
    /**
     * Test: Add holiday fails on duplicate date
     */
    @Test
    void testAddHolidayDuplicateDate() {
        HolidayDTO holidayDto = HolidayDTO.builder()
            .holidayDate(LocalDate.of(2026, 1, 26))
            .holidayName("Republic Day")
            .holidayType("MANDATORY")
            .build();
        
        when(calendarRepository.findById(testCalendar.getId())).thenReturn(Optional.of(testCalendar));
        when(holidayRepository.existsByCalendarIdAndHolidayDate(testCalendar.getId(), holidayDto.getHolidayDate()))
            .thenReturn(true);
        
        assertThrows(InvalidHolidayException.class, () ->
            service.addHoliday(testCalendar.getId(), companyId, holidayDto)
        );
        
        verify(holidayRepository, never()).save(any());
    }
    
    /**
     * Test: Check if date is a holiday
     */
    @Test
    void testIsHolidayExists() {
        LocalDate holidayDate = LocalDate.of(2026, 1, 26);

        when(calendarRepository.findById(testCalendar.getId())).thenReturn(Optional.of(testCalendar));
        when(holidayRepository.existsByCalendarIdAndHolidayDate(testCalendar.getId(), holidayDate))
            .thenReturn(true);

        boolean result = service.isHoliday(testCalendar.getId(), testCalendar.getCompanyId(), holidayDate);

        assertTrue(result);
        verify(calendarRepository).findById(testCalendar.getId());
        verify(holidayRepository).existsByCalendarIdAndHolidayDate(testCalendar.getId(), holidayDate);
    }

    /**
     * Test: Check if date is a weekly off
     */
    @Test
    void testIsWeeklyOffExists() {
        LocalDate mondayDate = LocalDate.of(2026, 1, 5);  // Monday

        WeeklyOffConfig config = WeeklyOffConfig.builder()
            .id(UUID.randomUUID())
            .calendar(testCalendar)
            .dayOfWeek(1)  // Monday
            .build();

        when(calendarRepository.findById(testCalendar.getId())).thenReturn(Optional.of(testCalendar));
        when(weeklyOffConfigRepository.findByCalendarId(testCalendar.getId()))
            .thenReturn(List.of(config));

        boolean result = service.isWeeklyOff(testCalendar.getId(), testCalendar.getCompanyId(), mondayDate);

        assertTrue(result);
        verify(calendarRepository).findById(testCalendar.getId());
        verify(weeklyOffConfigRepository).findByCalendarId(testCalendar.getId());
    }
    
    /**
     * Test: Get calendar not found
     */
    @Test
    void testGetCalendarNotFound() {
        UUID calendarId = UUID.randomUUID();
        
        when(calendarRepository.findById(calendarId)).thenReturn(Optional.empty());
        
        assertThrows(CalendarNotFoundException.class, () ->
            service.getCalendar(calendarId, companyId)
        );
    }
    
    /**
     * Test: Unauthorized access to calendar
     */
    @Test
    void testGetCalendarUnauthorized() {
        UUID otherCompanyId = UUID.randomUUID();
        
        when(calendarRepository.findById(testCalendar.getId())).thenReturn(Optional.of(testCalendar));
        
        assertThrows(SecurityException.class, () ->
            service.getCalendar(testCalendar.getId(), otherCompanyId)
        );
    }
    
    /**
     * Test: Archive calendar successfully
     */
    @Test
    void testArchiveCalendarSuccess() {
        when(calendarRepository.findById(testCalendar.getId())).thenReturn(Optional.of(testCalendar));
        when(calendarRepository.save(any(HolidayCalendar.class))).thenReturn(testCalendar);
        when(mapper.toDTO(testCalendar)).thenReturn(HolidayCalendarDTO.builder().build());
        
        HolidayCalendarDTO result = service.archiveCalendar(testCalendar.getId(), companyId, userId);
        
        assertNotNull(result);
        assertEquals(HolidayCalendar.CalendarStatus.ARCHIVED, testCalendar.getStatus());
        
        verify(calendarRepository).save(any(HolidayCalendar.class));
    }
}
