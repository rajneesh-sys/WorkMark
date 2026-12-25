package com.workmark.leave.repository;

import com.workmark.leave.entity.LeavePolicyVersion;
import com.workmark.leave.entity.LeaveType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LeavePolicyVersionRepository extends JpaRepository<LeavePolicyVersion, UUID> {
    Optional<LeavePolicyVersion> findByIdAndCompanyId(UUID id, UUID companyId);

    Optional<LeavePolicyVersion> findByCompanyIdAndLeaveTypeAndVersion(
            UUID companyId, LeaveType leaveType, int version);

    @Query("""
            select coalesce(max(policy.version), 0)
            from LeavePolicyVersion policy
            where policy.companyId = :companyId and policy.leaveType = :leaveType
            """)
    int findMaximumVersion(@Param("companyId") UUID companyId, @Param("leaveType") LeaveType leaveType);

    @Query("""
            select policy from LeavePolicyVersion policy
            where policy.companyId = :companyId
              and policy.leaveType = :leaveType
              and policy.active = true
              and policy.effectiveFrom <= :date
              and (policy.effectiveTo is null or policy.effectiveTo >= :date)
            order by policy.version desc
            """)
    List<LeavePolicyVersion> findEffective(
            @Param("companyId") UUID companyId,
            @Param("leaveType") LeaveType leaveType,
            @Param("date") LocalDate date);

    List<LeavePolicyVersion> findAllByCompanyIdAndLeaveTypeOrderByVersionDesc(UUID companyId, LeaveType leaveType);

    List<LeavePolicyVersion> findAllByCompanyIdOrderByLeaveTypeAscEffectiveFromAscVersionAsc(UUID companyId);
}
