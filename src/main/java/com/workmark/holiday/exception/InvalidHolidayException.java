package com.workmark.holiday.exception;

/**
 * Exception thrown when holiday configuration is invalid
 */
public class InvalidHolidayException extends RuntimeException {
    public InvalidHolidayException(String message) {
        super(message);
    }
    
    public InvalidHolidayException(String message, Throwable cause) {
        super(message, cause);
    }
}
