package com.workmark.leave.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LeaveReconciliationCaseApproveRequest(
        @NotBlank @Size(max = 1000) String reason) {}
