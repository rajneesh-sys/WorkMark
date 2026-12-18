package com.workmark.auth.repository;

import com.workmark.auth.entity.UserAccount;
import com.workmark.auth.entity.UserRole;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

public interface UserAccountRepository extends JpaRepository<UserAccount, UUID> {
    Optional<UserAccount> findByEmailIgnoreCase(String email);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserAccount u where lower(u.email) = lower(:email)")
    Optional<UserAccount> findForUpdateByEmailIgnoreCase(@Param("email") String email);
    boolean existsByEmailIgnoreCase(String email);
    @Query("select lower(u.email) from UserAccount u where lower(u.email) in :emails")
    List<String> findExistingEmailsLower(@Param("emails") java.util.Collection<String> emails);
    boolean existsByCompanyIdAndEmployeeId(UUID companyId, UUID employeeId);
    boolean existsByRole(UserRole role);
    @Query("""
            select count(u) > 0 from UserAccount u
            where u.id = :userId and u.active = true and u.tokenVersion = :version
              and (u.companyId is null or exists (
                  select c.id from Company c where c.id = u.companyId
                    and c.status = com.workmark.company.entity.CompanyStatus.ACTIVE))
            """)
    boolean isTokenCurrentlyValid(@Param("userId") UUID userId, @Param("version") int version);
    @Modifying
    @Query("""
            update UserAccount u set u.tokenVersion = u.tokenVersion + 1, u.rowVersion = u.rowVersion + 1,
                u.passwordResetTokenHash = null, u.passwordResetExpiresAt = null, u.passwordResetRequestedAt = null
            where u.companyId = :companyId
            """)
    int invalidateCompanyTokens(@Param("companyId") UUID companyId);
    long countByRole(UserRole role);
    List<UserAccount> findAllByCompanyIdAndEmployeeIdAndActiveTrue(UUID companyId, UUID employeeId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserAccount u where u.companyId = :companyId and u.role = com.workmark.auth.entity.UserRole.COMPANY_ADMIN order by u.createdAt, u.id")
    List<UserAccount> findCompanyAdminsForUpdate(@Param("companyId") UUID companyId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserAccount u where u.companyId = :companyId and u.employeeId = :employeeId")
    List<UserAccount> findAllForUpdateByCompanyIdAndEmployeeId(@Param("companyId") UUID companyId,
                                                                 @Param("employeeId") UUID employeeId);

    @Query("select u from UserAccount u where u.activationTokenHash = :tokenHash")
    Optional<UserAccount> findForActivationByTokenHash(@Param("tokenHash") String tokenHash);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserAccount u where u.id = :id")
    Optional<UserAccount> findForUpdateById(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserAccount u where u.id = :id and u.companyId = :companyId")
    Optional<UserAccount> findForUpdateByIdAndCompanyId(@Param("id") UUID id,
                                                          @Param("companyId") UUID companyId);

    interface ResetAccount {
        UUID getId();
        UUID getCompanyId();
    }

    @Query("""
            select u.id as id, u.companyId as companyId from UserAccount u
            where lower(u.email) = lower(:email) and u.active = true
            """)
    Optional<ResetAccount> findResetAccountByEmail(@Param("email") String email);

    @Query(value = """
            select reset_security_xid is null
                or pg_visible_in_snapshot(reset_security_xid, cast(:snapshot as pg_snapshot))
            from user_accounts where id = :id
            """, nativeQuery = true)
    boolean wasResetSecurityChangeVisible(@Param("id") UUID id, @Param("snapshot") String snapshot);

    @Query("select u.id as id, u.companyId as companyId from UserAccount u where u.passwordResetTokenHash = :tokenHash")
    Optional<ResetAccount> findResetAccountByTokenHash(@Param("tokenHash") String tokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserAccount u where u.passwordResetTokenHash = :tokenHash")
    Optional<UserAccount> findForPasswordResetByTokenHash(@Param("tokenHash") String tokenHash);
}
