package com.workmark.holiday.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.workmark.holiday.dto.HolidayCalendarDTO;
import com.workmark.holiday.dto.HolidayDTO;
import com.workmark.holiday.service.HolidayCalendarService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

import static org.mockito.ArgumentMatchers.*;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Integration tests for HolidayCalendarController
 * Tests API contracts and endpoint behavior
 */
@SpringBootTest
@AutoConfigureMockMvc
public class HolidayCalendarControllerTest {
    
    @Autowired
    private MockMvc mockMvc;
    
    @Autowired
    private ObjectMapper objectMapper;
    
    @MockBean
    private HolidayCalendarService calendarService;
    
    private UUID companyId;
    private UUID calendarId;
    private HolidayCalendarDTO testCalendarDTO;
    
    @BeforeEach
    void setUp() {
        companyId = UUID.randomUUID();
        calendarId = UUID.randomUUID();
        
        testCalendarDTO = HolidayCalendarDTO.builder()
            .id(calendarId)
            .companyId(companyId)
            .calendarName("India 2026")
            .year(2026)
            .status("DRAFT")
            .effectiveFrom(LocalDate.of(2026, 1, 1))
            .effectiveTo(LocalDate.of(2026, 12, 31))
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();
    }
    
    /**
     * Test: POST /api/v1/companies/{companyId}/holiday-calendars - Create calendar
     */
    @Test
    void testCreateCalendarEndpoint() throws Exception {
        HolidayCalendarDTO request = HolidayCalendarDTO.builder()
            .calendarName("India 2026")
            .year(2026)
            .effectiveFrom(LocalDate.of(2026, 1, 1))
            .effectiveTo(LocalDate.of(2026, 12, 31))
            .build();
        
        when(calendarService.createCalendar(eq(companyId), any(HolidayCalendarDTO.class), any(UUID.class)))
            .thenReturn(testCalendarDTO);
        
        mockMvc.perform(post("/api/v1/companies/{companyId}/holiday-calendars", companyId)
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id", notNullValue()))
            .andExpect(jsonPath("$.calendarName", equalTo("India 2026")))
            .andExpect(jsonPath("$.year", equalTo(2026)))
            .andExpect(jsonPath("$.status", equalTo("DRAFT")));
        
        verify(calendarService).createCalendar(eq(companyId), any(HolidayCalendarDTO.class), any(UUID.class));
    }
    
    /**
     * Test: GET /api/v1/companies/{companyId}/holiday-calendars/{calendarId} - Get calendar
     */
    @Test
    void testGetCalendarEndpoint() throws Exception {
        when(calendarService.getCalendar(calendarId, companyId))
            .thenReturn(testCalendarDTO);
        
        mockMvc.perform(get("/api/v1/companies/{companyId}/holiday-calendars/{calendarId}", companyId, calendarId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id", equalTo(calendarId.toString())))
            .andExpect(jsonPath("$.calendarName", equalTo("India 2026")));
        
        verify(calendarService).getCalendar(calendarId, companyId);
    }
    
    /**
     * Test: GET /api/v1/companies/{companyId}/holiday-calendars - List calendars
     */
    @Test
    void testListCalendarsEndpoint() throws Exception {
        List<HolidayCalendarDTO> calendars = List.of(testCalendarDTO);
        
        when(calendarService.getCompanyCalendars(companyId))
            .thenReturn(calendars);
        
        mockMvc.perform(get("/api/v1/companies/{companyId}/holiday-calendars", companyId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$", hasSize(1)))
            .andExpect(jsonPath("$[0].calendarName", equalTo("India 2026")));
        
        verify(calendarService).getCompanyCalendars(companyId);
    }
    
    /**
     * Test: POST /api/v1/companies/{companyId}/holiday-calendars/{calendarId}/publish - Publish calendar
     */
    @Test
    void testPublishCalendarEndpoint() throws Exception {
        HolidayCalendarDTO publishedDTO = HolidayCalendarDTO.builder()
            .id(calendarId)
            .companyId(companyId)
            .calendarName("India 2026")
            .year(2026)
            .status("PUBLISHED")
            .effectiveFrom(LocalDate.of(2026, 1, 1))
            .effectiveTo(LocalDate.of(2026, 12, 31))
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();
        
        when(calendarService.publishCalendar(eq(calendarId), eq(companyId), any(UUID.class)))
            .thenReturn(publishedDTO);
        
        mockMvc.perform(post("/api/v1/companies/{companyId}/holiday-calendars/{calendarId}/publish", companyId, calendarId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status", equalTo("PUBLISHED")));
        
        verify(calendarService).publishCalendar(eq(calendarId), eq(companyId), any(UUID.class));
    }
}
