package com.workmark.employee.repository;

import com.workmark.employee.entity.EmployeeEmploymentPeriod;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EmployeeEmploymentPeriodRepository extends JpaRepository<EmployeeEmploymentPeriod, UUID> {
    List<EmployeeEmploymentPeriod> findAllByCompanyIdAndEmployeeIdOrderByEffectiveFromAsc(
            UUID companyId, UUID employeeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select period from EmployeeEmploymentPeriod period
            where period.companyId = :companyId
              and period.employeeId = :employeeId
              and period.effectiveTo is null
            """)
    Optional<EmployeeEmploymentPeriod> findOpenForUpdate(@Param("companyId") UUID companyId,
                                                         @Param("employeeId") UUID employeeId);
}
