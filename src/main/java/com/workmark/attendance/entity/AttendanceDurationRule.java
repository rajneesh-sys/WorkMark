package com.workmark.attendance.entity;

import com.workmark.common.exception.ApiException;
import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

public final class AttendanceDurationRule {
    private static final Duration MINIMUM_PRESENT_DURATION = Duration.ofHours(3);

    private AttendanceDurationRule() {}

    public static Instant normalize(Instant instant) {
        return instant == null ? null : instant.truncatedTo(ChronoUnit.MICROS);
    }

    public static AttendanceStatus automaticStatus(Instant checkIn, Instant checkOut) {
        if (checkOut == null) return AttendanceStatus.IN_PROGRESS;
        return duration(normalize(checkIn), normalize(checkOut)).compareTo(MINIMUM_PRESENT_DURATION) > 0
                ? AttendanceStatus.PRESENT : AttendanceStatus.ABSENT;
    }

    public static Integer workingMinutes(Instant checkIn, Instant checkOut) {
        if (checkOut == null) return null;
        try {
            return Math.toIntExact(duration(normalize(checkIn), normalize(checkOut)).toMinutes());
        } catch (ArithmeticException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Attendance duration is too long");
        }
    }

    public static void validateCorrection(Instant checkIn, Instant checkOut, AttendanceStatus status) {
        if (checkIn == null || status == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Check-in and status are required");
        }
        AttendanceStatus automatic = automaticStatus(checkIn, checkOut);
        if (checkOut == null && status != AttendanceStatus.IN_PROGRESS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Attendance without check-out must be in progress");
        }
        if (checkOut != null && status == AttendanceStatus.IN_PROGRESS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Completed attendance cannot be in progress");
        }
        if (status == AttendanceStatus.PRESENT && automatic != AttendanceStatus.PRESENT) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Present requires more than three hours of work");
        }
        workingMinutes(checkIn, checkOut);
    }

    private static Duration duration(Instant checkIn, Instant checkOut) {
        if (checkIn == null || checkOut.isBefore(checkIn)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Check-out cannot be before check-in");
        }
        return Duration.between(checkIn, checkOut);
    }
}
