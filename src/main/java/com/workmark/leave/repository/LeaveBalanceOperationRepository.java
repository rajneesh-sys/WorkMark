package com.workmark.leave.repository;

import com.workmark.leave.entity.LeaveBalanceOperation;
import com.workmark.leave.entity.LeaveBalanceOperationType;
import com.workmark.leave.entity.LeaveBalanceEntry;
import com.workmark.leave.entity.LeaveType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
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

    @Query("""
            select coalesce(sum(operation.entitlementDeltaDays), 0)
            from LeaveBalanceOperation operation
            left join LeaveBalanceEntry entry on entry.operationId = operation.id
            where operation.companyId = :companyId
              and operation.employeeId = :employeeId
              and operation.leaveType = :leaveType
              and operation.policyVersionId = :policyVersionId
              and operation.policyYearStart = :policyYearStart
              and operation.operationType in :operationTypes
              and ((entry.id is not null and entry.effectiveAt <= :asOf)
                   or (entry.id is null and operation.createdAt <= :asOf))
            """)
    BigDecimal sumEarnedEntitlementAsOf(@Param("companyId") UUID companyId,
                                        @Param("employeeId") UUID employeeId,
                                        @Param("leaveType") LeaveType leaveType,
                                        @Param("policyVersionId") UUID policyVersionId,
                                        @Param("policyYearStart") LocalDate policyYearStart,
                                        @Param("operationTypes") List<LeaveBalanceOperationType> operationTypes,
                                        @Param("asOf") Instant asOf);

    boolean existsByCompanyIdAndEmployeeIdAndLeaveTypeAndOperationTypeAndRelatedEntryId(
            UUID companyId, UUID employeeId, LeaveType leaveType,
            LeaveBalanceOperationType operationType, UUID relatedEntryId);

    boolean existsByCompanyIdAndEmployeeIdAndLeaveTypeAndOperationTypeIn(
            UUID companyId, UUID employeeId, LeaveType leaveType,
            List<LeaveBalanceOperationType> operationTypes);

    @Query("""
            select operation.idempotencyKey
            from LeaveBalanceOperation operation
            where operation.companyId = :companyId
              and operation.employeeId = :employeeId
              and operation.leaveType = :leaveType
              and operation.operationType in :operationTypes
            """)
    List<String> findIdempotencyKeys(@Param("companyId") UUID companyId,
                                     @Param("employeeId") UUID employeeId,
                                     @Param("leaveType") LeaveType leaveType,
                                     @Param("operationTypes") List<LeaveBalanceOperationType> operationTypes);
}
