package com.workmark.leave.scheduler;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Database-backed tenant coordination. A tenant is processed by at most one run at a time through a
 * short-lived lease; expired leases are reclaimable so a crashed replica never blocks a tenant forever.
 * Tenants are served least-recently-started first, so one large tenant cannot starve the others.
 */
@Service
public class LeaveAccrualTenantClaimService {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final LeaveAccrualSchedulerProperties properties;
    private final SecureRandom random = new SecureRandom();

    public LeaveAccrualTenantClaimService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                                          LeaveAccrualSchedulerProperties properties) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.properties = properties;
    }

    /** Ensures claim rows exist for opted-in active tenants, then leases up to {@code limit} of them. */
    public List<UUID> claim(UUID runId, Instant now, int limit) {
        return transactions.execute(status -> {
            jdbc.update("""
                    insert into leave_accrual_tenant_claims (company_id, created_at, updated_at)
                    select company.id, ?, ?
                    from companies company
                    join leave_accrual_tenant_controls control on control.company_id = company.id
                    where company.status = 'ACTIVE' and control.processing_mode <> 'DISABLED'
                    on conflict (company_id) do nothing
                    """, Timestamp.from(now), Timestamp.from(now));
            Instant leaseExpiry = now.plus(properties.getLeaseDuration());
            List<UUID> claimed = jdbc.query("""
                    with claimable as (
                        select claim.company_id
                        from leave_accrual_tenant_claims claim
                        join companies company on company.id = claim.company_id
                        join leave_accrual_tenant_controls control on control.company_id = claim.company_id
                        where company.status = 'ACTIVE'
                          and control.processing_mode <> 'DISABLED'
                          and claim.halted = false
                          and (claim.lease_expires_at is null or claim.lease_expires_at < ?)
                          and (claim.next_eligible_at is null or claim.next_eligible_at <= ?)
                        order by claim.last_run_started_at nulls first, claim.company_id
                        limit ?
                        for update of claim skip locked
                    )
                    update leave_accrual_tenant_claims claim
                    set lease_run_id = ?, lease_expires_at = ?, last_run_started_at = ?,
                        row_version = row_version + 1, updated_at = ?
                    from claimable
                    where claim.company_id = claimable.company_id
                      and (claim.lease_run_id is null or claim.lease_expires_at < ?)
                    returning claim.company_id
                    """, (rs, row) -> rs.getObject("company_id", UUID.class),
                    Timestamp.from(now), Timestamp.from(now), limit,
                    runId, Timestamp.from(leaseExpiry), Timestamp.from(now), Timestamp.from(now),
                    Timestamp.from(now));
            return claimed;
        });
    }

    public boolean renew(UUID runId, UUID companyId, Instant now) {
        Integer updated = transactions.execute(status -> jdbc.update("""
                update leave_accrual_tenant_claims
                set lease_expires_at = ?, row_version = row_version + 1, updated_at = ?
                where company_id = ? and lease_run_id = ? and lease_expires_at >= ?
                """, Timestamp.from(now.plus(properties.getLeaseDuration())), Timestamp.from(now),
                companyId, runId, Timestamp.from(now)));
        return updated != null && updated == 1;
    }

    public UUID cursor(UUID companyId, LeaveAccrualProcessingMode mode) {
        return jdbc.query("""
                select dry_run_cursor_employee_id, execute_cursor_employee_id
                from leave_accrual_tenant_claims where company_id = ?
                """, rs -> rs.next()
                        ? rs.getObject(mode == LeaveAccrualProcessingMode.DRY_RUN
                                ? "dry_run_cursor_employee_id" : "execute_cursor_employee_id", UUID.class)
                        : null, companyId);
    }

    /** Releases the lease and persists the scan cursor; a completed pass clears the cursor. */
    public void release(UUID runId, UUID companyId, LeaveAccrualProcessingMode mode, UUID cursorEmployeeId,
                        boolean passCompleted, Instant now) {
        transactions.executeWithoutResult(status -> jdbc.update("""
                update leave_accrual_tenant_claims
                set lease_run_id = null, lease_expires_at = null,
                    dry_run_cursor_employee_id = case when ? = 'DRY_RUN' then ? else dry_run_cursor_employee_id end,
                    execute_cursor_employee_id = case when ? = 'EXECUTE' then ? else execute_cursor_employee_id end,
                    last_pass_completed_at = case when ? then ? else last_pass_completed_at end,
                    consecutive_failures = 0, next_eligible_at = null,
                    last_failure_class = null, last_failure_detail = null,
                    row_version = row_version + 1, updated_at = ?
                where company_id = ? and lease_run_id = ?
                """, mode.name(), cursorEmployeeId, mode.name(), cursorEmployeeId, passCompleted,
                Timestamp.from(now), Timestamp.from(now), companyId, runId));
    }

    /** Records a tenant-level failure with capped exponential backoff and halts after repeated failures. */
    public FailureState recordFailure(UUID runId, UUID companyId, LeaveAccrualFailureClass failureClass,
                                      String detail, Instant now) {
        return transactions.execute(status -> {
            Integer failures = jdbc.queryForObject("""
                    select consecutive_failures from leave_accrual_tenant_claims where company_id = ? for update
                    """, Integer.class, companyId);
            int attempts = (failures == null ? 0 : failures) + 1;
            boolean halt = !failureClass.isRetryable() || attempts >= properties.getMaxConsecutiveTenantFailures();
            Instant nextEligible = halt ? null : now.plus(backoff(attempts));
            jdbc.update("""
                    update leave_accrual_tenant_claims
                    set lease_run_id = null, lease_expires_at = null,
                        consecutive_failures = ?, next_eligible_at = ?, halted = ?,
                        last_failure_class = ?, last_failure_detail = ?,
                        row_version = row_version + 1, updated_at = ?
                    where company_id = ? and (lease_run_id = ? or lease_run_id is null)
                    """, attempts, nextEligible == null ? null : Timestamp.from(nextEligible), halt,
                    failureClass.name(), detail, Timestamp.from(now), companyId, runId);
            return new FailureState(attempts, halt, nextEligible);
        });
    }

    public boolean resume(UUID companyId, Instant now) {
        Integer updated = transactions.execute(status -> jdbc.update("""
                update leave_accrual_tenant_claims
                set halted = false, consecutive_failures = 0, next_eligible_at = null,
                    lease_run_id = null, lease_expires_at = null,
                    row_version = row_version + 1, updated_at = ?
                where company_id = ? and (halted = true or next_eligible_at is not null)
                """, Timestamp.from(now), companyId));
        return updated != null && updated == 1;
    }

    public long countBacklog() {
        Long count = jdbc.queryForObject(
                """
                select count(*) from leave_accrual_tenant_claims
                where dry_run_cursor_employee_id is not null or execute_cursor_employee_id is not null
                """, Long.class);
        return count == null ? 0 : count;
    }

    public long countHalted() {
        Long count = jdbc.queryForObject(
                "select count(*) from leave_accrual_tenant_claims where halted = true", Long.class);
        return count == null ? 0 : count;
    }

    private Duration backoff(int attempt) {
        long base = properties.getBaseRetryDelay().toMillis();
        long max = properties.getMaxRetryDelay().toMillis();
        long exponent = Math.min(attempt - 1, 20);
        long delay = Math.min(max, base << exponent);
        long jitter = delay / 10 == 0 ? 0 : random.nextLong(delay / 10);
        return Duration.ofMillis(Math.min(max, delay + jitter));
    }

    public record FailureState(int attempts, boolean halted, Instant nextEligibleAt) {}
}
