package com.workmark.leave.dto;

import com.workmark.leave.entity.LeaveReconciliationCaseStatus;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.service.LeaveEntitlementPreviewService.ReconciliationAssessment;

import java.time.Instant;
import java.util.UUID;

public record LeaveReconciliationCaseView(
        UUID id,
        UUID employeeId,
        LeaveType leaveType,
        LeaveReconciliationCaseStatus status,
        UUID requestedBy,
        Instant requestedAt,
        String evidenceReference,
        String requestReason,
        UUID reviewedBy,
        Instant reviewedAt,
        String reviewReason,
        ReconciliationAssessment currentAssessment) {}
