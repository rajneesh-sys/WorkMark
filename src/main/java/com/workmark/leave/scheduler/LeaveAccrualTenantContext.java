package com.workmark.leave.scheduler;

import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeaveType;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Immutable per-tenant, per-run inputs loaded once so employee processing performs no repeated lookups. */
public record LeaveAccrualTenantContext(UUID runId, UUID companyId, LeaveAccrualProcessingMode configuredMode,
                                        LeaveAccrualProcessingMode mode, ZoneId zone, LocalDate today,
                                        LocalDate lookbackFloor, UUID authorizedActor,
                                        Map<LeaveType, List<PolicyVersionScope>> policiesByType,
                                        Map<UUID, LeavePolicyVersion> allVersionsById,
                                        List<DateInterval> archivedIntervals,
                                        LeaveAccrualRunCounters counters) {

    public List<PolicyVersionScope> policies(LeaveType leaveType) {
        return policiesByType.getOrDefault(leaveType, List.of());
    }

    /** A policy version with its finalized department scope; {@code departmentIds == null} means all employees. */
    public record PolicyVersionScope(LeavePolicyVersion version, Set<UUID> departmentIds,
                                     LeaveAccrualReasonCode unsupportedReason) {
        public boolean appliesTo(UUID departmentId) {
            return departmentIds == null || (departmentId != null && departmentIds.contains(departmentId));
        }

        public boolean supported() {
            return unsupportedReason == null;
        }
    }

    /** Company-local dates; {@code endExclusive == null} means open-ended. */
    public record DateInterval(LocalDate start, LocalDate endExclusive) {
        public boolean contains(LocalDate date) {
            return !date.isBefore(start) && (endExclusive == null || date.isBefore(endExclusive));
        }
    }
}
