package com.workmark.holiday.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * DTO for Calendar Assignment - Request/Response
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CalendarAssignmentDTO {
    private UUID id;
    private UUID calendarId;
    private UUID employeeId;
    private UUID departmentId;
    private UUID locationId;
    private UUID companyId;
    
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate effectiveFrom;
    
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate effectiveTo;
    
    private String assignmentLevel;  // EMPLOYEE, DEPARTMENT, LOCATION, COMPANY
    private UUID assignedBy;
    private OffsetDateTime createdAt;
}
