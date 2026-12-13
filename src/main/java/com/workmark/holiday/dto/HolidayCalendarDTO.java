package com.workmark.holiday.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * DTO for Holiday Calendar - Request/Response
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class HolidayCalendarDTO {
    private UUID id;
    private UUID companyId;
    
    @NotBlank(message = "Calendar name is required")
    @Size(min = 1, max = 200, message = "Calendar name must be between 1 and 200 characters")
    private String calendarName;
    
    @NotNull(message = "Year is required")
    @Min(value = 1900, message = "Year must be at least 1900")
    @Max(value = 2099, message = "Year must be at most 2099")
    private Integer year;
    
    private String status;  // DRAFT, PUBLISHED, ARCHIVED
    
    @NotNull(message = "Effective from date is required")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate effectiveFrom;
    
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate effectiveTo;
    
    private UUID createdBy;
    private UUID updatedBy;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    
    // Nested collections
    private Set<HolidayDTO> holidays;
    private Set<WeeklyOffConfigDTO> weeklyOffConfigs;
    private Set<CalendarAssignmentDTO> assignments;
}
