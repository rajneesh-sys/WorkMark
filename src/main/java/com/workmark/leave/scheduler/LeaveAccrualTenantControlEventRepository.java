package com.workmark.leave.scheduler;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface LeaveAccrualTenantControlEventRepository
        extends JpaRepository<LeaveAccrualTenantControlEvent, UUID> {
    Page<LeaveAccrualTenantControlEvent> findAllByCompanyIdOrderByCreatedAtDesc(UUID companyId, Pageable pageable);
}
