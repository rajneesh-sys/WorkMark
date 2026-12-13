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
     * Returns the user ID from authentication principal or generates placeholder if unavailable
     */
    public UUID getCurrentUserId() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            
            if (auth == null || !auth.isAuthenticated()) {
                log.warn("No authenticated user found in security context");
                return UUID.fromString("00000000-0000-0000-0000-000000000000");
            }
            
            // If principal is a user object with getId(), use it
            Object principal = auth.getPrincipal();
            if (principal instanceof UserPrincipal) {
                return ((UserPrincipal) principal).getUserId();
            }
            
            // Fallback: return placeholder (indicates security context needs proper setup)
            log.debug("Using placeholder UUID for user context; security context integration incomplete");
            return UUID.fromString("00000000-0000-0000-0000-000000000000");
            
        } catch (Exception e) {
            log.error("Error extracting user ID from security context", e);
            return UUID.fromString("00000000-0000-0000-0000-000000000000");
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
