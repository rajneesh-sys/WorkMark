package com.workmark.holiday.exception;

/**
 * Exception thrown when holiday calendar is not found
 */
public class CalendarNotFoundException extends RuntimeException {
    public CalendarNotFoundException(String message) {
        super(message);
    }
    
    public CalendarNotFoundException(String message, Throwable cause) {
        super(message, cause);
    }
}
