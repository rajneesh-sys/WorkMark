package com.workmark.leave.scheduler;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface LeaveAccrualTenantControlRepository extends JpaRepository<LeaveAccrualTenantControl, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select control from LeaveAccrualTenantControl control where control.companyId = :companyId")
    Optional<LeaveAccrualTenantControl> findForUpdate(@Param("companyId") UUID companyId);
}
