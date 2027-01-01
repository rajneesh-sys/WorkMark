package com.workmark.leave.scheduler;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;

/**
 * Appends run items. POSTED items must be recorded inside the ledger transaction (the caller's), so the
 * recorder joins an existing transaction when present and opens its own otherwise. Non-posting outcomes
 * are de-duplicated per UTC day so repeated dry runs or persistent flags do not flood the audit table.
 */
@Service
public class LeaveAccrualRunItemRecorder {
    private final LeaveAccrualRunItemRepository items;
    private final TransactionTemplate transactions;
    private final LeaveAccrualSchedulerMetrics metrics;
    private final Clock clock;

    public LeaveAccrualRunItemRecorder(LeaveAccrualRunItemRepository items,
                                       PlatformTransactionManager transactionManager,
                                       LeaveAccrualSchedulerMetrics metrics, Clock clock) {
        this.items = items;
        this.transactions = new TransactionTemplate(transactionManager);
        this.metrics = metrics;
        this.clock = clock;
    }

    public boolean record(LeaveAccrualRunItem item) {
        boolean dedupe = item.getOutcome() != LeaveAccrualItemOutcome.POSTED && item.getEmployeeId() != null
                && item.getLeaveType() != null;
        Boolean recorded = transactions.execute(status -> {
            if (dedupe && hasEquivalentToday(item)) {
                return false;
            }
            items.save(item);
            return true;
        });
        metrics.item(item.getProcessingMode(), item.getEventType(), item.getOutcome(), item.getReasonCode());
        return Boolean.TRUE.equals(recorded);
    }

    public boolean wasPosted(java.util.UUID ledgerOperationId) {
        return ledgerOperationId != null
                && items.existsByLedgerOperationIdAndOutcome(
                        ledgerOperationId, LeaveAccrualItemOutcome.POSTED);
    }

    private boolean hasEquivalentToday(LeaveAccrualRunItem item) {
        Instant since = clock.instant().atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant();
        List<LeaveAccrualRunItem> recent = items.findAllByCompanyIdAndEmployeeIdAndLeaveTypeAndCreatedAtGreaterThanEqual(
                item.getCompanyId(), item.getEmployeeId(), item.getLeaveType(), since);
        return recent.stream().anyMatch(existing -> existing.getOutcome() == item.getOutcome()
                && existing.getEventType() == item.getEventType()
                && existing.getProcessingMode() == item.getProcessingMode()
                && existing.getReasonCode() == item.getReasonCode()
                && Objects.equals(existing.getPolicyVersionId(), item.getPolicyVersionId())
                && Objects.equals(existing.getAccrualPeriodStart(), item.getAccrualPeriodStart())
                && Objects.equals(existing.getPolicyYearStart(), item.getPolicyYearStart())
                && compare(existing.getProposedDeltaDays(), item.getProposedDeltaDays()));
    }

    private static boolean compare(java.math.BigDecimal first, java.math.BigDecimal second) {
        return first == null ? second == null : second != null && first.compareTo(second) == 0;
    }
}
