# WorkMark Release 1.2 — Phase 0 Audit Complete

> **Holiday calendar security hotfix:** The Phase 0 assessment below is historical.
> The holiday API now resolves the actor through `CurrentTenant`, requires the
> URL company to match the authenticated tenant, and scopes calendar and
> employee ownership checks to that tenant. A missing authentication returns
> 401, a company mismatch returns 403, and a foreign or missing nested resource
> returns 404. Tenantless Super Admin accounts have no holiday tenant access.
> Existing write-role annotations and endpoint DTOs are unchanged.
>
> PostgreSQL integration tests exercise real JWT authentication, all holiday
> routes across tenants, nested ownership, and publish/archive actor IDs. The
> Gradle build passed; its shutdown logs included scheduled-worker database
> connection errors after test containers stopped. The runtime dependency scan
> reported no vulnerabilities, but its Sonatype analyzer was unavailable due
> to missing credentials. OpenAPI generation and selected holiday response
> codes were checked, not a complete contract comparison. Staging and
> production validation remain outstanding.
>
> **Deployment:** After review and CI, deploy the built application using the
> normal release process to an authorized staging environment with V19 already
> applied; do not alter historical migrations. Verify valid Company Admin and
> HR creation, same-tenant listing, 401/403/404 isolation, and publish/archive
> audit actors using test tenants. Monitor failures before any separately
> approved production rollout. If rollback is needed, redeploy the previous
> application artifact; no schema rollback is required, but that artifact
> restores the known authentication and tenant-isolation defects.

**Status:** ✅ AUDIT COMPLETE — AWAITING APPROVAL
**Date:** 2026-12-13
**Checkpoint:** Phase 0 (Read-only System Audit and Technical Design)

---

## What Has Been Completed

I have completed a comprehensive **Phase 0 audit and technical design** for WorkMark Release 1.2. As per your instructions, **no implementation code has been written** — only read-only analysis and design documentation.

### Documents Delivered (4 Core Documents)

Located in: `D:\Study\Projects\WorkMark\Workmark-Backend-proj\docs\release\1.2\`

1. **00-phase-0-checkpoint.md** (This Checkpoint)
   - Executive summary of Phase 0 findings
   - Risk assessment and mitigation strategies
   - 6 architectural decisions requiring approval
   - Deployment and rollback procedures
   - Sign-off checklist

2. **01-current-system-audit.md** (38 KB, 29k characters)
   - Complete architecture overview (Java 21, Spring Boot, PostgreSQL, React)
   - Database schema analysis (18 existing migrations, immutable audit trails)
   - Leave management current state (types, policies, balance ledger, workflows)
   - Attendance current state (check-in/out, corrections, limitations)
   - Authentication and authorization (JWT, 5 roles, tenant isolation)
   - Frontend architecture (React Router, TanStack Query, Axios)
   - API contracts summary (40+ endpoints)
   - Testing infrastructure overview
   - Known production issues and gaps

3. **02-functional-requirements.md** (32 KB, 32k characters)
   - Detailed Phase 1 requirements: Holiday Calendar Management
     - Holiday definitions (mandatory/optional)
     - Calendar assignments (employee/department/location/company levels)
     - Weekly off configuration
     - Calendar lifecycle (DRAFT → PUBLISHED → ARCHIVED)
     - Import/export functionality
   - Phase 2: Configurable Leave Policies
     - Versioned policies with effective dates
     - Accrual processing (monthly, quarterly, annual) with idempotence
     - Pro-rata allocation for new joiners
     - Probation-period support
     - Carry-forward with expiry
     - Policy-to-employee assignment
   - Phase 3: Attendance Policy Management
     - Working hours, grace periods, minimums configuration
     - Deterministic status calculation (9 possible statuses)
     - Policy versioning and effective dates
   - Phase 4: Attendance Regularization
     - 9 correction types (missed check-in, work-from-home, etc.)
     - Employee submission with deadline/limit enforcement
     - Manager approval of direct reports
     - HR override with justification
     - Immutable audit trail
   - Cross-module integration rules (holiday-leave, policy-attendance, leave-attendance)
   - 7 ambiguous requirements flagged for stakeholder decisions

4. **03-technical-design.md** (21 KB, 21k characters)
   - Database schema design for 4 Flyway migrations (V19-V22)
     - Holiday calendar tables (calendars, holidays, weekly_off_configs, assignments)
     - Leave policy tables (leave_types, leave_policies, policy_assignments)
     - Attendance policy tables (policies, history)
     - Regularization tables (requests, history)
   - Module architecture (5 new backend modules, 3 new frontend feature areas)
   - Service layer interactions (data flow diagrams)
   - API contracts (40+ new REST endpoints)
   - Frontend component structure (new pages and updated pages)
   - Data migration strategy (opening balances, default policies, backfill)
   - Security considerations (tenant isolation, authorization, data protection)
   - Performance and indexing strategy
   - Risk mitigation

---

## Key Audit Findings

### What Works Well (Preserve)
✅ Clean modular architecture with clear separation of concerns
✅ Multi-tenant isolation enforced at application and database levels
✅ Immutable audit trails for leave and attendance corrections
✅ Flyway migration strategy (18 successful migrations, V19 ready)
✅ Leave balance ledger with transaction-based tracking
✅ Comprehensive RBAC (5 roles, no self-approval loopholes)
✅ JWT token revocation via version counter (prevents replay)

### What's Missing (1.2 Scope)
❌ Holiday calendar system (no non-working-day recognition)
❌ Leave policy versioning (policies are flat, unversioned, apply immediately)
❌ Accrual processing (no scheduled accrual; allocations only)
❌ Attendance policies (no configurable working hours, grace periods, or status rules)
❌ Attendance regularization (no workflow for missed check-in/out corrections)
❌ Custom leave types (only 4 hardcoded types)

### Data to Preserve
✅ Existing leave requests → Unchanged
✅ Existing leave balances → Preserved via opening allocation entries
✅ Existing attendance records → Unchanged; new policy applies to future only
✅ Employee master, company data → Intact

---

## Critical Decisions Requiring Your Approval

Before Phase 1 implementation can begin, please confirm your preference for these 6 architectural decisions:

### Decision 1: Holiday Calendar Scope
**Question:** Can departments within the same company have different holidays?

**Option A (Recommended):** No. All employees use company-wide calendar + employee-specific overrides.
- Pros: Simpler implementation, easier to maintain
- Cons: Requires regional company support in future
- Timeline Impact: Minimal

**Option B:** Yes. Support department-specific holiday calendars with deterministic tie-break rules.
- Pros: Flexible for multi-location companies
- Cons: More complex assignment logic, more database queries
- Timeline Impact: +1 week

**Your Decision:** [ ] Option A   [ ] Option B

---

### Decision 2: Attendance Policy Scope
**Question:** Can specific employees or departments have different working hours?

**Option A (Recommended):** No. Company-wide policy applies to all employees.
- Pros: Simpler implementation, easier to manage
- Cons: Requires shift support deferred to Release 1.3
- Timeline Impact: Minimal

**Option B:** Yes. Support multiple shifts and employee-specific assignments.
- Pros: Flexible for shift-based organizations
- Cons: Significant complexity; affects status calculation
- Timeline Impact: +3 weeks (defer to 1.3)

**Your Decision:** [ ] Option A   [ ] Option B (Defer to 1.3)

---

### Decision 3: Leave Policy Eligibility Filtering
**Question:** Can leave policies be restricted to specific departments or employee categories?

**Option A (Recommended):** No. Policies apply company-wide; use policy assignment for per-employee control.
- Pros: Simpler implementation
- Cons: Less granular control
- Timeline Impact: Minimal

**Option B:** Yes. Support eligibility filters (department, employment_category, etc.) in policy definition.
- Pros: Cleaner policy model for large companies
- Cons: More complex policy resolution logic
- Timeline Impact: +1 week

**Your Decision:** [ ] Option A   [ ] Option B

---

### Decision 4: Automatic Policy Application to New Employees
**Question:** Should new employees auto-assign to default policy or require manual assignment?

**Option A (Recommended):** Auto-assign default policy at hire date.
- Pros: Operational efficiency, no manual step needed
- Cons: Requires explicit "default" policy designation
- Timeline Impact: Minimal

**Option B:** Require manual assignment; HR assigns policy explicitly.
- Pros: Explicit control over all assignments
- Cons: Operational overhead
- Timeline Impact: Minimal

**Your Decision:** [ ] Option A   [ ] Option B

---

### Decision 5: Holiday Calendar Version Tracking for Historical Leave
**Question:** When viewing historical leave approval, should we track which holiday calendar was used?

**Option A (Recommended):** Yes. Store calendar_id reference in leave_request.
- Pros: Historical accuracy; supports audit queries
- Cons: Slight schema complexity
- Timeline Impact: Minimal

**Option B:** No. Only current calendar used for display.
- Pros: Simpler schema
- Cons: Cannot verify historical calculations
- Timeline Impact: Minimal

**Your Decision:** [ ] Option A   [ ] Option B

---

### Decision 6: Optional Holiday Selection Process
**Question:** How should employees claim optional holidays?

**Option A (Recommended):** Manual application. Optional holidays do not auto-grant leave; employee must apply and policy must permit.
- Pros: Clear workflow; employee chooses when to use
- Cons: More leave requests to process
- Timeline Impact: Minimal

**Option B:** Auto-enrollment. Optional holidays are pre-selected for eligible employees.
- Pros: Reduces manual effort
- Cons: Less employee choice
- Timeline Impact: Minimal

**Your Decision:** [ ] Option A   [ ] Option B

---

## Implementation Roadmap (8 Phases, ~20 Weeks)

| Phase | Feature | Duration | Priority |
|-------|---------|----------|----------|
| 1 | Holiday Calendar Management | 3 weeks | CRITICAL |
| 2 | Configurable Leave Policies | 4 weeks | CRITICAL |
| 3 | Attendance Policy Management | 3 weeks | CRITICAL |
| 4 | Attendance Regularization | 3 weeks | HIGH |
| 5 | Reporting Integration | 2 weeks | MEDIUM |
| 6 | Frontend Implementation | 2 weeks | CRITICAL (parallel) |
| 7 | Security & Testing | 2 weeks | CRITICAL |
| 8 | Production Readiness | 2 weeks | CRITICAL |

---

## Risks Identified

### High-Severity Risks
🔴 **Accrual duplicate-credit from job retries**
- Mitigation: Idempotence key with unique constraint; test retries

🔴 **Circular dependency: Holiday → Leave → Attendance**
- Mitigation: Deterministic precedence rules; automated testing

🔴 **Policy versioning complexity**
- Mitigation: Comprehensive integration tests; audit queries

🔴 **Backward compatibility with existing leave balances**
- Mitigation: Migration script with pre/post-migration reconciliation

### Medium-Severity Risks
🟡 **Performance with large holiday calendars**
- Mitigation: Proper indexing; application-level caching

🟡 **Regularization approval loop (manager rejects, HR re-approves)**
- Mitigation: Clear workflow; audit trail; self-approve prevention

---

## What Requires Approval Before Phase 1

1. ✅ **Audit Findings**: Review 01-current-system-audit.md
   - Confirm existing architecture assessment is accurate
   - Confirm backward compatibility strategy is acceptable

2. ✅ **Functional Requirements**: Review 02-functional-requirements.md
   - Confirm all phases 1-4 requirements are correct
   - Provide feedback on ambiguous requirements (decisions 1-6)

3. ✅ **Technical Design**: Review 03-technical-design.md
   - Confirm database schema design
   - Confirm API contract structure
   - Confirm module architecture

4. 🔴 **6 Architectural Decisions**: Approve decisions 1-6 above
   - Holiday calendar scope
   - Attendance policy scope
   - Leave policy eligibility
   - New employee policy assignment
   - Historical calendar tracking
   - Optional holiday selection

5. ✅ **Timeline**: Confirm 20-week schedule is acceptable

---

## Next Steps Upon Approval

**Immediate (Day 1-3):**
1. Submit Phase 0 approval with decisions 1-6
2. I will complete remaining Phase 0 documents:
   - 04-database-migration-design.md (V19-V22 detailed SQL)
   - 05-api-contracts.md (Full OpenAPI 3.0 specs)
   - 06-rbac-permission-matrix.md (Authorization matrix)
   - 07-business-rules-and-edge-cases.md (Edge case catalog)
   - 08-frontend-design.md (UI/UX specifications)
   - 09-testing-strategy.md (Test cases and coverage targets)
   - 10-implementation-roadmap.md (Sprint breakdown)
   - 11-production-rollout-and-rollback.md (Deployment procedures)

**Short-term (Week 1-2):**
1. Share completed Phase 0 audit with development team
2. Schedule design review with team leads
3. Create JIRA epics and stories from requirements
4. Set up dev database and CI/CD pipeline updates
5. Assign development team (backend, frontend, QA)

**Phase 1 Kickoff (Week 3):**
1. Begin Holiday Calendar Management implementation
2. Backend: Entities, repositories, services, APIs
3. Frontend: Holiday calendar management pages
4. QA: Test cases, E2E scenarios
5. Target delivery: Week 5

---

## Document Access

All Phase 0 documents are located at:

**Backend Project:**
```
D:\Study\Projects\WorkMark\Workmark-Backend-proj\docs\release\1.2\
├── 00-phase-0-checkpoint.md (This document)
├── 01-current-system-audit.md
├── 02-functional-requirements.md
└── 03-technical-design.md
```

**Documents can be shared with:**
- Product owners
- Development team
- Architecture review board
- Security team
- QA lead

---

## Sign-Off

**Phase 0 Audit Status:** ✅ COMPLETE

**Awaiting Approval On:**
1. ⏳ Architectural decisions (1-6)
2. ⏳ Functional requirements accuracy
3. ⏳ Technical design feasibility
4. ⏳ Timeline/resource allocation
5. ⏳ Go/No-Go for Phase 1 kickoff

**Once Approved:**
- Phase 1 implementation begins immediately
- Remaining Phase 0 documents delivered within 3 days
- Full team onboarding and planning

---

**Prepared by:** Copilot Principal Software Architect
**Review Date:** 2026-12-13
**Approval Status:** ⏳ AWAITING YOUR RESPONSE

**Please provide:**
1. Approval/rejection with feedback
2. Answers to decisions 1-6
3. Any questions or concerns about the audit

**Once received, I will:**
1. Incorporate your feedback
2. Complete remaining Phase 0 documents
3. Begin Phase 1 implementation upon final approval
