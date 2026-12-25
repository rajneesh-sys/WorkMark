package com.workmark.leave.dto;

import com.workmark.leave.entity.LeaveAccrualEligibilityStatus;
import com.workmark.leave.service.LeaveEntitlementPreviewService.ReconciliationAssessment;

public record LeaveReconciliationPreviewView(
        String assessmentFingerprint,
        LeaveAccrualEligibilityStatus eligibilityStatus,
        boolean adjustmentRequired,
        ReconciliationAssessment assessment) {}
