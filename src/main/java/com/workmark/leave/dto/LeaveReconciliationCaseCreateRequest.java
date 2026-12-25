package com.workmark.leave.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record LeaveReconciliationCaseCreateRequest(
        @NotBlank @Pattern(regexp = "^[a-f0-9]{64}$") String assessmentFingerprint,
        @NotBlank @Size(max = 1000) String evidenceReference,
        @NotBlank @Size(max = 1000) String reason) {}
