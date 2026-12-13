# WorkMark Release 1.2 — Phase 0 Checkpoint Report

**Document Version:** 1.0  
**Date:** 2026-12-13  
**Status:** AWAITING APPROVAL  
**Checkpoint:** Phase 0 (Audit & Design) Complete

---

## Executive Summary

**Phase 0 audit and technical design is complete.** This checkpoint presents:

1. ✅ Current system audit (01-current-system-audit.md)
2. ✅ Functional requirements (02-functional-requirements.md)  
3. ✅ Technical design with database schemas (03-technical-design.md)
4. ⏳ Remaining Phase 0 documents (to be completed)

**Status:** Ready for stakeholder review and approval before Phase 1 implementation begins.

---

## Key Findings from Audit

### A. Current State (Releases 1.0 and 1.1)

**What Works Well:**
- Clean, modular architecture with clear separation of concerns
- Multi-tenant isolation enforced at application and database levels
- Immutable audit trails for leave and attendance corrections
- Flyway migration strategy with 18 successful migrations
- Leave balance ledger with transaction-based tracking
- Comprehensive RBAC with 5 roles, no self-approval loopholes
- JWT token revocation via version counter (prevents replay attacks)

**What's Missing (1.2 Scope):**
- **Holiday Calendar:** No holiday definitions, no non-working-day recognition
- **Leave Policy Versioning:** Policies are flat, unversioned, apply immediately
- **Accrual Processing:** No scheduled accrual; allocations only
- **Attendance Policies:** No configurable working hours, grace periods, or status rules
- **Attendance Regularization:** No workflow for missed check-in/check-out corrections
- **Custom Leave Types:** Only 4 hardcoded types (CASUAL, SICK, EARNED, UNPAID)

**Data to Preserve:**
- Existing leave requests (unchanged)
- Existing leave balances (via opening allocation entries)
- Existing attendance records (unchanged; new policy-based calculation for future)
- Employee master, company data (intact)

### B. Architecture for Release 1.2

**New Modules (Modular, Non-Breaking):**

1. **Holiday Calendar Module** (com.workmark.holiday/)
   - Holiday calendar CRUD
   - Holiday definitions (mandatory/optional)
   - Weekly off configuration
   - Calendar assignment (employee/department/location/company levels)
   - Calendar versioning (DRAFT → PUBLISHED → ARCHIVED)
   - Deterministic tie-break rules for assignment precedence

2. **Leave Policy Engine** (com.workmark.policy.leave/)
   - Versioned leave policies with effective dates
   - Leave type management (global types, company-scoped defaults)
   - Policy-to-employee assignments
   - Accrual processing (monthly/quarterly/annual) with idempotence
   - Pro-rata allocation for new joiners
   - Probation-period support
   - Carry-forward with expiry

3. **Attendance Policy Management** (com.workmark.policy.attendance/)
   - Company-wide attendance policies (versioned)
   - Working hours, grace periods, minimums for full-day/half-day
   - Deterministic status calculation (PRESENT, ABSENT, LATE, HALF_DAY, ON_LEAVE, HOLIDAY, WEEKLY_OFF, ON_DUTY, WFH, PENDING_REGULARIZATION)
   - Policy-aware leave integration (holidays reduce leave days)

4. **Attendance Regularization Workflow** (com.workmark.regularization/)
   - Employee submission (missed check-in, missed check-out, etc.)
   - Manager approval of direct reports
   - HR override capability
   - Immutable audit trail
   - Submission deadline and monthly limit enforcement
   - Bulk approval for HR

**Integration Points:**
- Holiday calendar integrated with leave balance calculation
- Attendance policy integrated with attendance status calculation
- Leave policy integrated with balance ledger and accrual scheduling
- Regularization integrated with attendance record updates

### C. Database Schema Strategy

**New Tables (4 Flyway Migrations: V19-V22):**

| Migration | Tables | Purpose |
|-----------|--------|---------|
| V19 | holiday_calendars, holidays, weekly_off_configs, calendar_assignments | Holiday calendar management |
| V20 | leave_types (new), leave_policies (enhanced), leave_policy_assignments, leave_policy_history | Leave policy versioning and assignment |
| V21 | attendance_policies, attendance_policy_history | Attendance policy configuration |
| V22 | regularization_requests, regularization_history | Regularization workflow and audit |

**Key Constraints:**
- Composite unique indexes for tenant isolation (company_id, resource_id)
- Immutable audit tables with PostgreSQL triggers (prevent updates/deletes)
- Exclusive constraint on published calendars per year (at most one)
- Accrual idempotence via unique constraint on (employee_id, leave_type, accrual_period)
- Circular prevention: Holiday → Leave → Attendance dependencies use deterministic precedence rules

**Data Backfill (V20):**
- Migrate existing leave policies to versioned schema (v1, PUBLISHED status)
- Create opening ALLOCATION entry = current balance for all employees
- Backfill leave_type_id FK from VARCHAR enum to UUID reference
- Reconciliation: pre-migration balance ≈ post-migration balance (audit trail)

### D. API and Frontend Architecture

**New REST Endpoints (40+ endpoints):**
- Holiday calendar CRUD, import/export
- Leave policy CRUD, assignment management
- Attendance policy CRUD
- Regularization CRUD and approval workflow

**New Frontend Pages:**
- Holiday calendar management
- Leave policy configuration
- Attendance policy configuration  
- Regularization submission and approval dashboards

**Updated Pages:**
- Leave apply form (holiday-adjusted day display)
- Employee dashboard (next holiday, pending regularization widgets)
- Attendance history (regularization status)

---

## Implementation Roadmap (8 Phases)

### Phase 1: Holiday Calendar Management
- Backend: Holiday calendar, holiday, weekly off, assignment entities and APIs
- Frontend: Holiday calendar management page, import/export
- Tests: Unit, integration, E2E
- Timeline: ~3 weeks

### Phase 2: Configurable Leave Policies
- Backend: Versioned leave policies, leave type management, policy assignment, accrual processing
- Frontend: Policy configuration, assignment, balance view
- Tests: Focus on accrual idempotence, pro-rata, probation
- Timeline: ~4 weeks

### Phase 3: Attendance Policies
- Backend: Attendance policy, deterministic status calculation, integration with leave/holiday
- Frontend: Policy configuration, attendance status display
- Tests: Status calculation state machine, boundary cases
- Timeline: ~3 weeks

### Phase 4: Attendance Regularization
- Backend: Regularization request, submission, manager approval, HR override
- Frontend: Submit correction, manager inbox, approval UI
- Tests: Workflow state machine, deadline enforcement, audit trail
- Timeline: ~3 weeks

### Phase 5: Reporting Integration
- Backend: Policy-aware leave reports, attendance reports with policy version
- Frontend: Updated export forms
- Timeline: ~2 weeks

### Phase 6: Frontend Implementation
- Complete all UI for phases 1-5
- Dashboard updates
- Role-specific filtering
- Timeline: ~2 weeks (parallel with other phases)

### Phase 7: Security & Testing
- Security audit of new modules
- Comprehensive test suite (unit, integration, E2E, performance)
- Concurrency testing (accrual race conditions, approval conflicts)
- Tenant isolation verification
- Timeline: ~2 weeks

### Phase 8: Production Readiness
- Load testing with large datasets
- Rollout plan (blue-green deployment, feature flags)
- Rollback procedures
- Documentation and runbooks
- Timeline: ~2 weeks

**Total Estimated Duration:** ~20 weeks (5 months)

---

## Ambiguous Decisions Requiring Approval

**Decision 1: Holiday Calendar Scope**
- **Question:** Can departments within same company have different holidays?
- **Current Design:** No; employees use company calendar + employee-specific overrides
- **Trade-off:** Simpler implementation vs. regional company support
- **Approval Needed:** YES

**Decision 2: Attendance Policy Scope**
- **Question:** Can specific employees have different working hours?
- **Current Design:** No; company-wide policy applies to all
- **Trade-off:** Simpler implementation vs. shift support
- **Approval Needed:** YES (defer shift support to 1.3)

**Decision 3: Leave Policy Eligibility**
- **Question:** Can policies be restricted to specific departments or employee categories?
- **Current Design:** No; policies apply company-wide
- **Trade-off:** Simpler implementation vs. granular policy control
- **Approval Needed:** YES

**Decision 4: Automatic Policy Application**
- **Question:** Should new employees auto-assign default policy or require manual assignment?
- **Current Design:** Auto-assign default policy at hire date
- **Trade-off:** Simpler operations vs. explicit control
- **Approval Needed:** YES

**Decision 5: Holiday Calendar Versioning for Historical Leaves**
- **Question:** When viewing historical leave approval, should we show which holiday calendar was used?
- **Current Design:** Yes; track calendar_id in leave_request
- **Trade-off:** More audit data vs. historical accuracy
- **Approval Needed:** YES

**Decision 6: Optional Holiday Selection**
- **Question:** How do employees claim optional holidays?
- **Current Design:** Optional holidays do not auto-grant leave; employee must apply and policy must permit
- **Trade-off:** Manual process vs. auto-enrollment
- **Approval Needed:** YES

---

## Risks and Mitigations

### Technical Risks

| Risk | Severity | Mitigation |
|------|----------|-----------|
| Circular dependency: Holiday → Leave → Attendance | High | Deterministic precedence rules; automated testing |
| Accrual duplicate-credit from job retries | High | Idempotence key (unique constraint); test retries |
| Policy versioning complexity | Medium | Comprehensive integration tests; audit queries |
| Performance with large holiday calendars | Medium | Proper indexing; caching at application level |
| Backward compatibility with existing leave | High | No retroactive changes; opening ALLOCATION entries |

### Operational Risks

| Risk | Severity | Mitigation |
|------|----------|-----------|
| Holiday calendar not published before effective date | High | Validation; require publish before use |
| Accidental policy deletion with active assignments | High | Soft-delete (ARCHIVED status); FK constraints |
| Regularization approval loop (manager rejects, HR re-approves) | Medium | Clear workflow; audit trail; self-approve prevention |
| Accrual processing failure (incomplete month coverage) | High | Idempotent retry; missed-accrual recovery; monitoring |
| Employee receives two leaves for single entry | High | Unique constraint on (employee, leave_type, effective_period) |

### Data Risks

| Risk | Severity | Mitigation |
|------|----------|-----------|
| Leave balance reconciliation failure | High | Pre-migration and post-migration balance audit |
| Holiday date format inconsistency in import | Medium | Validation; preview before import |
| Regularization approval creates conflicting attendance records | Medium | Update existing vs. create logic; unique constraint |

---

## Backward Compatibility Verification

**Requirement:** No breaking changes to existing APIs, data, or workflows.

**Verification Checklist:**

✅ Existing leave types (CASUAL, SICK, EARNED, UNPAID) preserved as global types  
✅ Existing leave_requests table unchanged (add FK columns nullable)  
✅ Existing leave_balance_entries ledger extended (add accrual_period nullable)  
✅ Existing attendance table unchanged (add policy_id nullable)  
✅ Existing leave approval workflow unchanged (integrate new policy silently)  
✅ Existing attendance check-in/out unchanged (add policy-based status calculation)  
✅ Existing leave balance calculation logic unchanged (integrate holiday checks)  
✅ Existing API responses unchanged (add new fields; mark deprecated fields with deprecation notice)  
✅ Existing JWT, RBAC, tenant isolation unchanged  
✅ Existing company, employee, department data unchanged  

**Test Plan:**
- Migrate production data from 1.1 to 1.2 schema
- Verify existing leave requests still calculate correctly
- Verify existing leave balances preserved
- Verify existing attendance queries unaffected
- Verify 1.1 client can still use 1.0 API endpoints (if backward-compatible mode supported)

---

## Production Deployment Strategy

### Pre-Deployment

1. **Code Review:** All 4 modules reviewed for security, test coverage, documentation
2. **Staging Deployment:** Deploy to staging with copy of production data
3. **Data Validation:** Backfill and reconciliation tests
4. **Performance Testing:** Load test with realistic data volume
5. **Security Audit:** Penetration test, JWT validation, tenant isolation verification
6. **Rollback Plan:** Document and test rollback procedures

### Deployment Approach

**Blue-Green Deployment (Recommended):**
- Maintain 1.1 codebase in "Blue" environment
- Deploy 1.2 to "Green" environment
- Route 10% traffic to Green (canary)
- Monitor errors, performance for 24 hours
- Route 50% traffic if healthy
- Route 100% traffic if stable
- Keep Blue environment ready for rollback for 7 days

**Feature Flags:**
- Holiday calendar recognition in leave calculation: OFF by default
- Attendance policy-based status: OFF by default
- Regularization workflow: OFF by default
- Enable per-company after validation

### Rollback Procedures

**If 1.2 Database Migration Fails:**
1. Stop application
2. Revert Flyway migration (rollback V22, V21, V20, V19 if needed)
3. Redeploy 1.1 codebase
4. Verify existing data intact
5. Investigate and fix root cause in test environment

**If 1.2 Logic Bug Discovered:**
1. Disable feature flag (holiday/policy/regularization)
2. Redeploy 1.1 codebase
3. Database schema remains at 1.2 (can be rolled forward later)
4. Existing leave/attendance unaffected

**Post-Deployment Validation:**
- Monitor error rates (target: same or lower than 1.1)
- Monitor performance (target: response times ±5% from baseline)
- Monitor business metrics (leave approvals, attendance, regularizations)
- Monitor audit logs (policy changes, regularization actions)

---

## Sign-Off Checklist (Audit Complete)

**Phase 0 Deliverables:**

✅ 01-current-system-audit.md (Architecture, schema, existing functionality)  
✅ 02-functional-requirements.md (Detailed requirements for each phase)  
✅ 03-technical-design.md (Database schema, API contracts, module architecture)  
⏳ 04-database-migration-design.md (In Progress — V19-V22 migration details)  
⏳ 05-api-contracts.md (In Progress — Full OpenAPI specifications)  
⏳ 06-rbac-permission-matrix.md (In Progress — Authorization matrix)  
⏳ 07-business-rules-and-edge-cases.md (In Progress — Business logic documentation)  
⏳ 08-frontend-design.md (In Progress — UI/UX specifications)  
⏳ 09-testing-strategy.md (In Progress — Test cases and coverage targets)  
⏳ 10-implementation-roadmap.md (In Progress — Phased delivery plan)  
⏳ 11-production-rollout-and-rollback.md (In Progress — Deployment procedures)  

**Key Questions Requiring Approval:**

1. ⚠️ Holiday calendar department-specific support (YES/NO)?
2. ⚠️ Attendance policy employee-specific shifts (YES/NO — defer to 1.3)?
3. ⚠️ Leave policy department-specific eligibility (YES/NO)?
4. ⚠️ Auto-assign default policy to new employees (YES/NO)?
5. ⚠️ Track historical calendar used for each leave (YES/NO)?
6. ⚠️ Optional holiday auto-enrollment or manual application (MANUAL)?

---

## Next Steps

**Upon Approval:**

1. **Approve architectural decisions** (decisions 1-6 above)
2. **Approve technical design** (schema, APIs, modules)
3. **Schedule Phase 1 kickoff** (Holiday Calendar Management)
4. **Assign development team** (backend, frontend, QA)
5. **Set up infrastructure** (dev database, CI/CD pipeline updates)

**Before Phase 1 Implementation:**

- Complete remaining Phase 0 documents (04-11)
- Share audit with stakeholders
- Confirm project scope and timeline
- Schedule design review with team leads
- Create JIRA epics and stories from requirements

---

## Document References

**Phase 0 Audit Documents:**
- 01-current-system-audit.md (this directory)
- 02-functional-requirements.md (this directory)
- 03-technical-design.md (this directory)

**Existing Documentation:**
- Workmark-Backend-proj: docs/release/, docs/integration/
- Workmark-UI-proj: docs/ (architecture, security, API integration)

---

**Prepared by:** Copilot Principal Software Architect  
**Review by:** rajneesh-sys  
**Approval Status:** ⏳ AWAITING APPROVAL  
**Review Date:** 2026-12-13  

**Next Checkpoint:** Phase 1 (Holiday Calendar Management) — Implementation begins upon approval
