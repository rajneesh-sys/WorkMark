package com.workmark.holiday.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Utility for extracting security context information
 * Provides access to current user ID, roles, and company context
 */
@Component
@Slf4j
public class HolidaySecurityContext {
    
    /**
     * Get current authenticated user ID from Spring Security context
     * Requires authenticated user with proper principal
     * @return UUID of authenticated user
     * @throws SecurityException if user is not authenticated
     */
    public UUID getCurrentUserId() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            
            if (auth == null || !auth.isAuthenticated()) {
                log.warn("No authenticated user found in security context");
                throw new SecurityException("User must be authenticated to access this resource");
            }
            
            Object principal = auth.getPrincipal();
            if (principal instanceof UserPrincipal) {
                UUID userId = ((UserPrincipal) principal).getUserId();
                if (userId != null) {
                    return userId;
                }
            }
            
            // If we reach here, authentication exists but principal is not properly configured
            log.error("Authenticated user does not have UserPrincipal with userId. " +
                     "Principal type: {}, Principal: {}",
                     principal != null ? principal.getClass().getName() : "null",
                     principal);
            throw new SecurityException("User authentication does not contain required identity information");
            
        } catch (SecurityException se) {
            throw se;
        } catch (Exception e) {
            log.error("Error extracting user ID from security context", e);
            throw new SecurityException("Failed to extract user identity from security context", e);
        }
    }
    
    /**
     * Check if current user has HR or COMPANY_ADMIN role
     */
    public boolean isHrOrAdmin() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth == null || !auth.isAuthenticated()) {
                return false;
            }
            
            return auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_HR") || a.getAuthority().equals("ROLE_COMPANY_ADMIN"));
        } catch (Exception e) {
            log.debug("Error checking HR/Admin role", e);
            return false;
        }
    }
    
    /**
     * Check if current user has role
     */
    public boolean hasRole(String role) {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth == null || !auth.isAuthenticated()) {
                return false;
            }
            
            return auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals(role));
        } catch (Exception e) {
            log.debug("Error checking role: " + role, e);
            return false;
        }
    }
    
    /**
     * Interface for UserPrincipal - implement this in your user authentication object
     */
    public interface UserPrincipal {
        UUID getUserId();
        UUID getCompanyId();
    }
}
