package com.workmark.holiday.mapper;

import com.workmark.holiday.dto.*;
import com.workmark.holiday.entity.*;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;

/**
 * Mapper for converting between Holiday entities and DTOs
 */
@Component
public class HolidayCalendarMapper {
    
    public HolidayCalendarDTO toDTO(HolidayCalendar entity) {
        if (entity == null) {
            return null;
        }
        
        return HolidayCalendarDTO.builder()
            .id(entity.getId())
            .companyId(entity.getCompanyId())
            .calendarName(entity.getCalendarName())
            .year(entity.getYear())
            .status(entity.getStatus().name())
            .effectiveFrom(entity.getEffectiveFrom())
            .effectiveTo(entity.getEffectiveTo())
            .createdBy(entity.getCreatedBy())
            .updatedBy(entity.getUpdatedBy())
            .createdAt(entity.getCreatedAt())
            .updatedAt(entity.getUpdatedAt())
            .build();
    }
    
    public HolidayDTO toDTO(Holiday entity) {
        if (entity == null) {
            return null;
        }
        
        return HolidayDTO.builder()
            .id(entity.getId())
            .calendarId(entity.getCalendar() != null ? entity.getCalendar().getId() : null)
            .holidayDate(entity.getHolidayDate())
            .holidayName(entity.getHolidayName())
            .holidayType(entity.getHolidayType().name())
            .description(entity.getDescription())
            .createdAt(entity.getCreatedAt())
            .build();
    }
    
    public WeeklyOffConfigDTO toDTO(WeeklyOffConfig entity) {
        if (entity == null) {
            return null;
        }
        
        String dayName = null;
        try {
            dayName = DayOfWeek.of(entity.getDayOfWeek()).name();
        } catch (Exception e) {
            dayName = "UNKNOWN";
        }
        
        return WeeklyOffConfigDTO.builder()
            .id(entity.getId())
            .calendarId(entity.getCalendar() != null ? entity.getCalendar().getId() : null)
            .dayOfWeek(entity.getDayOfWeek())
            .dayName(dayName)
            .effectiveFrom(entity.getEffectiveFrom())
            .effectiveTo(entity.getEffectiveTo())
            .build();
    }
    
    public CalendarAssignmentDTO toDTO(CalendarAssignment entity) {
        if (entity == null) {
            return null;
        }
        
        return CalendarAssignmentDTO.builder()
            .id(entity.getId())
            .calendarId(entity.getCalendar() != null ? entity.getCalendar().getId() : null)
            .employeeId(entity.getEmployeeId())
            .departmentId(entity.getDepartmentId())
            .locationId(entity.getLocationId())
            .companyId(entity.getCompanyId())
            .effectiveFrom(entity.getEffectiveFrom())
            .effectiveTo(entity.getEffectiveTo())
            .assignmentLevel(entity.getAssignmentLevel().name())
            .assignedBy(entity.getAssignedBy())
            .createdAt(entity.getCreatedAt())
            .build();
    }
}
