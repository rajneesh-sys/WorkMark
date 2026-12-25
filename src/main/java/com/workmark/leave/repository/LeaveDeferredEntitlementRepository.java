package com.workmark.leave.repository;

import com.workmark.leave.entity.LeaveDeferredEntitlement;
import com.workmark.leave.entity.LeaveType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LeaveDeferredEntitlementRepository extends JpaRepository<LeaveDeferredEntitlement, UUID> {
    Optional<LeaveDeferredEntitlement> findByCreationOperationId(UUID creationOperationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select lot from LeaveDeferredEntitlement lot
            where lot.companyId = :companyId
              and lot.employeeId = :employeeId
              and lot.leaveType = :leaveType
              and lot.state in ('AVAILABLE','PARTIALLY_RELEASED')
              and lot.remainingAmount > 0
              and (lot.expiresAt is null or lot.expiresAt > :asOf)
            order by lot.expiresAt nulls last, lot.effectiveAt, lot.id
            """)
    List<LeaveDeferredEntitlement> findReleaseOrderForUpdate(@Param("companyId") UUID companyId,
                                                              @Param("employeeId") UUID employeeId,
                                                              @Param("leaveType") LeaveType leaveType,
                                                              @Param("asOf") Instant asOf);
}
