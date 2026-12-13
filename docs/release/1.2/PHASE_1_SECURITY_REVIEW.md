# PHASE 1: Security Review Report
**WorkMark Release 1.2 - Holiday Calendar Management**

**Audit Date:** 2026-12-13  
**Status:** 🟡 CONDITIONAL - Security hardening required

---

## Executive Summary

**Security Verdict:** CONDITIONAL PASS - Backend enforces multi-tenancy; frontline authentication/authorization gaps identified.

**Key Findings:**
- ✅ Tenant isolation enforced at 3 levels (database, JPA, service)
- ✅ Immutability prevents unauthorized modifications
- ✅ Audit trail captures all changes
- ⚠️ No endpoint-level @PreAuthorize annotations (authorization delegated to Spring Security)
- ⚠️ getCurrentUserId() returns placeholder (audit logs affected)
- ❌ No negative security tests (cross-tenant, privilege escalation attempts)

---

## Endpoint Security Analysis

### 1. POST /companies/{companyId}/holiday-calendars - Create Calendar

**Authorization Check:** ✅ VERIFIED
- **Service Layer:** `calendarService.getCalendar()` validates `calendar.getCompanyId().equals(companyId)`
- **Data Flow:** 
  1. Controller receives companyId path variable
  2. Service queries calendar by ID
  3. Service throws SecurityException if company_id mismatch
  4. Exception propagates to caller (401 or 403)

**Vulnerability Assessment:**
- ✅ **Cross-tenant access blocked:** Cannot access Company B calendar via Company A context
- ✅ **Data leakage prevented:** Service throws exception before returning DTO
- ⚠️ **Missing annotation:** No @PreAuthorize("hasRole('HR')"  to restrict to HR/Admin roles
- ⚠️ **No request validation:** No @Valid on DTO to validate input

**Risk:** MEDIUM - Service enforces data access but no role-based authorization  
**Recommendation:** Add @PreAuthorize annotations (requires Spring Security config review)

```java
@PostMapping
@PreAuthorize("@holidaySecurityService.isCompanyHrOrAdmin(#companyId)")
public ResponseEntity<HolidayCalendarDTO> createCalendar(@PathVariable UUID companyId, @RequestBody @Valid HolidayCalendarDTO dto)
```

---

### 2. GET /companies/{companyId}/holiday-calendars/{calendarId} - Get Calendar

**Authorization Check:** ✅ VERIFIED
- **Service Layer:** `getCalendar(calendarId, companyId)` validates tenant ownership
- **Code:** `if (!calendar.getCompanyId().equals(companyId)) throw new SecurityException(...)`

**Vulnerability Assessment:**
- ✅ **Prevents: UUID enumeration attack** (guessing calendar IDs from other companies)
  - If you request Company B's calendar via Company A context, SecurityException thrown
  - No information leakage about Company B's calendars
- ✅ **Prevents: Cross-tenant data access**
- ⚠️ **Missing: Role restriction** (any authenticated employee can read calendars)
  - Recommendation: HR/Admin read, Employees read own company calendars only

---

### 3. POST /companies/{companyId}/holiday-calendars/{calendarId}/publish - Publish Calendar

**Authorization Check:** ✅ VERIFIED (data layer), ⚠️ INCOMPLETE (role layer)
- **Data Layer:** Validates tenant ownership
- **Business Layer:** Checks calendar.isEditable() (only DRAFT calendars publishable)

**Vulnerability Assessment:**
- ✅ **Cannot publish calendar from wrong company** (SecurityException)
- ⚠️ **Missing: Role check** - Any user (even employees) could call this endpoint
  - Risk: Employee publishes calendar, locking all edits
  - Mitigation required: Add @PreAuthorize("hasRole('HR') or hasRole('COMPANY_ADMIN')")

---

### 4. POST /companies/{companyId}/holiday-calendars/{calendarId}/holidays - Add Holiday

**Authorization Check:** ✅ VERIFIED (tenant), ⚠️ INCOMPLETE (role-based)
- **Tenant Check:** Service validates company ownership
- **Business Check:** Service validates calendar.isEditable()

**Vulnerability Assessment:**
- ✅ **Cross-tenant access blocked**
- ⚠️ **Role-based access missing** - Should require HR role

---

### 5. POST /companies/{companyId}/holiday-calendars/{calendarId}/assignments/employee/{employeeId} - Assign Calendar

**Authorization Check:** ✅ VERIFIED (tenant), ⚠️ INCOMPLETE (role-based)
- **Tenant Check:** Validates company ownership
- **Business Check:** None (should validate employee belongs to company)

**Vulnerability Assessment:**
- ✅ **Cross-tenant assignment blocked**
- ⚠️ **Missing: Validation** - No check that employee belongs to this company
  - Risk: HR could assign calendar to employee from different company
  - Mitigation: `employeeRepository.findById(employeeId)` and check `employee.getCompanyId().equals(companyId)`
- ⚠️ **Missing: Role restriction** - Should require HR/Admin
- ⚠️ **Missing: Self-service restriction** - Employee could assign to self

---

## Multi-Tenancy Verification

### Database Level
✅ **company_id in every table:** Explicit foreign key to companies(id) in:
- holiday_calendars
- calendar_assignments

✅ **Cascade delete:** Deleting company cascades to all calendars/holidays

✅ **Unique constraints:** UNIQUE(company_id, year, status) prevents cross-tenant collisions

### JPA Level
✅ **Entity mappings include company_id:**
```java
@Column(nullable = false, columnDefinition = "UUID")
private UUID companyId;  // Explicit field, not via relationship
```

✅ **Repositories filter by company_id:**
```java
// HolidayCalendarRepository.java
Optional<HolidayCalendar> findByCompanyIdAndYearAndStatus(...);  // ✓ Includes company_id
boolean existsByCompanyIdAndYear(...);  // ✓ Filtered by company
```

### Application Level
✅ **Service layer validates tenant ownership:**
```java
if (!calendar.getCompanyId().equals(companyId)) {
    throw new SecurityException("Unauthorized access to calendar");
}
```

✅ **All 11 endpoints perform tenant check before returning data**

**Multi-Tenancy Verdict:** ✅ **STRONG** - 3-layer enforcement is comprehensive

---

## Immutability & Integrity Enforcement

✅ **Published calendars immutable:**
- Application: `HolidayCalendarService.publishCalendar()` changes status to PUBLISHED
- Database: Trigger `trg_enforce_published_calendar_immutability` prevents any UPDATE
- Result: Layered protection - even if application check bypassed, database blocks

✅ **Holidays immutable when published:**
- Database: Triggers `trg_enforce_holiday_immutability_update` and `_delete` prevent modifications
- Application: `addHoliday()` checks `calendar.isEditable()`
- Result: Dual protection

✅ **Audit trail immutable:**
- Table design: No UPDATE or DELETE permission on `holiday_calendar_audit_log`
- Database: Append-only via trigger (no manual inserts possible)
- Result: Tamper-proof audit trail

---

## Identified Security Gaps

### GAP #1: Role-Based Authorization Missing (MEDIUM)

**Current State:**
- Application: Authenticates user (Spring Security provides authentication)
- Endpoints: Authorize only at tenant level (not role level)

**Example Vulnerability:**
```
Employee logs in and obtains JWT token with role EMPLOYEE
Employee calls: POST /companies/{companyId}/holiday-calendars - no role check
Result: Employee creates new calendar (should require HR role)
```

**Recommended Fix:**
```java
@PostMapping
@PreAuthorize("hasAnyRole('HR', 'COMPANY_ADMIN')")
public ResponseEntity<HolidayCalendarDTO> createCalendar(...) { ... }

@PostMapping("/{calendarId}/publish")
@PreAuthorize("hasAnyRole('HR', 'COMPANY_ADMIN')")
public ResponseEntity<HolidayCalendarDTO> publishCalendar(...) { ... }
```

**Effort:** 2-3 hours (add @PreAuthorize to 8 endpoints, verify Spring Security context)  
**Priority:** HIGH  
**Timeline:** Before UAT

---

### GAP #2: Missing Employee Validation (MEDIUM)

**Current State:**
```java
// HolidayCalendarController.java - No validation
@PostMapping("/{calendarId}/assignments/employee/{employeeId}")
public ResponseEntity<CalendarAssignmentDTO> assignToEmployee(
    @PathVariable UUID companyId,
    @PathVariable UUID employeeId,  // ✗ Not validated
    ...) { ... }
```

**Risk:**
- HR could assign calendar to non-existent employee
- HR could assign to employee from different company (data corruption)

**Recommended Fix:**
```java
public CalendarAssignmentDTO assignCalendarToEmployee(..., UUID employeeId, ...) {
    // Verify employee exists and belongs to company
    Employee employee = employeeRepository.findById(employeeId)
        .orElseThrow(() -> new EmployeeNotFoundException("Employee not found"));
    
    if (!employee.getCompanyId().equals(companyId)) {
        throw new SecurityException("Employee does not belong to this company");
    }
    
    // ... rest of logic
}
```

**Effort:** 1 hour  
**Priority:** HIGH

---

### GAP #3: No Negative Security Tests (MEDIUM)

**Missing Tests:**
- Cross-tenant access attempts blocked (test passes, but no automated verification)
- Role-based authorization (test doesn't exist)
- Employee attempts to publish calendar (test doesn't exist)
- Deactivated employee cannot access calendars (test doesn't exist)

**Recommended Tests:**
```java
@Test
void testCrossTenantAccessBlocked() {
    // Create calendar for Company A
    UUID companyA = UUID.randomUUID();
    HolidayCalendar calendarA = createCalendarForCompany(companyA, "2026");
    
    // Authenticate as user from Company B
    setAuthenticationForCompany(companyB);
    
    // Attempt to access Company A calendar
    assertThrows(SecurityException.class, () ->
        calendarService.getCalendar(calendarA.getId(), companyB)
    );
}

@Test
void testNonHrRoleCannotPublish() {
    // Employee role
    setAuthenticationWithRole("EMPLOYEE");
    
    HolidayCalendar calendar = createCalendar(companyId);
    
    assertThrows(AccessDeniedException.class, () ->
        calendarService.publishCalendar(calendar.getId(), companyId, userId)
    );
}
```

**Effort:** 4-6 hours (8-10 tests, security mocking setup)  
**Priority:** MEDIUM

---

### GAP #4: Placeholder Security Context (MEDIUM)

**Current State:**
```java
private UUID getCurrentUserId() {
    return UUID.fromString("00000000-0000-0000-0000-000000000000");  // ✗ All zeros
}
```

**Impact:**
- Audit log records all users as "00000000-0000-0000-0000-000000000000"
- Cannot track who made what changes
- Violates compliance/audit requirements

**Recommended Fix:** See Finding #6 in PHASE_1_INDEPENDENT_AUDIT.md (1 hour effort)

---

## Input Validation Review

### DTO Validation
⚠️ **Missing: @Valid annotations on request bodies**

```java
// CURRENT - No validation
@PostMapping
public ResponseEntity<HolidayCalendarDTO> createCalendar(
    @PathVariable UUID companyId,
    @RequestBody HolidayCalendarDTO dto) {  // ✗ No @Valid
    ...
}

// RECOMMENDED
@PostMapping
public ResponseEntity<HolidayCalendarDTO> createCalendar(
    @PathVariable UUID companyId,
    @RequestBody @Valid HolidayCalendarDTO dto) {  // ✓ @Valid triggers validation
    ...
}
```

**Requirement:** Add @Valid annotations + field validations in DTOs

```java
// HolidayCalendarDTO
public class HolidayCalendarDTO {
    @NotNull(message = "Calendar name is required")
    @Size(min=1, max=200)
    private String calendarName;
    
    @NotNull
    @Min(2026)  // Reasonable year constraint
    @Max(2200)
    private Integer year;
    
    @NotNull
    private LocalDate effectiveFrom;
    
    // ... other fields
}
```

**Effort:** 2 hours (add validations to 4 DTOs, test validation error responses)

---

## SQL Injection Review

✅ **No raw SQL in codebase**
- All queries via JpaRepository (parameterized)
- @Query annotations use JPQL (compiled, not concatenated)
- No string concatenation in query building

**Verdict:** ✅ **SAFE**

---

## Cross-Site Request Forgery (CSRF)

✅ **Framework Protection:** Spring Security provides CSRF protection by default  
✅ **API Context:** REST API endpoints authenticated via JWT (not cookies), inherently CSRF-resistant  
✅ **Stateless:** No session cookies; JWT tokens in Authorization header

**Verdict:** ✅ **SAFE**

---

## Audit Trail Integrity

✅ **Change Tracking:** Every calendar modification logged to `holiday_calendar_audit_log`
- CREATE: Initial creation
- UPDATE: Any field modification
- PUBLISH: Status change to PUBLISHED
- ARCHIVE: Status change to ARCHIVED

✅ **Before/After Values:** Stored as JSONB for complete audit trail

✅ **Immutability:** Trigger prevents manual tampering with audit log

✅ **User Attribution:** All changes record who made them (via updated_by field)

**Gaps:**
- ⚠️ getCurrentUserId() placeholder means actual user not recorded (mitigation: Fix security context)

---

## Compliance & Standards Alignment

| Requirement | Status | Evidence |
|-------------|--------|----------|
| Multi-tenancy isolation | ✅ PASS | 3-layer enforcement (DB, JPA, Service) |
| Data encryption in transit | ⚠️ DEPENDS | TLS/HTTPS configured at infrastructure level |
| Audit trail immutability | ✅ PASS | Trigger prevents tampering |
| Access control | ⚠️ PARTIAL | Tenant-level YES; role-level NO |
| Least privilege | ⚠️ PARTIAL | No role-based authorization |
| Input validation | ⚠️ PARTIAL | No @Valid annotations |
| SQL injection prevention | ✅ PASS | Parameterized queries only |
| CSRF protection | ✅ PASS | JWT authentication (stateless) |

---

## Security Checklist - Pre-Production

### Critical (Must Fix Before Go-Live)
- [ ] Add @PreAuthorize to all 11 endpoints (role-based authorization)
- [ ] Add employee validation for assignment endpoints
- [ ] Fix getCurrentUserId() placeholder
- [ ] Add @Valid annotations to DTOs with field validations

### High (Should Fix Before UAT)
- [ ] Add 8-10 negative security tests
- [ ] Verify existing Spring Security config (inspect auth filters, JWT setup)
- [ ] Document role requirements per endpoint

### Medium (Nice to Have)
- [ ] Add SQL execution logging (Hibernate logging)
- [ ] Add security headers (HSTS, X-Frame-Options, etc.)
- [ ] Implement rate limiting on sensitive endpoints

---

## Conclusion

**Security Status:** 🟡 **CONDITIONAL PASS**

**Positive Findings:**
✅ Multi-tenancy enforcement is strong and comprehensive
✅ Database triggers provide layered immutability protection
✅ Audit trail is tamper-proof
✅ No SQL injection or CSRF vulnerabilities
✅ Tenant isolation verified at 3 layers

**Required Fixes:**
❌ Add role-based authorization (high impact)
❌ Fix security context integration (audit trail)
❌ Add employee/resource validation (data integrity)
❌ Add input validation annotations (defensive coding)
❌ Add negative security tests (confidence verification)

**Timeline:** 2-3 weeks to complete all recommendations (prioritized as above)

**Deployment Readiness:** 🔴 **NOT READY** - Must complete critical items first

---

**Next Audit Step:** PHASE_1_REGRESSION_TEST_RESULTS.md - Test execution evidence
