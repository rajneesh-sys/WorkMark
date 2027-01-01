package com.workmark.leave.repository;

import com.workmark.leave.entity.LeaveBalanceEntry;
import com.workmark.leave.entity.LeaveTransactionType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public interface LeaveBalanceEntryRepository extends JpaRepository<LeaveBalanceEntry, UUID> {
    @Query(value = """
            select coalesce(sum(entry.delta_days), 0.00) - coalesce((
                select sum(least(source.delta_days, greatest(
                    source.delta_days + coalesce((
                        select sum(case when allocation.application_type = 'RESTORATION'
                                        then allocation.amount_days else -allocation.amount_days end)
                        from leave_balance_entry_allocations allocation
                        join leave_balance_entries application
                          on application.company_id = allocation.company_id
                         and application.id = allocation.application_entry_id
                        where allocation.company_id = source.company_id
                          and allocation.source_entry_id = source.id
                          and application.effective_at <= :asOf
                    ), 0.00), 0.00)))
                from leave_balance_entries source
                where source.company_id = :companyId and source.employee_id = :employeeId
                  and source.leave_type = :leaveType and source.transaction_type = 'CARRY_FORWARD'
                  and source.operation_id is not null and source.delta_days > 0
                  and source.effective_at <= :asOf and source.expires_at <= :asOf
                  and not exists (
                      select 1 from leave_balance_entries expiry
                      where expiry.company_id = source.company_id
                        and expiry.related_entry_id = source.id
                        and expiry.transaction_type = 'EXPIRY'
                        and expiry.effective_at <= :asOf
                  )
            ), 0.00)
            from leave_balance_entries entry
            where entry.company_id = :companyId and entry.employee_id = :employeeId
              and entry.leave_type = :leaveType and entry.effective_at <= :asOf
              and (
                  entry.expires_at is null
                  or entry.operation_id is not null
                  or entry.expires_at > :asOf
                  or exists (
                      select 1 from leave_balance_entries expiry
                      where expiry.company_id = entry.company_id
                        and expiry.related_entry_id = entry.id
                        and expiry.transaction_type = 'EXPIRY'
                        and expiry.effective_at <= :asOf
                  )
              )
            """, nativeQuery = true)
    BigDecimal balance(@Param("companyId") UUID companyId, @Param("employeeId") UUID employeeId,
                       @Param("leaveType") String leaveType, @Param("asOf") Instant asOf);

    @Query(value = """
            select coalesce(sum(delta_days), 0.00)
            from leave_balance_entries
            where company_id = :companyId and employee_id = :employeeId and leave_type = :leaveType
              and transaction_type in ('ALLOCATION', 'ACCRUAL')
              and effective_at >= :from and effective_at < :to
            """, nativeQuery = true)
    BigDecimal annualAllocation(@Param("companyId") UUID companyId, @Param("employeeId") UUID employeeId,
                                @Param("leaveType") String leaveType, @Param("from") Instant from,
                                @Param("to") Instant to);

    @Query(value = """
            select coalesce(sum(delta_days), 0.00)
            from leave_balance_entries
            where company_id = :companyId and employee_id = :employeeId and leave_type = :leaveType
              and transaction_type in ('CARRY_FORWARD', 'POLICY_ADJUSTMENT')
              and policy_version_id is not null
              and effective_at >= :from and effective_at < :to
            """, nativeQuery = true)
    BigDecimal carryForwardAllocation(@Param("companyId") UUID companyId, @Param("employeeId") UUID employeeId,
                                      @Param("leaveType") String leaveType, @Param("from") Instant from,
                                      @Param("to") Instant to);

    Page<LeaveBalanceEntry> findAllByCompanyIdAndEmployeeIdOrderByEffectiveAtDesc(
            UUID companyId, UUID employeeId, Pageable pageable);

    boolean existsByLeaveRequestIdAndTransactionType(UUID leaveRequestId, LeaveTransactionType transactionType);
    long countByLeaveRequestIdAndTransactionType(UUID leaveRequestId, LeaveTransactionType transactionType);
    long countByCompanyIdAndEmployeeId(UUID companyId, UUID employeeId);

    java.util.Optional<LeaveBalanceEntry> findByLeaveRequestIdAndTransactionType(
            UUID leaveRequestId, LeaveTransactionType transactionType);
    java.util.Optional<LeaveBalanceEntry> findByCompanyIdAndEmployeeIdAndLeaveRequestIdAndTransactionType(
            UUID companyId, UUID employeeId, UUID leaveRequestId, LeaveTransactionType transactionType);
    java.util.Optional<LeaveBalanceEntry> findByOperationId(UUID operationId);

    @Query(value = """
            select coalesce(sum(delta_days), 0.00)
            from leave_balance_entries
            where company_id = :companyId and employee_id = :employeeId and leave_type = :leaveType
              and operation_id is null
            """, nativeQuery = true)
    BigDecimal untrackedBalance(@Param("companyId") UUID companyId, @Param("employeeId") UUID employeeId,
                                @Param("leaveType") String leaveType);

    @Query(value = """
            select exists (
                select 1 from leave_balance_entries
                where company_id = :companyId and employee_id = :employeeId
                  and leave_type = :leaveType and operation_id is null
            )
            """, nativeQuery = true)
    boolean hasUntrackedEntries(@Param("companyId") UUID companyId, @Param("employeeId") UUID employeeId,
                                @Param("leaveType") String leaveType);

    @Query(value = """
            select *
            from leave_balance_entries
            where company_id = :companyId and employee_id = :employeeId and leave_type = :leaveType
              and delta_days > 0
              and transaction_type in (
                  'ALLOCATION', 'ACCRUAL', 'CARRY_FORWARD', 'MANUAL_ADJUSTMENT',
                  'POLICY_ADJUSTMENT', 'ELIGIBILITY_ADJUSTMENT'
              )
              and effective_at <= :asOf
              and (expires_at is null or expires_at > :asOf)
            order by expires_at nulls last, effective_at, id
            """, nativeQuery = true)
    java.util.List<LeaveBalanceEntry> findOpenCreditLots(@Param("companyId") UUID companyId,
                                                         @Param("employeeId") UUID employeeId,
                                                         @Param("leaveType") String leaveType,
                                                         @Param("asOf") Instant asOf);

    @Query(value = """
            select coalesce(source.delta_days, 0.00)
                   + coalesce(sum(case when allocation.application_type = 'RESTORATION'
                                       then allocation.amount_days else -allocation.amount_days end), 0.00)
            from leave_balance_entries source
            left join leave_balance_entry_allocations allocation
              on allocation.company_id = source.company_id
             and allocation.source_entry_id = source.id
            where source.company_id = :companyId and source.id = :sourceEntryId
            group by source.delta_days
            """, nativeQuery = true)
    BigDecimal remainingCreditLot(@Param("companyId") UUID companyId,
                                  @Param("sourceEntryId") UUID sourceEntryId);

    @Query(value = """
            select coalesce(sum(delta_days), 0.00)
            from leave_balance_entries
            where company_id = :companyId and employee_id = :employeeId and leave_type = :leaveType
              and effective_at >= :from and effective_at < :to
              and transaction_type = 'CONSUMPTION'
            """, nativeQuery = true)
    BigDecimal consumedDays(@Param("companyId") UUID companyId, @Param("employeeId") UUID employeeId,
                            @Param("leaveType") String leaveType, @Param("from") Instant from,
                            @Param("to") Instant to);

    @Query(value = """
            select *
            from leave_balance_entries
            where company_id = :companyId and employee_id = :employeeId and leave_type = :leaveType
              and transaction_type in ('CARRY_FORWARD', 'POLICY_ADJUSTMENT')
              and expires_at is not null and expires_at <= :asOf
              and effective_at <= :asOf
            order by expires_at, effective_at, id
            """, nativeQuery = true)
    java.util.List<LeaveBalanceEntry> findExpiredCarryForwardLots(
            @Param("companyId") UUID companyId, @Param("employeeId") UUID employeeId,
            @Param("leaveType") String leaveType, @Param("asOf") Instant asOf);

    @Query(value = """
            select *
            from leave_balance_entries
            where company_id = :companyId and employee_id = :employeeId and leave_type = :leaveType
              and transaction_type in ('ALLOCATION', 'ACCRUAL')
              and policy_year_start = :policyYearStart
              and effective_at <= :asOf
            order by effective_at, id
            """, nativeQuery = true)
    java.util.List<LeaveBalanceEntry> findAccrualLotsForPolicyYear(
            @Param("companyId") UUID companyId, @Param("employeeId") UUID employeeId,
            @Param("leaveType") String leaveType, @Param("policyYearStart") java.time.LocalDate policyYearStart,
            @Param("asOf") Instant asOf);

    /** Policy years that still hold tracked accrual lots not yet retired by a year-end carry-forward. */
    @Query(value = """
            select distinct source.policy_year_start as "policyYearStart",
                            source.policy_version_id as "policyVersionId"
            from leave_balance_entries source
            where source.company_id = :companyId and source.employee_id = :employeeId
              and source.leave_type = :leaveType
              and source.transaction_type in ('ALLOCATION', 'ACCRUAL')
              and source.operation_id is not null
              and source.policy_year_start is not null
              and not exists (
                  select 1 from leave_balance_source_lot_retirements retirement
                  where retirement.company_id = source.company_id
                    and retirement.source_entry_id = source.id
              )
            order by source.policy_year_start
            """, nativeQuery = true)
    java.util.List<UnretiredPolicyYear> findUnretiredAccrualLotYears(
            @Param("companyId") UUID companyId, @Param("employeeId") UUID employeeId,
            @Param("leaveType") String leaveType);

    @Query(value = """
            select exists (
                select 1 from leave_balance_entries lot
                where lot.company_id = :companyId and lot.employee_id = :employeeId
                  and lot.leave_type = :leaveType
                  and lot.transaction_type in ('CARRY_FORWARD', 'POLICY_ADJUSTMENT')
                  and lot.policy_version_id is not null
                  and lot.expires_at is not null and lot.expires_at <= :asOf
                  and lot.effective_at <= :asOf
                  and not exists (
                      select 1 from leave_balance_entries expiry
                      where expiry.company_id = lot.company_id
                        and expiry.related_entry_id = lot.id
                        and expiry.transaction_type = 'EXPIRY'
                  )
            )
            """, nativeQuery = true)
    boolean hasUnexpiredDueCarryForward(@Param("companyId") UUID companyId,
                                        @Param("employeeId") UUID employeeId,
                                        @Param("leaveType") String leaveType,
                                        @Param("asOf") Instant asOf);

    interface UnretiredPolicyYear {
        java.time.LocalDate getPolicyYearStart();
        UUID getPolicyVersionId();
    }
}
