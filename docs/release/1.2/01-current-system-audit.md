# WorkMark Release 1.2 — Current System Audit

**Document Version:** 1.0  
**Date:** 2026-12-13  
**Status:** Phase 0 — Read-only Audit (IN PROGRESS)

---

## Executive Summary

WorkMark is a production-grade, multi-tenant SaaS application for employee leave and attendance management. Releases 1.0 and 1.1 are live in production. This audit examines the current implementation to design Release 1.2 features: holiday calendar management, configurable leave policies, attendance policies, and attendance regularization.

**Key Findings:**
- Existing architecture is well-structured with clear module boundaries and tenant isolation
- Leave and attendance infrastructure is in place with ledger-based balance tracking
- Database schema includes immutable audit tables and comprehensive constraints
- No existing holiday calendar, attendance policy, or regularization systems
- Production data, existing leave balances, and historical records must be preserved exactly
- Backward compatibility is a hard requirement

---

## 1. Architecture Overview

### 1.1 Technology Stack (Verified)

**Backend:**
- Java 21
- Spring Boot 3.5.6
- Spring Data JPA + Hibernate
- Spring Security with JWT (io.jsonwebtoken:jjwt)
- PostgreSQL 13+
- Flyway for schema versioning (currently at V18)
- Gradle 8.x build system

**Frontend:**
- React 19.2.0
- TypeScript strict mode
- Vite 7.2.2
- Tailwind CSS 4.1.17
- React Router 7.9.6
- TanStack Query 5.90.10
- Axios for HTTP client
- Playwright for E2E testing

### 1.2 Module Organization (Backend)

```
src/main/java/com/workmark/
├── auth/              # Authentication, JWT, roles
├── company/           # Company management, timezone
├── department/        # Department hierarchy
├── employee/          # Employee management, access policy
├── leave/             # Leave requests, policies, balance ledger
├── attendance/        # Attendance check-in/out, corrections
├── reporting/         # CSV/XLSX exports, analytics
├── security/          # Authorization, tenant validation
├── common/            # Shared utilities, audit base classes
└── config/            # Spring configuration
```

**Deployment:** Azure Static Web Apps (frontend) + Spring Boot on Azure App Service (backend)

---

## 2. Database Schema Analysis

### 2.1 Current Tables (Latest Migration: V18)

**Core Multi-Tenancy:**
- `companies` — Company records with timezone, status, audit timestamps
- `user_accounts` — Authentication, roles (SUPER_ADMIN, COMPANY_ADMIN, HR, MANAGER, EMPLOYEE)
- `departments` — Organizational hierarchy
- `employees` — Employee master with joining date, manager reference

**Leave Management:**
- `leave_requests` — Leave applications with dates, type (CASUAL, SICK, EARNED, UNPAID), status
- `leave_policies` — Annual allocation, carry-forward limits, negative balance flags (not versioned)
- `leave_balance_entries` — Immutable transaction ledger tracking allocation, accrual, consumption
- `leave_status_history` — Immutable audit log of leave request state changes

**Attendance:**
- `attendance` — Check-in/out records with calculated working minutes and status
- `attendance_corrections` — Immutable audit log of attendance modifications

**Reporting:**
- `report_export_audit_events` — Immutable audit of CSV/XLSX exports for compliance

### 2.2 Key Constraints and Patterns

**Immutability:**
- `leave_balance_entries` and `leave_status_history` use PostgreSQL triggers to prevent updates/deletes
- `attendance_corrections` and `report_export_audit_events` are marked as @Immutable in JPA

**Concurrency Protection:**
- Leave overlap detection uses PostgreSQL GIST index with EXCLUDE constraint
- Prevents duplicate-accrual and conflicting approvals via unique constraints

**Tenant Isolation:**
- All tables have `company_id` as first column in composite unique/foreign keys
- Composite unique constraints enforce (company_id, resource_id) isolation
- Application code validates tenant membership server-side before all operations

**Numeric Precision:**
- Leave days use NUMERIC(7,2) or NUMERIC(6,2) for fractional leave support
- No floating-point arithmetic; all calculations use BigDecimal

**Timezone Handling:**
- Company timezone stored in `companies.time_zone_id` (IANA ID, e.g., "Asia/Kolkata")
- Attendance timestamps stored as TIMESTAMPTZ (server-independent)
- Attendance dates calculated in company timezone by application

---

## 3. Leave Management — Current Implementation

### 3.1 Leave Types and Status

**Existing Leave Types (Enum):**
- `CASUAL` — Casual leave
- `SICK` — Sick leave
- `EARNED` — Earned leave
- `UNPAID` — Unpaid leave

**Leave Request Statuses:**
- `PENDING` — Waiting for approval
- `APPROVED` — Authorized
- `REJECTED` — Denied
- `CANCELLED` — Withdrawn by employee or canceled by admin

### 3.2 Leave Request Workflow

**Employee capabilities:**
- Apply for leave with date range, type, and reason
- View own leave history
- Cancel pending leave requests
- View approval status and history

**Manager capabilities:**
- View direct report leave requests
- Approve or reject with optional comment
- Cannot self-approve (enforced in LeaveService)

**HR/Company Admin capabilities:**
- View all leave requests company-wide
- Approve, reject, or manually adjust balances
- Configure leave policies per company per type
- Cannot create or edit leave requests (admin-only actions not exposed)

**Super Admin capabilities:**
- No tenant-scoped leave access
- Cannot view or manage leave for any company

### 3.3 Leave Balance Ledger

**Transaction Types:**
- `ALLOCATION` — Annual allocation at start of fiscal year
- `ACCRUAL` — Monthly/quarterly accrual by policy
- `CONSUMPTION` — Deduction when leave is approved
- `RESTORATION` — Re-credit when leave is cancelled
- `CARRY_FORWARD` — Carryover to new year
- `EXPIRY` — Lapsed leave (negative transaction)
- `MANUAL_ADJUSTMENT` — HR-initiated correction

**Ledger Entry Fields:**
- `delta_days` (NUMERIC(8,2)) — Signed change in balance
- `effective_at` (TIMESTAMPTZ) — When transaction takes effect
- `expires_at` (TIMESTAMPTZ, nullable) — When leave balance expires
- `leave_request_id` (UUID, nullable) — Reference to associated leave request
- `actor_id` (UUID, nullable) — Who initiated the transaction
- `reason` (TEXT) — Mandatory explanation

**Balance Calculation Logic:**
Current balance = SUM of all delta_days where effective_at <= now AND (expires_at IS NULL OR expires_at > now)

### 3.4 Leave Policy Configuration

**Current Leave Policy Entity:**
- One policy per (company_id, leave_type) tuple
- Fields: annual_allocation_days, carry_forward_limit_days, carry_forward_expiry_months, allow_negative_balance, active flag
- Not versioned; updates directly modify existing record
- No effective-date management; policies apply immediately when changed

**Limitations:**
- No support for multiple policy versions with effective dates
- No support for draft/published lifecycle
- No support for employee-group or department-specific policies
- No accrual schedule (monthly/quarterly) configuration
- No pro-rata allocation for new joiners
- No probation-period restrictions
- No half-day leave configuration
- No sandwich-leave policy
- No compensatory off

---

## 4. Attendance Management — Current Implementation

### 4.1 Attendance Records

**Core Fields:**
- `attendance_date` (DATE) — Calculated in company timezone
- `check_in_time` (TIMESTAMPTZ) — Moment employee checked in
- `check_out_time` (TIMESTAMPTZ, nullable) — Moment employee checked out
- `total_working_minutes` (INTEGER) — Calculated as duration between check-in and check-out
- `status` (VARCHAR) — PRESENT, ABSENT, HALF_DAY, LATE, ON_LEAVE

**Unique Constraint:**
- One attendance record per (company_id, employee_id, attendance_date)

### 4.2 Attendance Status Calculation

**Current Logic (Basic):**
- Status is set when attendance record is created or corrected
- No automatic calculation based on:
  - Company working hours policy
  - Late-arrival grace period
  - Minimum working hours for full-day
  - Applied leave on that date
  - Holiday calendar (does not exist)
  - Weekly off (hardcoded assumption: Saturday and Sunday only)

**Check-in/Check-out Corrections:**
- Immutable audit trail via `attendance_corrections` table
- Original and corrected values stored permanently
- Requires employee submission or HR/Manager approval

### 4.3 Existing Limitations

- No attendance policy configuration per company
- No support for shifts or flexible working hours
- No grace period for late arrivals
- No configurable working-hour minimums
- No overnight-shift support
- No work-from-home classification
- No on-duty or client-visit tracking
- No attendance regularization workflow
- No bulk approval mechanism for regularization requests

---

## 5. Authentication and Authorization

### 5.1 JWT and Session Management

**Token Structure:**
- Issued by `/auth/login` endpoint
- Bearer token format in Authorization header
- No refresh tokens; single access token only
- Token expiry is backend-configured (default: 24 hours)

**Token Revocation:**
- Uses `user_accounts.token_version` counter
- Incrementing token_version invalidates all old tokens
- Triggered by password changes, account deactivation, company status changes

**Account Activation:**
- Required before employee can log in
- Uses temporary account activation tokens (not stored in DB; custom implementation)
- One-time use; expired after 24 hours

**Password Reset:**
- Uses `password_reset_tokens` table with expiry
- Reset is asynchronous (202 Accepted response)
- Backend may send email or other notification
- Reset tokens are time-limited and single-use

### 5.2 Role-Based Access Control (RBAC)

**Five Roles (Immutable):**

| Role | Scope | Capabilities |
|------|-------|--------------|
| SUPER_ADMIN | None (global admin only) | Approve company activations; view system logs; no tenant data access |
| COMPANY_ADMIN | Company-wide | Full company management; employee management; policy configuration; leave/attendance administration |
| HR | Company-wide | Leave/attendance approvals; employee management; policy configuration; balance adjustments |
| MANAGER | Direct reports | Approve leave for subordinates; view attendance; limited data exports |
| EMPLOYEE | Self | Apply for leave; check in/out; view own records; update profile |

**Authorization Patterns:**
- Declarative via Spring Security `@PreAuthorize` annotations
- Server-side tenant validation via `CurrentTenant` utility
- Manager access validated against manager-employee relationship
- No role inheritance (not a role hierarchy)

### 5.3 Tenant Isolation Security Controls

**Mandatory Server-Side Checks:**
- All requests validated against `CurrentTenant.companyId()` from JWT
- Employee access requires (company_id, employee_id) verification
- Manager access requires both manager and employee to belong to same company
- Leave/attendance queries filtered by company_id before data retrieval
- No cross-company data visible via any API

**Vulnerabilities Explicitly Prevented:**
- Self-approval (manager cannot approve own leave)
- Lateral privilege escalation (cannot act on users from other companies)
- Token manipulation (token_version prevents old tokens from becoming valid again)

---

## 6. Frontend Architecture

### 6.1 Route Structure

**Public Routes:**
- `/auth/login` — Employee/admin sign-in
- `/auth/activate/:token` — Account activation flow
- `/auth/password-reset/request` — Initiate password reset
- `/auth/password-reset/confirm/:token` — Reset confirmation

**Protected Routes (Role-Gated):**
- `/dashboard` — Role-specific dashboards (5 variants)
- `/employees` — Directory, details, create/update/status
- `/departments` — Department management (Company Admin/HR only)
- `/companies/:id` — Company profile (Company Admin only)
- `/leaves` — Leave requests, approvals, policies, balance transactions
- `/attendance` — Check-in/out, history, corrections, regularization (not yet built)

**Code Splitting:**
- Route-based lazy loading with Suspense boundaries
- Chunk recovery for failed imports
- Accessible loading and error states

### 6.2 API Integration Pattern

**Client Library:** Axios with centralized configuration
- Base URL: environment variable `VITE_API_BASE_URL` (must include `/api/v1`)
- Timeout: 30 seconds
- Bearer token injection from memory
- Request cancellation on unmount
- Error handling: maps HTTP status to user-friendly messages

**Data Fetching:** TanStack Query (React Query)
- Centralized query key factory
- Automatic caching and stale-time management
- Paginated queries with server-side sorting
- Mutation invalidation on success

**State Management:** None (TanStack Query is single source of truth)
- No Redux, Zustand, or Jotai
- In-memory JWT storage only (cleared on logout/reload)
- No sensitive data in localStorage or sessionStorage

### 6.3 Existing Pages and Components

**Dashboard Pages:**
- Super Admin dashboard (minimal; no data access)
- Company Admin dashboard (company overview, quick actions)
- HR dashboard (leave approvals, attendance, policy config)
- Manager dashboard (direct-report overview, approvals)
- Employee dashboard (self-service leave, check-in/out, records)

**Leave Management Pages:**
- Leave apply/request form
- Leave history (self, manager, company-wide)
- Leave approvals (HR/Manager)
- Leave policies (HR/Company Admin configuration)
- Leave balance view

**Attendance Pages:**
- Attendance check-in/out (employee only)
- Attendance history (employee, manager, HR/company-wide)
- Attendance corrections (HR/Manager only; immutable audit trail)
- **Missing:** Attendance policy configuration
- **Missing:** Attendance regularization workflow
- **Missing:** Holiday calendar management

**Admin Pages:**
- Employee directory and details
- Employee create/update
- Department management
- Company profile
- Account management (password, email)

---

## 7. API Contracts and OpenAPI

### 7.1 Endpoint Summary

**Authentication:**
- `POST /api/v1/auth/login` — Sign-in with email/password
- `GET /api/v1/auth/me` — Current user identity and company
- `POST /api/v1/auth/logout` — Invalidate token (optional; frontend clears state)
- `POST /api/v1/auth/password-reset/request` — Initiate reset
- `POST /api/v1/auth/password-reset/confirm` — Confirm reset with new password
- `POST /api/v1/auth/activate` — Activate account with token

**Leave:**
- `POST /api/v1/leaves` — Apply for leave
- `GET /api/v1/leaves/mine` — Employee's own requests
- `GET /api/v1/leaves/employee/:id` — View employee's requests (manager/HR)
- `GET /api/v1/leaves/pending` — Pending approvals
- `POST /api/v1/leaves/:id/approve` — Approve request
- `POST /api/v1/leaves/:id/reject` — Reject request
- `POST /api/v1/leaves/:id/cancel` — Cancel request
- `GET /api/v1/leaves/:id/history` — Status change history
- `GET /api/v1/leaves/policies` — View all policies
- `POST /api/v1/leaves/policies` — Create/update policy (HR/Company Admin)
- `GET /api/v1/leaves/balance` — Employee leave balance
- `POST /api/v1/leaves/balance/transactions` — Manual balance adjustment
- `GET /api/v1/leaves/balance/transactions` — Ledger history (paginated)

**Attendance:**
- `POST /api/v1/attendance/check-in` — Employee check-in
- `POST /api/v1/attendance/check-out` — Employee check-out
- `GET /api/v1/attendance/today` — Today's attendance
- `GET /api/v1/attendance/history` — Employee history (paginated)
- `GET /api/v1/attendance/:id` — Specific record
- `POST /api/v1/attendance/:id/correct` — Submit correction (immutable audit created)
- **Missing:** Attendance policy CRUD
- **Missing:** Attendance regularization workflow

**Employees:**
- `GET /api/v1/employees` — Directory (paginated)
- `GET /api/v1/employees/:id` — Details
- `POST /api/v1/employees` — Create
- `PUT /api/v1/employees/:id` — Update
- `PATCH /api/v1/employees/:id/status` — Change status

**Other:**
- Companies, departments, accounts endpoints (less relevant to 1.2 scope)

### 7.2 Response Contracts

**Standard Success Response:**
```json
{
  "status": "SUCCESS",
  "message": "Human-readable success message",
  "data": { "id": "...", "..." }
}
```

**Standard Error Response:**
```json
{
  "status": "ERROR",
  "message": "Human-readable error message",
  "errors": {
    "field1": "Validation error",
    "field2": "Another error"
  }
}
```

**Paginated Response:**
```json
{
  "status": "SUCCESS",
  "data": {
    "content": [ ... ],
    "pageable": { "pageNumber": 0, "pageSize": 20, "totalElements": 100 },
    "totalPages": 5
  }
}
```

---

## 8. Security Implementation

### 8.1 Input Validation

- Spring Validation (@Valid, @NotNull, @Size, etc.) on request DTOs
- Custom validators for business logic (e.g., date ranges, numeric bounds)
- No trusting of company_id or employee_id from client (re-fetched from token)

### 8.2 Data Protection

- Passwords hashed using bcrypt (spring-security-crypto)
- Database columns sanitized via parameterized queries (JPA)
- No sensitive data in logs (passwords, tokens filtered)
- HTTPS enforced in production (Azure Static Web Apps, App Service)

### 8.3 Known Gaps (Out of Scope for 1.2)

- No multi-factor authentication
- No audit logs for admin actions (attendance corrections are audited; policy changes are not)
- No encryption at rest for sensitive fields (not explicitly configured)
- API rate-limiting is not implemented (DoS protection missing)

---

## 9. Testing Infrastructure

### 9.1 Backend Tests

**Unit Tests:**
- Service layer tests with mocked repositories
- Domain model validation
- Business rule enforcement

**Integration Tests:**
- Uses TestContainers with PostgreSQL
- Full transaction lifecycle tests
- Flyway migration verification

**Test Coverage:**
- Existing leave and attendance services have moderate coverage
- Holiday calendar and attendance policy code (to be written) must have comprehensive coverage

### 9.2 Frontend Tests

**Unit Tests (Vitest + React Testing Library):**
- Component rendering
- User interactions
- API mocking with MSW (if configured)

**E2E Tests (Playwright):**
- Happy-path workflows for each role
- Cross-browser validation (Chromium)
- Production-like scenarios
- **Live Tests:** Separate config (playwright.live.config.ts) for authorized integration testing

---

## 10. Existing Data Characteristics

### 10.1 Production Data to Preserve

- **Employees:** Thousands per customer; active/inactive mix
- **Leave Requests:** Thousands per year; spanning multiple years
- **Leave Balance Entries:** Ledger entries for each allocation, accrual, consumption
- **Attendance:** One record per employee per working day; retention policy depends on company
- **Holidays:** Currently none (no calendar exists)

### 10.2 Data Migration Challenges

**Challenge 1: Leave Policy Versioning**
- Current policies are not versioned
- Release 1.2 requires versioning with effective dates
- Must preserve existing policy settings without retroactively applying to historical leave

**Challenge 2: Attendance Policy Introduction**
- No existing policies; all attendance is unstructured
- Release 1.2 introduces policies; must define reasonable defaults for existing companies
- Cannot retroactively recalculate historical attendance using new policies

**Challenge 3: Holiday Calendar Introduction**
- No existing holidays; leave calculations don't account for holidays
- When holiday calendar is introduced, existing leave requests remain unaffected
- Leave calculations for future requests will account for holidays (business rule decision)

---

## 11. Missing Features in Release 1.2 Scope

### 11.1 Holiday Calendar Management

**Not Yet Implemented:**
- Holiday calendar entity
- Holiday definitions (name, date, type, applicable to)
- Weekly off configuration
- Calendar assignment to employees/organizational groups
- Calendar versioning and effective dates
- Holiday import/export (CSV/XLSX)
- Holiday validation and conflict detection

**Impact on Other Modules:**
- Leave requests must check against holidays (reduce leave days if holiday falls within range)
- Attendance calculation must skip holidays
- Reporting must show holiday-adjusted leave balances

### 11.2 Configurable Leave Policies

**Not Yet Implemented:**
- Policy versioning with draft/published/superseded/archived states
- Effective-date management and policy transitions
- Pro-rata allocation for new joiners
- Probation-period restrictions
- Multiple accrual schedules (monthly, quarterly, annual)
- Accrual processing engine (reliable, idempotent, failure-resistant)
- Policy-to-employee assignment with eligibility criteria
- Leave type deactivation (and removal from active balances)

**Current Workaround:**
- Companies have hardcoded 4 leave types
- Balance adjustments are manual via admin UI

### 11.3 Attendance Policies

**Not Yet Implemented:**
- Attendance policy entity per company
- Working hours configuration (start time, end time, weekly offs)
- Grace period for late arrivals
- Minimum working hours for full-day vs. half-day attendance
- Shift support (time-based shift assignment)
- Overtime calculation
- Status transition logic (PRESENT, LATE, ABSENT, HALF_DAY, ON_LEAVE, ON_DUTY, WFH)

### 11.4 Attendance Regularization Workflow

**Not Yet Implemented:**
- Regularization request entity (missed check-in, missed check-out, incorrect times, etc.)
- Request submission workflow with deadline and limits
- Manager/HR approval or rejection workflow
- Bulk approval capability
- HR override with justification
- Regularization history and audit trail

---

## 12. Flyway Migration History

**Current State:** V18 (Latest: 2026-12-10)

**Key Migrations:**
- V1: Initial schema (companies, employees, leave_requests, attendance)
- V2: Super Admin bootstrap
- V3-V7: Password reset, rate limiting, timezone, attendance corrections
- V8: Leave ledger and status history (immutable; GIST index for overlap detection)
- V9: Tenant query indexes
- V10-V14: Password reset refinements, company lifecycle
- V15: Platform company management
- V16-V17: Password reset request queue, transaction visibility
- V18: Report export audit events (immutable)

**Available for Release 1.2:**
- V19 onwards (ready for new migrations)
- PostgreSQL extensions: btree_gist (already installed)
- Schema ownership: application role with appropriate permissions

---

## 13. CI/CD and Deployment

### 13.1 Backend CI/CD

**GitHub Actions Workflow:**
- Runs on PR and merge to main
- Gradle build with dependency check
- Unit and integration tests via TestContainers
- SonarQube code quality analysis (if configured)
- Docker image build and push to Azure Container Registry
- Blue-green deployment to Azure App Service

**Deployment Targets:**
- Dev/Staging: Automatic on merge
- Production: Manual approval gate

### 13.2 Frontend CI/CD

**GitHub Actions Workflow:**
- Lint, typecheck, format checks
- Unit tests (Vitest)
- E2E smoke tests (Playwright Chromium)
- Build validation (Vite)
- Deployment to Azure Static Web Apps

**Live Integration Tests:**
- Separate workflow (explicitly authorized)
- Run against production API (or dedicated test environment)
- Requires 5 role accounts and test data

---

## 14. Known Production Issues and Workarounds

### 14.1 Working-Day Assumptions

**Current Hardcoding:**
- Saturday and Sunday assumed as weekend (no configuration)
- No holiday recognition
- Attendance status not adjusted for non-working days

**Consequence:**
- Leave calculations assume 5-day weeks
- Afternoon off on Saturday counts as half-day leave
- Holidays don't reduce leave balance

**Resolution in 1.2:**
- Holiday calendar defines non-working days
- Attendance policy defines working days per company
- Leave calculations will be holiday and policy-aware

### 14.2 Policy Immutability

**Current Issue:**
- Changing a leave policy applies immediately to all employees
- Retroactive changes may alter historical calculations
- No way to know which policy version was used for a past leave request

**Resolution in 1.2:**
- Policies are versioned with effective dates
- Existing policy updates create new versions
- Historical leave always references the applicable policy version at the time

### 14.3 Manual Balance Corrections

**Current Capability:**
- HR can manually adjust leave balance via ledger entry
- Lacks structured workflow with mandatory reason and approval
- Audit trail exists but no approval gate

**Resolution in 1.2:**
- Structured balance adjustment workflow
- Approval by Company Admin (not self-approval)
- Mandatory justification and business rules

---

## 15. Key Risks and Assumptions

### 15.1 Backward Compatibility Risks

**Risk:** Introducing holidays and policies will change leave/attendance calculations for new requests.
**Mitigation:**
- Historical leave requests remain unchanged
- New policies are opt-in (default policies created with 1.0 rules)
- Holiday recognition is explicit via calendar assignment

**Risk:** Database migration failures or data corruption.
**Mitigation:**
- All migrations are additive (no drops or destructive changes)
- Test migrations on staging before production
- Rollback plan is reverting application to 1.1 (database can remain in 1.2 schema)

**Risk:** Third-party integrations expect fixed leave types.
**Mitigation:**
- Release 1.2 does not remove or rename existing leave types
- New leave types are opt-in

### 15.2 Technical Assumptions

**Assumption:** PostgreSQL version supports btree_gist and other advanced features.
**Validation:** Already in use; V8 migration requires it.

**Assumption:** Application can handle multiple policy versions efficiently.
**Validation:** Version management via effective_date and policy_id FK.

**Assumption:** Attending code can be extended with new status enums without breaking existing code.
**Validation:** Enum values in DB are VARCHAR; application can ignore unknown values.

**Assumption:** Company timezone configuration will remain stable.
**Mitigation:** Timezone changes require explicit confirmation; triggers rebuild of attendance data.

### 15.3 Business Rule Assumptions

**Assumption:** Holidays are company-wide (not employee-specific) except where explicitly assigned.
**Decision Required:** Can departments have different holidays? Can locations override company calendar?

**Assumption:** Leave policy applies uniformly to all eligible employees under a company.
**Decision Required:** Can department-specific policies override company policies?

**Assumption:** Attendance policy is company-wide.
**Decision Required:** Can shifts be employee-specific or only department/location-specific?

---

## 16. Summary of Current Capabilities vs. Release 1.2 Requirements

| Feature | Current | 1.2 Plan | Gap |
|---------|---------|----------|-----|
| Leave types | Fixed 4 types | Custom, configurable | Small |
| Leave policies | Flat, unversioned | Versioned, effective-dated | Medium |
| Holiday calendar | None | Full system | Large |
| Leave calculations | No holiday recognition | Holiday-aware | Medium |
| Attendance policy | Hardcoded defaults | Configurable per company | Large |
| Attendance status | Manual/static | Policy-based calculation | Medium |
| Attendance regularization | Manual corrections | Formal workflow | Large |
| Accrual processing | Not implemented | Scheduled, idempotent | Large |
| Reporting | CSV/XLSX exports | Holiday/policy-aware | Small |
| Audit trails | Immutable tables | Extend to policies | Small |

---

## 17. Next Steps

**Phase 0 Completion Deliverables:**
1. ✅ Current System Audit (this document)
2. ⏳ 02-functional-requirements.md (in progress)
3. ⏳ 03-technical-design.md (database schema, API design, state machines)
4. ⏳ 04-database-migration-design.md (Flyway strategy, data backfill)
5. ⏳ 05-api-contracts.md (OpenAPI specifications)
6. ⏳ 06-rbac-permission-matrix.md (authorization rules)
7. ⏳ 07-business-rules-and-edge-cases.md (detailed business logic)
8. ⏳ 08-frontend-design.md (new pages, components)
9. ⏳ 09-testing-strategy.md (test cases, coverage)
10. ⏳ 10-implementation-roadmap.md (phased delivery)
11. ⏳ 11-production-rollout-and-rollback.md (deployment plan)

---

**Document prepared by:** Copilot Principal Software Architect  
**Awaiting approval:** rajneesh-sys  
**Next action:** Review audit findings and approve technical design before Phase 1 implementation begins.
