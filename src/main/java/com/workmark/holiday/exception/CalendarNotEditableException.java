package com.workmark.holiday.exception;

/**
 * Exception thrown when attempting to modify a published calendar
 */
public class CalendarNotEditableException extends RuntimeException {
    public CalendarNotEditableException(String message) {
        super(message);
    }
    
    public CalendarNotEditableException(String message, Throwable cause) {
        super(message, cause);
    }
}
