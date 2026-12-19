package com.workmark.leave.repository;

import com.workmark.leave.entity.LeaveBalanceOperation;
import com.workmark.leave.entity.LeaveBalanceOperationType;
import com.workmark.leave.entity.LeaveType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LeaveBalanceOperationRepository extends JpaRepository<LeaveBalanceOperation, UUID> {
    Optional<LeaveBalanceOperation> findByCompanyIdAndEmployeeIdAndLeaveTypeAndIdempotencyKey(
            UUID companyId, UUID employeeId, LeaveType leaveType, String idempotencyKey);

    @Query("""
            select coalesce(sum(operation.entitlementDeltaDays), 0)
            from LeaveBalanceOperation operation
            where operation.companyId = :companyId
              and operation.employeeId = :employeeId
              and operation.leaveType = :leaveType
              and operation.policyVersionId = :policyVersionId
              and operation.policyYearStart = :policyYearStart
              and operation.operationType in :operationTypes
            """)
    BigDecimal sumEarnedEntitlement(@Param("companyId") UUID companyId,
                                   @Param("employeeId") UUID employeeId,
                                   @Param("leaveType") LeaveType leaveType,
                                   @Param("policyVersionId") UUID policyVersionId,
                                   @Param("policyYearStart") LocalDate policyYearStart,
                                   @Param("operationTypes") List<LeaveBalanceOperationType> operationTypes);

    boolean existsByCompanyIdAndEmployeeIdAndLeaveTypeAndOperationTypeAndRelatedEntryId(
            UUID companyId, UUID employeeId, LeaveType leaveType,
            LeaveBalanceOperationType operationType, UUID relatedEntryId);

    boolean existsByCompanyIdAndEmployeeIdAndLeaveTypeAndOperationTypeIn(
            UUID companyId, UUID employeeId, LeaveType leaveType,
            List<LeaveBalanceOperationType> operationTypes);
}
