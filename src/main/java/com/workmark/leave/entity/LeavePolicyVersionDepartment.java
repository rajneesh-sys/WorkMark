package com.workmark.leave.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "leave_policy_version_departments")
@IdClass(LeavePolicyVersionDepartment.Key.class)
public class LeavePolicyVersionDepartment {
    @Id
    @Column(name = "policy_version_id", nullable = false, updatable = false)
    private UUID policyVersionId;

    @Id
    @Column(name = "department_id", nullable = false, updatable = false)
    private UUID departmentId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    protected LeavePolicyVersionDepartment() {}

    public LeavePolicyVersionDepartment(UUID policyVersionId, UUID companyId, UUID departmentId) {
        this.policyVersionId = policyVersionId;
        this.companyId = companyId;
        this.departmentId = departmentId;
    }

    public UUID getPolicyVersionId() { return policyVersionId; }
    public UUID getDepartmentId() { return departmentId; }
    public UUID getCompanyId() { return companyId; }

    public static final class Key implements Serializable {
        private UUID policyVersionId;
        private UUID departmentId;

        public Key() {}

        public Key(UUID policyVersionId, UUID departmentId) {
            this.policyVersionId = policyVersionId;
            this.departmentId = departmentId;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Key key)) return false;
            return Objects.equals(policyVersionId, key.policyVersionId)
                    && Objects.equals(departmentId, key.departmentId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(policyVersionId, departmentId);
        }
    }
}
