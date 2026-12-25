package com.workmark.leave.repository;

import com.workmark.leave.entity.LeaveEntitlementReconciliationCase;
import com.workmark.leave.entity.LeaveReconciliationCaseStatus;
import com.workmark.leave.entity.LeaveType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

public interface LeaveEntitlementReconciliationCaseRepository
        extends JpaRepository<LeaveEntitlementReconciliationCase, UUID> {
    Optional<LeaveEntitlementReconciliationCase> findByIdAndCompanyId(UUID id, UUID companyId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select reconciliationCase from LeaveEntitlementReconciliationCase reconciliationCase
            where reconciliationCase.id = :id
              and reconciliationCase.companyId = :companyId
            """)
    Optional<LeaveEntitlementReconciliationCase> findForUpdate(
            @Param("id") UUID id, @Param("companyId") UUID companyId);

    Optional<LeaveEntitlementReconciliationCase>
    findByCompanyIdAndEmployeeIdAndLeaveTypeAndStatus(
            UUID companyId, UUID employeeId, LeaveType leaveType, LeaveReconciliationCaseStatus status);

    List<LeaveEntitlementReconciliationCase> findAllByCompanyIdAndLeaveTypeAndStatus(
            UUID companyId, LeaveType leaveType, LeaveReconciliationCaseStatus status);
}
