package com.workmark.leave.repository;

import com.workmark.leave.entity.LeaveAccrualEligibility;
import com.workmark.leave.entity.LeaveAccrualEligibilityStatus;
import com.workmark.leave.entity.LeaveType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

public interface LeaveAccrualEligibilityRepository extends JpaRepository<LeaveAccrualEligibility, UUID> {
    Optional<LeaveAccrualEligibility> findByCompanyIdAndEmployeeIdAndLeaveType(
            UUID companyId, UUID employeeId, LeaveType leaveType);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select eligibility from LeaveAccrualEligibility eligibility
            where eligibility.companyId = :companyId
              and eligibility.employeeId = :employeeId
              and eligibility.leaveType = :leaveType
            """)
    Optional<LeaveAccrualEligibility> findForUpdate(
            @Param("companyId") UUID companyId,
            @Param("employeeId") UUID employeeId,
            @Param("leaveType") LeaveType leaveType);

    boolean existsByCompanyIdAndEmployeeIdAndLeaveTypeAndStatus(
            UUID companyId, UUID employeeId, LeaveType leaveType, LeaveAccrualEligibilityStatus status);

    List<LeaveAccrualEligibility> findAllByCompanyIdAndLeaveTypeAndStatus(
            UUID companyId, LeaveType leaveType, LeaveAccrualEligibilityStatus status);
}
