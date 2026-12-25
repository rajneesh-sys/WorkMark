package com.workmark.leave.scheduler;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface LeaveAccrualTenantClaimRepository extends JpaRepository<LeaveAccrualTenantClaim, UUID> {
}
