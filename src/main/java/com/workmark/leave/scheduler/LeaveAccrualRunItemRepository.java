package com.workmark.leave.scheduler;

import com.workmark.leave.entity.LeaveType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface LeaveAccrualRunItemRepository extends JpaRepository<LeaveAccrualRunItem, UUID> {
    Page<LeaveAccrualRunItem> findAllByCompanyIdOrderByCreatedAtDesc(UUID companyId, Pageable pageable);

    Page<LeaveAccrualRunItem> findAllByCompanyIdAndOutcomeOrderByCreatedAtDesc(
            UUID companyId, LeaveAccrualItemOutcome outcome, Pageable pageable);

    List<LeaveAccrualRunItem> findAllByRunIdOrderByCreatedAtAsc(UUID runId);

    long countByRunIdAndOutcome(UUID runId, LeaveAccrualItemOutcome outcome);

    List<LeaveAccrualRunItem> findAllByCompanyIdAndEmployeeIdAndLeaveTypeAndCreatedAtGreaterThanEqual(
            UUID companyId, UUID employeeId, LeaveType leaveType, Instant since);

    @Modifying
    @Query(value = """
            delete from leave_accrual_run_items where id in (
                select id from leave_accrual_run_items where created_at < :cutoff order by created_at limit :batch
            )
            """, nativeQuery = true)
    int purgeOlderThan(@Param("cutoff") Instant cutoff, @Param("batch") int batch);
}
