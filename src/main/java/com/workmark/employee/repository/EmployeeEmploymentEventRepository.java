package com.workmark.employee.repository;

import com.workmark.employee.entity.EmployeeEmploymentEvent;
import com.workmark.employee.entity.EmployeeEmploymentEvent.EmploymentEventType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface EmployeeEmploymentEventRepository extends JpaRepository<EmployeeEmploymentEvent, UUID> {
    List<EmployeeEmploymentEvent> findAllByCompanyIdAndEmployeeIdOrderByEffectiveOnAscCreatedAtAsc(
            UUID companyId, UUID employeeId);

    boolean existsByCompanyIdAndEmployeeIdAndEventType(UUID companyId, UUID employeeId,
                                                       EmploymentEventType eventType);
}
