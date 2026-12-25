# WorkMark GAP 4 — Phase 2.6 Implementation Report

**Status:** Implemented and verified on local feature branches; not pushed,
merged, or deployed. Automatic leave allocation remains disabled.

## 1. Executive summary

Phase 2.6 implemented the approved policy lifecycle, eligibility/reconciliation
review safeguards, Swagger documentation corrections, and focused regression
coverage. It did not implement the recurring accrual worker, ledger-adjustment
application, production reconciliation, frontend accrual UI, or automatic
allocation.

The existing immutable leave ledger remains the only source of balances.
Existing employees are not made eligible by policy activation or by adding
employment history alone. A read-only reconciliation preview and evidence-
backed, independent review path can mark an employee/type `RECONCILED` only
when no ledger adjustment is required. Any non-zero or ambiguous assessment
remains blocked for the separately authorized apply workflow.

**Final recommendation:** GO to begin Phase 3 development in disabled or
dry-run mode after separate approval. NO-GO for production enablement.

## 2. Architecture and implementation

### Versioned policy lifecycle

Added tenant-scoped HR/Company Admin operations at
`/api/v1/leaves/policy-versions` to list and create versions, finalize
eligibility, activate and close a version, and request allocation enablement.
Legacy leave-policy endpoints remain unchanged. Version lifecycle rules:

- Draft versions start inactive and allocation-disabled.
- Eligibility finalization freezes eligibility configuration; activation
  requires finalized eligibility, non-retroactive effective dates, and no
  conflicting active period.
- Close/activation operations use a PostgreSQL advisory lock per company and
  leave type, with the database constraints/triggers as a second line of
  defense.
- Activation does not enable credits. V25's singleton rollout row is
  constrained to `automatic_allocation_enabled = FALSE`; the service rejects
  enablement while this gate is false. A future separately approved phase
  must change the gate deliberately.
- Policies that require unsupported deferred-excess behavior cannot be
  enabled. Lowering a maximum does not reduce existing balances.

### Employee/type eligibility and historical review

V25 creates a unique company/employee/paid-leave-type eligibility row and an
immutable event history. Statuses are `PENDING`, `VERIFIED_NEW_HIRE`,
`RECONCILED`, and `EXCLUDED`.

- Every employee existing at migration time is backfilled as `PENDING` for
  CASUAL, SICK, and EARNED. No missing employment history or entitlement
  provenance is inferred.
- Bulk-imported employees remain `PENDING`, even if the import contains a
  historical joining date.
- An individual hire is marked `VERIFIED_NEW_HIRE` only when created after
  the recorded cutover and its joining date is not before the company's
  current local date. A historical joining date remains `PENDING`.
- Employee, policy, and relevant ledger/history changes invalidate a
  reconciled/verified gate back to `PENDING` with an audit event.
- UNPAID is excluded from paid eligibility and is rejected by reconciliation
  endpoints and existing ledger controls.

### Read-only reconciliation and review

Added `/api/v1/leaves/accrual-eligibility` for employee/type preview, review
request, case retrieval, and independent approval. Preview is read-only and
returns a fingerprint tied to the assessment and relevant company,
employee, policy, employment-period/event, ledger, source-allocation, and
eligibility state.

Review requests require a current fingerprint, evidence reference, reason,
and pending eligibility. Approval requires a different authorized tenant
staff member, rechecks the fingerprint under employee/case locks, and records
the reviewer and reason. A changed assessment becomes `STALE`. Only an
unchanged no-adjustment case can transition eligibility to `RECONCILED`.
These APIs never write leave ledger entries. Non-zero adjustments, untracked
ledger rows, manual history, ambiguous employment, or missing/uncertain
provenance stay blocked.

The Phase 2.6 individual review is not the company-wide two-person
reconciliation-apply workflow approved in D06. That workflow remains a
production gate and is not implemented.

## 3. Approved business rules and boundaries

All decisions D01–D12 are recorded as approved in
[`PHASE_2_6_BUSINESS_DECISIONS.md`](./PHASE_2_6_BUSINESS_DECISIONS.md).
Implementation preserves their key constraints:

- FEFO consumption with oldest source as tie-breaker; company-local strict
  expiry boundary, where the expiry date is the first unusable day and zero
  expiry months means no expiry.
- Prospective midyear policy changes; no automatic retrospective clawbacks.
  Policy-year-boundary changes are the default.
- Historical balances and ledger rows are preserved. No inferred provenance;
  existing cohorts remain pending until evidence-backed review. Corrections
  require a future authorized compensating-entry workflow.
- Negative balances remain disabled by default; any permitted policy needs a
  numeric floor and recovery terms. Existing negative balances are not
  silently clamped.
- Missed accrual periods, when implemented, must be processed chronologically
  and idempotently; employment, company, and account suspension states remain
  independent.
- Public holidays remain calendar events, not paid-leave debits. Floating
  holiday entitlement is deferred to Phase 4.

D03 is approved conditionally: forfeiture requires explicit approved policy
and legal permission; otherwise excess must be preserved through deferred
entitlement. Deferred release/expiry mechanics are not implemented, so
policies requiring them remain disabled. No remaining business decision is
being silently resolved in code.

## 4. Database migration

Added only
[`V25__phase_2_6_leave_policy_lifecycle_and_enrollment.sql`](../../src/main/resources/db/migration/V25__phase_2_6_leave_policy_lifecycle_and_enrollment.sql).
No historical migration was modified. V25:

- Adds excess-entitlement, forfeiture-reference, negative-floor, and recovery-
  term metadata to existing policy tables.
- Adds the fail-closed rollout configuration, constrained false.
- Adds tenant-FK-protected eligibility and immutable eligibility events;
  backfills all existing employees as pending for the three paid leave types.
- Adds reconciliation review cases, a unique pending case index, tenant FKs,
  guarded one-way review transitions, and immutable audit constraints.
- Extends policy-version database transition guards for finalize, activate,
  close, and guarded enablement.

Migration, schema validation, and migration regression tests passed in the
PostgreSQL-backed full suite. Production schema/data was not accessed.

## 5. Changed files

### Backend

- **Migration:** `src/main/resources/db/migration/V25__phase_2_6_leave_policy_lifecycle_and_enrollment.sql`.
- **New controllers:** `LeavePolicyVersionController`,
  `LeaveReconciliationController`.
- **New services:** `LeavePolicyVersionService`,
  `LeaveAccrualEligibilityService`,
  `LeaveEntitlementReconciliationService`.
- **New DTOs:** `LeavePolicyVersionCloseRequest`,
  `LeavePolicyVersionCreateRequest`, `LeavePolicyVersionView`,
  `LeaveReconciliationCaseApproveRequest`,
  `LeaveReconciliationCaseCreateRequest`,
  `LeaveReconciliationCaseView`, `LeaveReconciliationPreviewView`.
- **New entities/enums:** `LeaveAccrualEligibility`,
  `LeaveAccrualEligibilityEvent`, `LeaveAccrualEligibilitySource`,
  `LeaveAccrualEligibilityStatus`,
  `LeaveEntitlementReconciliationCase`,
  `LeaveExcessEntitlementTreatment`, `LeaveReconciliationCaseStatus`.
- **New repositories:** `LeaveAccrualEligibilityEventRepository`,
  `LeaveAccrualEligibilityRepository`,
  `LeaveEntitlementReconciliationCaseRepository`.
- **Modified application files:** `EmployeeImportService`,
  `EmployeeService`, `LeaveBalanceView`, `LeavePolicyRequest`,
  `LeavePolicyView`, `LeavePolicy`, `LeavePolicyVersion`,
  `LeaveBalanceEntryRepository`, `LeavePolicyVersionRepository`,
  `LeaveAccrualLedgerService`, `LeaveEntitlementPreviewService`,
  `LeaveLedgerService`, and `LeaveService`.
- **Modified/added test coverage:** `MigrationTenantIntegrityTest`,
  `PasswordResetMigrationSafetyTest`, `EmployeeImportIntegrationTest`,
  `EmployeeServiceTest`, `LeaveLedgerConcurrencyIntegrationTest`,
  `LeaveLedgerServiceTest`, and new
  `LeaveEntitlementReconciliationIntegrationTest`.

### Frontend documentation only

Updated `docs/AUTHENTICATION_FLOW.md`, `docs/BACKEND_API_INVENTORY.md`,
`docs/BACKEND_FRONTEND_COVERAGE_MATRIX.md`, and
`docs/TENANT_SECURITY_MODEL.md` in the UI repository. They now document
conditional/authenticated `/v3/api-docs`, production-disabled defaults,
removal of interactive Swagger UI for security reasons, and Postman or
IntelliJ HTTP Client alternatives. No UI dependency or frontend feature was
added.

### GAP 4 records

Updated `PHASE_2_6_BUSINESS_DECISIONS.md`,
`PHASE_2_6_CORRECTIVE_ACTION_PLAN.md`, and
`GAP_4_CURRENT_PROGRESS_AND_PHASE_3_READINESS_REPORT.md`; added this report.

## 6. Verification results

| Verification | Result |
|---|---|
| Full backend suite via `scripts/test-postgres.ps1` | PASS — 352 tests, 44 suites, 0 failures, 0 errors, 0 skipped |
| PostgreSQL integration and migration/schema validation | PASS — exercised by the full suite against isolated PostgreSQL |
| `bootJar` | PASS — included in the full script |
| Policy and reconciliation controls | PASS — coverage includes read-only preview, independent reviewer, stale assessment, tenant isolation, UNPAID rejection, and disabled rollout gate |
| Employee hire/import gating | PASS — current-date individual hire is verified; historical individual hire and bulk-import employees remain pending |
| Backend `git diff --check` | PASS |
| Frontend `git diff --check` | PASS |
| OWASP Dependency-Check | Latest recorded result: 176 dependencies, zero vulnerability matches. OSS Index was unavailable without credentials. The last scan preceded the final test-only company-time-zone assertion edit; no dependency manifest or runtime source changed after it. |
| PostgreSQL 15/17 CI matrix | Not rerun on this unmerged local branch; latest merged-main CI evidence remains in the baseline progress report. |

Build output contains existing deprecation/unchecked-operation warnings; no
build or test failure remains.

## 7. Worked calculation context

The calculation engine was not rewritten in Phase 2.6. For example, an annual
entitlement of 24 days with 184 eligible days in a 365-day policy year yields
`24 × 184 / 365 = 12.0986…` days before the configured rounding rule. The
existing BigDecimal engine remains responsible for period calculations and
rounded-cumulative reconciliation; Phase 2.6 only gates eligibility and
review. No ledger credit is emitted by the preview or review endpoints.

## 8. Security, concurrency, and audit assessment

- Controller and service paths enforce tenant-scoped HR/Company Admin access;
  employee/case/policy lookups include company scope, and database foreign
  keys bind related employee/reviewer rows to the same tenant.
- Company/type advisory locks serialize policy lifecycle and review creation.
  Employee and review rows are locked during approval. A partial unique index
  prevents multiple pending cases for the same company/employee/type.
- Fingerprints are revalidated at approval; stale cases cannot reconcile the
  employee. Eligibility events and reconciliation cases are database-guarded
  against destructive mutation.
- The rollout table and policy constraints fail closed. No Phase 2.6 path
  schedules or posts automatic credits; the ledger remains the only balance
  authority.
- Worker-level distributed claims, missed-period retries, expiry/carry-forward
  processing, metrics, and job operations are not present and have not been
  claimed as secured by this work.

## 9. Remaining gaps and rollout decision

The original 18-gap inventory now has 4 completed items (G01, G02, G13, G18)
and **14 remaining** (G03–G12 and G14–G17):

- **Phase 3 delivery:** G04 recurring accrual/catch-up worker, G05 distributed
  coordination and operations, and G06 carry-forward/expiry orchestration.
- **Historical-cohort production gate:** G03 authorized reconciliation apply
  with two-person company-wide approval. It is not needed for a narrowly
  restricted verified-new-hire-only pilot that excludes existing employees.
- **Production gate:** G17 authorized non-production migration/data rehearsal.
- **Phase 4:** G07–G09 holiday assignment, floating holidays, and holiday /
  attendance interaction.
- **UI / broader coverage:** G10–G12 admin/self-service UI and full acceptance
  test breadth.
- **Other limitations:** G14 eligibility dimensions beyond the supported
  company/department scope, G15 direct restoration-credit reversal, and G16
  large-company preview performance characterization.

The revised 34-checkpoint score is **64.7%** (17 complete, 10 partial,
7 missing, 0 regressions); the pre-Phase-2.6 baseline was 60.3%. This score
does not imply production readiness.

**Phase 3 development: GO recommendation, subject to separate approval, only
in disabled/dry-run mode. Production enablement: NO-GO.** Before enabling any
automatic credit, complete the applicable G03–G06 and G17 gates, validate
employee/policy cohorts, pass PostgreSQL concurrency/idempotency and tenant
isolation testing, and obtain a separate rollout approval. Do not enable
allocation through direct database changes or by bypassing the V25 guard.
