package com.workmark.auth.entity;

import com.workmark.common.entity.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;
import java.util.Locale;

@Entity
@Table(name = "user_accounts")
public class UserAccount extends AuditedEntity {
    @Id
    private UUID id;
    @Column(name = "company_id")
    private UUID companyId;
    @Column(name = "employee_id")
    private UUID employeeId;
    @Column(name = "display_name", length = 160)
    private String displayName;
    @Column(nullable = false, unique = true, length = 254)
    private String email;
    @Column(name = "password_hash", length = 100)
    private String passwordHash;
    @Column(name = "activation_token_hash", length = 64)
    private String activationTokenHash;
    @Column(name = "activation_expires_at")
    private Instant activationExpiresAt;
    @Column(name = "activation_resent_at")
    private Instant activationResentAt;
    @Column(name = "password_reset_token_hash", length = 64)
    private String passwordResetTokenHash;
    @Column(name = "password_reset_expires_at")
    private Instant passwordResetExpiresAt;
    @Column(name = "password_reset_requested_at")
    private Instant passwordResetRequestedAt;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private UserRole role;
    @Column(nullable = false)
    private boolean active;
    @Column(name = "token_version", nullable = false)
    private int tokenVersion;
    @Column(name = "reset_security_generation", nullable = false, insertable = false, updatable = false)
    private long resetSecurityGeneration;
    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    protected UserAccount() {}
    public UserAccount(UUID companyId, String email, String passwordHash, UserRole role) {
        this(companyId, null, email, passwordHash, role);
    }

    public UserAccount(UUID companyId, String displayName, String email, String passwordHash, UserRole role) {
        this.id = UUID.randomUUID();
        this.companyId = companyId;
        this.displayName = displayName;
        this.email = email.toLowerCase(Locale.ROOT);
        this.passwordHash = passwordHash;
        this.role = role;
        this.active = true;
    }
    public UUID getId() { return id; }
    public UUID getCompanyId() { return companyId; }
    public UUID getEmployeeId() { return employeeId; }
    public String getDisplayName() { return displayName; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public String getActivationTokenHash() { return activationTokenHash; }
    public Instant getActivationExpiresAt() { return activationExpiresAt; }
    public Instant getActivationResentAt() { return activationResentAt; }
    public String getPasswordResetTokenHash() { return passwordResetTokenHash; }
    public Instant getPasswordResetExpiresAt() { return passwordResetExpiresAt; }
    public Instant getPasswordResetRequestedAt() { return passwordResetRequestedAt; }
    public UserRole getRole() { return role; }
    public boolean isActive() { return active; }
    public int getTokenVersion() { return tokenVersion; }
    public long getResetSecurityGeneration() { return resetSecurityGeneration; }
    public void invalidateTokens() { tokenVersion++; }
    public void reactivate() {
        active = true;
        invalidateTokens();
    }
    public void deactivate() {
        if (active) {
            active = false;
            invalidateTokens();
            resetPasswordToken();
        }
    }
    public void setEmployeeId(UUID employeeId) { this.employeeId = employeeId; }
    public void requireActivation(String tokenHash, Instant expiresAt) {
        passwordHash = null;
        active = false;
        activationTokenHash = tokenHash;
        activationExpiresAt = expiresAt;
        passwordResetTokenHash = null;
        passwordResetExpiresAt = null;
        passwordResetRequestedAt = null;
    }
    public void resendActivation(String tokenHash, Instant expiresAt, Instant now) {
        requireActivation(tokenHash, expiresAt);
        activationResentAt = now;
    }
    public void activate(String encodedPassword) {
        passwordHash = encodedPassword;
        active = true;
        activationTokenHash = null;
        activationExpiresAt = null;
    }
    public void changePassword(String passwordHash) {
        this.passwordHash = passwordHash;
        invalidateTokens();
        resetPasswordToken();
    }
    public void requirePasswordReset(String tokenHash, Instant expiresAt, Instant requestedAt) {
        passwordResetTokenHash = tokenHash;
        passwordResetExpiresAt = expiresAt;
        passwordResetRequestedAt = requestedAt;
    }
    public void resetPassword(String encodedPassword) {
        changePassword(encodedPassword);
    }

    public void resetPasswordToken() {
        passwordResetTokenHash = null;
        passwordResetExpiresAt = null;
        passwordResetRequestedAt = null;
    }
}
