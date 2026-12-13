package com.workmark.holiday.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * DTO for Holiday - Request/Response
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class HolidayDTO {
    private UUID id;
    private UUID calendarId;
    
    @NotNull(message = "Holiday date is required")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate holidayDate;
    
    @NotBlank(message = "Holiday name is required")
    @Size(min = 1, max = 200, message = "Holiday name must be between 1 and 200 characters")
    private String holidayName;
    
    @NotBlank(message = "Holiday type is required")
    @Pattern(regexp = "^(MANDATORY|OPTIONAL)$", message = "Holiday type must be MANDATORY or OPTIONAL")
    private String holidayType;  // MANDATORY, OPTIONAL
    
    @Size(max = 500, message = "Description must not exceed 500 characters")
    private String description;
    
    private OffsetDateTime createdAt;
}
