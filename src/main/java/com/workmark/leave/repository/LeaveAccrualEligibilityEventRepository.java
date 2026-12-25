package com.workmark.leave.repository;

import com.workmark.leave.entity.LeaveAccrualEligibilityEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface LeaveAccrualEligibilityEventRepository
        extends JpaRepository<LeaveAccrualEligibilityEvent, UUID> {
    List<LeaveAccrualEligibilityEvent> findAllByCompanyIdAndEmployeeIdOrderByCreatedAtAsc(
            UUID companyId, UUID employeeId);
}
