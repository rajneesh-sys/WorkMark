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
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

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
import static org.springframework.test.web.servlet.result.MockMvcResultHandlers.*;

/**
 * Integration tests for HolidayCalendarController
 * Tests API contracts and endpoint behavior with proper security context
 * Requires authentication via @WithMockUser for authorized endpoints
 */
@SpringBootTest(properties = {
    "app.jwt.secret=holiday-controller-test-secret-32-character-minimum-length",
    "app.auth.outbox.encryption-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
    "app.cors.allowed-origins=https://frontend.example.test",
    "app.frontend.base-url=https://frontend.example.test",
    "app.mail.from=test@example.test",
    "spring.mail.host=mail.example.test",
    "spring.mail.port=587",
    "spring.mail.username=test@example.test",
    "spring.mail.password=test-password",
    "spring.datasource.hikari.data-source-properties.sslmode=disable"
})
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("prod")
public class HolidayCalendarControllerTest {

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
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private HolidayCalendarService calendarService;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.workmark.holiday.security.HolidaySecurityContext securityContext;

    private UUID companyId;
    private UUID userId;
    private UUID calendarId;
    private HolidayCalendarDTO testCalendarDTO;

    @BeforeEach
    void setUp() {
        companyId = UUID.randomUUID();
        userId = UUID.randomUUID();
        calendarId = UUID.randomUUID();

        // Setup security context mock
        when(securityContext.getCurrentUserId()).thenReturn(userId);
        when(securityContext.isHrOrAdmin()).thenReturn(true);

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
     * Test: POST /api/v1/companies/{companyId}/holiday-calendars - Create calendar (Authorized)
     */
    @Test
    @WithMockUser(roles = "COMPANY_ADMIN")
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
            .andDo(print())
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id", notNullValue()))
            .andExpect(jsonPath("$.calendarName", equalTo("India 2026")))
            .andExpect(jsonPath("$.year", equalTo(2026)))
            .andExpect(jsonPath("$.status", equalTo("DRAFT")));

        verify(calendarService).createCalendar(eq(companyId), any(HolidayCalendarDTO.class), any(UUID.class));
    }

    /**
     * Test: POST /api/v1/companies/{companyId}/holiday-calendars - Reject unauthenticated request
     */
    @Test
    void testCreateCalendarEndpointUnauthorized() throws Exception {
        HolidayCalendarDTO request = HolidayCalendarDTO.builder()
            .calendarName("India 2026")
            .year(2026)
            .effectiveFrom(LocalDate.of(2026, 1, 1))
            .build();

        mockMvc.perform(post("/api/v1/companies/{companyId}/holiday-calendars", companyId)
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isUnauthorized());

        verifyNoInteractions(calendarService);
    }

    /**
     * Test: GET /api/v1/companies/{companyId}/holiday-calendars/{calendarId} - Get calendar (Authorized)
     */
    @Test
    @WithMockUser(roles = "HR")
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
     * Test: GET /api/v1/companies/{companyId}/holiday-calendars - List calendars (Authorized)
     */
    @Test
    @WithMockUser(roles = "COMPANY_ADMIN")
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
     * Test: POST /api/v1/companies/{companyId}/holiday-calendars/{calendarId}/publish - Publish calendar (Authorized)
     */
    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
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
            .andDo(print())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status", equalTo("PUBLISHED")));

        verify(calendarService).publishCalendar(eq(calendarId), eq(companyId), any(UUID.class));
    }
}
