package com.workmark.leave.repository;

import com.workmark.leave.entity.LeavePolicyVersionDepartment;
import com.workmark.leave.entity.LeavePolicyVersionDepartment.Key;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface LeavePolicyVersionDepartmentRepository extends JpaRepository<LeavePolicyVersionDepartment, Key> {
    List<LeavePolicyVersionDepartment> findAllByCompanyIdAndPolicyVersionId(UUID companyId, UUID policyVersionId);

    List<LeavePolicyVersionDepartment> findAllByCompanyId(UUID companyId);
}
