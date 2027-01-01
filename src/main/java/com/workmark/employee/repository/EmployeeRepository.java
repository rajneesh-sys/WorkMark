package com.workmark.employee.repository;

import com.workmark.employee.entity.Employee;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EmployeeRepository extends JpaRepository<Employee, UUID> {
    Optional<Employee> findByIdAndCompanyId(UUID id, UUID companyId);
    Optional<Employee> findByIdAndCompanyIdAndManagerId(UUID id, UUID companyId, UUID managerId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Employee e where e.id = :id and e.companyId = :companyId")
    Optional<Employee> findForUpdateByIdAndCompanyId(@Param("id") UUID id, @Param("companyId") UUID companyId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select e from Employee e
            where e.id = :id and e.companyId = :companyId and e.managerId = :managerId
            """)
    Optional<Employee> findForUpdateByIdAndCompanyIdAndManagerId(@Param("id") UUID id,
                                                                  @Param("companyId") UUID companyId,
                                                                  @Param("managerId") UUID managerId);
    Page<Employee> findAllByCompanyId(UUID companyId, Pageable pageable);
    Page<Employee> findAllByCompanyIdAndManagerId(UUID companyId, UUID managerId, Pageable pageable);
    Page<Employee> findAllByCompanyIdAndId(UUID companyId, UUID id, Pageable pageable);
    @Query("""
            select e from Employee e
            where e.companyId = :companyId
              and (lower(e.firstName) like lower(concat('%', :query, '%'))
                or lower(e.lastName) like lower(concat('%', :query, '%'))
                or lower(e.email) like lower(concat('%', :query, '%'))
                or lower(e.employeeCode) like lower(concat('%', :query, '%')))
            """)
    Page<Employee> search(@Param("companyId") UUID companyId, @Param("query") String query, Pageable pageable);
    @Query("""
            select e from Employee e
            where e.companyId = :companyId and e.managerId = :managerId
              and (lower(e.firstName) like lower(concat('%', :query, '%'))
                or lower(e.lastName) like lower(concat('%', :query, '%'))
                or lower(e.email) like lower(concat('%', :query, '%'))
                or lower(e.employeeCode) like lower(concat('%', :query, '%')))
            """)
    Page<Employee> searchDirectReports(@Param("companyId") UUID companyId, @Param("managerId") UUID managerId,
                                       @Param("query") String query, Pageable pageable);
    @Query("""
            select e from Employee e
            where e.companyId = :companyId and e.id = :employeeId
              and (lower(e.firstName) like lower(concat('%', :query, '%'))
                or lower(e.lastName) like lower(concat('%', :query, '%'))
                or lower(e.email) like lower(concat('%', :query, '%'))
                or lower(e.employeeCode) like lower(concat('%', :query, '%')))
            """)
    Page<Employee> searchById(@Param("companyId") UUID companyId, @Param("employeeId") UUID employeeId,
                              @Param("query") String query, Pageable pageable);
    boolean existsByCompanyIdAndEmployeeCodeIgnoreCase(UUID companyId, String code);
    boolean existsByCompanyIdAndEmailIgnoreCase(UUID companyId, String email);
    boolean existsByCompanyIdAndEmployeeCodeIgnoreCaseAndIdNot(UUID companyId, String code, UUID id);
    boolean existsByCompanyIdAndEmailIgnoreCaseAndIdNot(UUID companyId, String email, UUID id);
    boolean existsByIdAndCompanyId(UUID id, UUID companyId);
    boolean existsByCompanyIdAndDepartmentId(UUID companyId, UUID departmentId);
    @Query("select e from Employee e where e.companyId = :companyId and lower(e.employeeCode) in :codes")
    List<Employee> findAllByCompanyIdAndEmployeeCodeLowerIn(@Param("companyId") UUID companyId,
                                                            @Param("codes") Collection<String> codes);
    @Query("select e from Employee e where e.companyId = :companyId and lower(e.email) in :emails")
    List<Employee> findAllByCompanyIdAndEmailLowerIn(@Param("companyId") UUID companyId,
                                                     @Param("emails") Collection<String> emails);

    /** Deterministic keyset page used by the accrual scheduler; never loads a whole tenant. */
    @Query(value = """
            select * from employees
            where company_id = :companyId and id > :afterId
            order by id
            limit :batch
            """, nativeQuery = true)
    List<Employee> findBatchAfter(@Param("companyId") UUID companyId, @Param("afterId") UUID afterId,
                                  @Param("batch") int batch);

    @Query(value = """
            select * from employees
            where company_id = :companyId
            order by id
            limit :batch
            """, nativeQuery = true)
    List<Employee> findFirstBatch(@Param("companyId") UUID companyId, @Param("batch") int batch);

    long countByCompanyId(UUID companyId);
}
