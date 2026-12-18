package com.workmark.common.exception;

import org.springframework.http.HttpStatus;

import java.util.Map;

/** An {@link ApiException} that also carries field-level details in the response {@code data} map. */
public class ApiFieldException extends ApiException {
    private final Map<String, String> fieldErrors;

    public ApiFieldException(HttpStatus status, String message, Map<String, String> fieldErrors) {
        super(status, message);
        this.fieldErrors = Map.copyOf(fieldErrors);
    }

    public Map<String, String> getFieldErrors() {
        return fieldErrors;
    }
}
