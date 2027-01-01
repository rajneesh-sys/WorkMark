# WorkMark GAP 4 — Current Progress and Phase 3 Readiness

## Phase 3.3 independent acceptance update — 2026-12-25

- Current `main` was merged safely into the feature branch using a merge commit.
- An atomic tenant-claim defect was found and corrected with PostgreSQL `FOR UPDATE SKIP LOCKED`
  plus locked update/returning and lease recheck.
- PostgreSQL 15 and 17 pass 365 tests across 46 suites.
- Independent PostgreSQL 17 acceptance passed for two/three separate application JVMs
  contending for the same tenant, pre-commit claim rollback, committed claim takeover, and
  stale lease renewal rejection. The workers had distinct OS PIDs and PostgreSQL backend PIDs.
- Three separate application JVMs completed a synthetic scheduler `DRY_RUN` workload at
  1,000 employees (39.686 s, 25.20 employees/s) and 10,000 employees (364.882 s,
  27.41 employees/s). Neither workload posted ledger operations/entries.
- Ledger-transaction interruption, uncertain commit retry, stale ledger mutation, connection
  interruption, independent carry/expiry/deferred-release races, and lifecycle races remain
  untested. The workload is dry-run only and does not establish execute-path capacity.
- The original 18-gap inventory remains 4 closed (G01, G02, G13, G18) and 14 open
  (G03–G12, G14–G17). G04–G06 have significant code implementation but remain acceptance-open.
- The 34-checkpoint score is 64.7% (15 complete, 14 partial, 4 missing, 1 regression);
  deferred Phase 4/5 packages are not treated as Phase 3 completions.
- Phase 3.3 final acceptance: NO-GO.
- Phase 4 development: NO-GO.
- Production enablement: NO-GO.

## Phase 3.2 deferred and recovery update — 2026-12-25

- V28 implements supporting deferred-entitlement lots and lifecycle operations.
- Deferred release is FEFO-ordered and creates only a normal immutable ledger credit.
- Stale tenant workers are fenced at automatic accrual, carry/expiry and deferred release.
- PostgreSQL 15 and 17 pass 364 tests across 46 suites.
- Synthetic keyset pagination improved with the `(company_id, id)` index.
- Comprehensive independent-worker interruption and production-scale work remain Phase 3.3.
- Production execution remains disabled and no production data/Azure resource was accessed.

## Phase 3.1 entitlement lifecycle update — 2026-12-25

- V27 adds explicit immutable operation provenance for accrual, carry-forward, manual credit,
  reconciliation adjustment, consumption, expiry, restoration and reversal.
- Due carry-forward expiry is reconciled before entitlement mutations, preventing expired
  tracked carry-forward from being consumed during scheduler downtime.
- Scheduler employee processing proposes carry/expiry in dry-run and invokes existing
  idempotent carry/expiry ledger operations in execute-mode test environments.
- PostgreSQL 15 and 17 suites pass 361 tests across 46 suites.
- Docker and Dependency-Check pass.
- Deferred entitlement release/expiry/carry semantics remain unapproved and fail closed.
- Comprehensive multi-replica recovery and load evidence remain Phase 3.2 scope.

## Phase 3 implementation update — 2026-12-25

Phase 3 scheduler infrastructure is implemented on the dependent feature branch
`feature/gap-4-phase-3-accrual-scheduler`. The branch is **not merged or deployed**.
The default remains `DISABLED`; tenant dry-run controls are available, and `EXECUTE`
is rejected even if an individual policy appears eligible.

- V26 adds scheduler runs, tenant controls, tenant leases/cursors, and append-only run items.
- Shared employment resolution and accrual operation identity are reused.
- Monthly, quarterly, annual and upfront period discovery uses existing calendar/proration logic.
- PostgreSQL 15 and 17 full suites pass with 359 tests across 46 suites.
- Docker image build passes. Dependency-Check reports 176 dependencies and zero matches.
- Carry-forward/expiry orchestration, full replica concurrency/recovery acceptance, synthetic
  tenant-scale evidence and historical reconciliation apply remain incomplete.
- Phase 4 development remains NO-GO until the remaining Phase 3 operational gaps are closed.
- Production enablement remains NO-GO.

**Audit date:** 2026-12-19

## Latest implementation update — Phase 2.6

This update supersedes conflicting readiness conclusions below. Sections 1–15
retain the original pre-Phase-2.6 audit as historical evidence.

- **Phase 2.6 controls:** Implemented on the dedicated local feature branch;
  not pushed, merged, deployed, or enabled. V25 is additive. Versioned-policy
  lifecycle controls, employee/type enrollment states, and a read-only,
  evidence-backed reconciliation review path are in place.
- **Allocation safety:** The database rollout gate remains fixed to `FALSE`;
  attempts to enable automatic allocation are rejected. There is no scheduler
  or reconciliation-apply workflow. Existing employees are backfilled to
  `PENDING`; bulk imports remain pending; verified individual post-cutover
  hires are separately marked. `UNPAID` cannot receive paid credits.
- **Decision status:** D01–D12 are approved and recorded in
  [`PHASE_2_6_BUSINESS_DECISIONS.md`](./PHASE_2_6_BUSINESS_DECISIONS.md).
  Deferred entitlement behavior, historical adjustment application, and
  floating-holiday entitlement remain unimplemented and gated/deferred.
- **Verification:** `scripts/test-postgres.ps1` passed with **352 tests across
  44 suites**, zero failures/errors/skips, including `bootJar`, PostgreSQL
  migrations and schema checks. Backend and frontend `git diff --check`
  passed. The latest Dependency-Check result remains **176 dependencies,
  zero vulnerability matches**; OSS Index was unavailable for lack of
  credentials.
- **Revised criteria score:** **64.7%** — 17 complete, 10 partial, 7 missing,
  0 regressions across the original 34 checkpoints:
  `(17 + 10 × 0.5) / 34 = 64.7%`. The score is a progress indicator, not a
  release-readiness measure.
- **Readiness:** **GO recommendation for Phase 3 development in disabled or
  dry-run mode**, subject to separate Phase 3 approval and the acceptance
  gates in the implementation report. **NO-GO for production enablement.**
  Five production enablement packages remain: historical reconciliation
  apply where existing cohorts are included (G03), the accrual worker (G04),
  distributed job coordination/operations (G05), carry-forward/expiry
  orchestration (G06), and authorized migration/data rehearsal (G17).
  G03 is not required for a restricted verified-new-hire-only pilot if no
  historical cohort is enabled.

**Scope:** Backend and frontend repositories, latest GitHub `main` refs, actual source, migrations, tests, CI and retained phase reports.
**Boundaries observed:** No application source or migration edits, production/Azure access, branch merge/rebase/reset/clean, allocation enablement, or deployment. The only workspace deliverable is this report. Fetching refreshed remote-tracking refs only.

## 1. Executive summary

Phase 1 and Phase 2 were preserved in the Spring Boot migration and are
present in the merged backend `main` tree. Their source and tests are not
merely described in reports: the current tree contains V22-V24, versioned
policy/employment entities, the BigDecimal calculator, preview/reconciliation
services, ledger provenance, concurrency tests and onboarding/import hooks.
Backend PR #11 and frontend PR #12 are both merged.

The foundation is substantial, but GAP 4 is **not ready for production**:

- No leave accrual scheduler/worker, missed-period reconciliation loop,
  expiry worker, job status/failed-job surface, or policy-version management
  API exists.
- Holiday assignment and optional/floating holiday entitlement are not
  integrated with leave accrual.
- The frontend still uses legacy leave-policy and balance flows; the new
  versioned policy, preview and reconciliation services have no UI/API path.
- Several Phase 2 business decisions remain unapproved. The code has
  deterministic behavior for some of them, but implementation is not proof
  that the policy was approved.
- Existing balances remain protected from automatic allocation. Reconciliation
  is read-only; there is no authorized apply/approval workflow.
- **Cross-repository documentation regression:** frontend `main` says the
  backend packages interactive Swagger UI, but current backend `main` uses
  the springdoc API-only starter, not the UI starter.

Verification is strong for the implemented foundation: local full suite
passed **345 tests across 43 suites** on PostgreSQL 17; GitHub CI on merged
backend `main` passed PostgreSQL 15 and 17 jobs, the migration-suite
assertions, `bootJar`/production image build and Dependency-Check. The latest
Dependency-Check report artifact contains **176 dependencies and zero
vulnerability matches** across the configured production and test runtime
scopes. This supersedes historical nonzero Phase 2.1/2.2 reports; OSS Index
was unavailable due missing credentials.

**Progress score: 60.3%.** This is a criteria-based score, not a count of
phases: 34 audit checkpoints are scored COMPLETE = 1, PARTIALLY IMPLEMENTED =
0.5, and MISSING/REGRESSION DETECTED = 0. Results: 15 complete, 11 partial,
7 missing, 1 regression; `(15 + 11 × 0.5) / 34 = 60.3%`.

**Recommendation: NO-GO for Phase 3 accrual implementation until the
policy decisions in §10 are explicitly approved. NO-GO for production
enablement.** The current merged code has no recurring accrual path to enable.

## 2. Repository and branch integration audit

Remote-tracking refs were refreshed from GitHub without changing local
branches. Local `main` branches were intentionally left stale and untouched.

| Repository | Local `main` | Local migration branch | Latest remote `main` | Integration result |
|---|---|---|---|---|
| Backend `WorkMark` | `af68e3a` (60 commits behind after refresh) | `72d943d` | `90942b6` | `72d943d` and original feature commit `1f6bf20` are ancestors of `origin/main`; `git diff origin/main migration/spring-boot-4.2.1` is empty. PR #11 merged at `90942b6`. |
| Frontend `Workmark-UI-proj` | `4e8e148` (24 commits behind after refresh) | `82e8875` | `e6092c4` | `82e8875` is an ancestor of `origin/main`; tree diff is empty. PR #12 merged at `e6092c4`. |

GitHub currently advertises only `main` as a remote head in both repositories.
Local feature refs remain (some track deleted remote branches); they were not
deleted or rewritten. Backend has no stash. Frontend retains
`stash@{0}` (`WIP on main: 0f4902b`, deployment/config/documentation files);
it was inspected by name/stat only and left untouched.

### Phase origins and preservation

- The migration baseline report states the migration branch began with
  uncommitted GAP 1/2/3 and GAP 4 work, including untracked Phase 1/2 source,
  tests, V22/V23 and reports. Thus pre-migration `HEAD` alone was not a
  complete snapshot.
- Commit [`1f6bf20`](https://github.com/rajneesh-sys/WorkMark/commit/1f6bf20) subsequently captured the
  implementation and reports, including V22, V23, the calculator, preview,
  ledger and tests. The Phase 2 report itself says V22/V23 were uncommitted
  at its initial baseline. Phase 1 and 2 did not have separate PRs.
- Review fixes and additive V24 are in `72d943d`; the migration branch was
  merged through `e8a652d` into backend `main` at `90942b6`.
- Comparing the migration directory from pre-GAP-4 base `4445391` to current
  `origin/main` shows only **new V22, V23 and V24** files. V1-V21 were not
  edited. The merge tree has no source/migration diff from the integration
  branch.
- No evidence was found of a GAP 4 implementation stranded only on another
  branch or stash. Phase reports are present under `docs/leave/`.

## 3. Phase 0 architecture verification

No separate, authoritative GAP 4 Phase 0 audit/sign-off file was found under
`docs/leave/`. `docs/reporting/01-current-state-audit.md` is the distinct
reporting-domain audit, not a leave-accrual approval record. The Phase 1
implementation report records the leave design decisions and data-safety
constraints; Phase 2.1/2.2 record decisions still requiring approval.

Verified against current code and migrations:

- **Existing ledger remains the balance source:** V23 adds operation and
  source-lot provenance to `leave_balance_entries`; it does not add a
  parallel balance table. Balance queries continue to sum ledger entries.
- **Employment is separate from account access:** V22 employment intervals
  and lifecycle events are distinct from account activation/suspension.
  `EmployeeEmploymentService` opens/closes employment periods based on
  employee status, not login state.
- **Reactivation:** a new interval begins on the effective reactivation
  date; calculator input excludes inactive intervals. It does not back-credit
  inactive dates.
- **No inferred history:** V22 does not backfill employment intervals.
  Preview/automatic eligibility reports or blocks missing/ambiguous history.
- **UNPAID:** calculator and ledger reject paid accrual/ledger credits for
  `UNPAID`; V22/V23 constrain its versioned paid entitlement/operation rows.
- **Company-local dates:** company zone and injectable `Clock` are used at
  service boundaries; calculation accepts `LocalDate`; accrual/expiry
  effective instants use the company zone.
- **Holidays:** public calendar events remain in the existing holiday module;
  GAP 4 has not added floating-holiday entitlement or deducted public
  holidays from the leave ledger.
- **Existing employees:** V22 backfill defaults automatic allocation off.
  Accrual posting also blocks employees with missing hire/period history,
  untracked ledger entries or manual-adjustment history. There is no
  authorized reconciliation-apply workflow.

Undocumented or unapproved behavior still needing explicit business
acceptance includes FEFO lot ordering, cap clipping without deferred
entitlement, the expiry-day boundary, max-versus-sum probation/waiting
semantics, and no new waiting period on reactivation. See §10.

## 4. Requirement-by-requirement verification matrix

| # | Acceptance checkpoint | Status | Evidence and gap |
|---:|---|---|---|
| 1 | Phase 0 leave architecture and approved-rule record | PARTIALLY IMPLEMENTED | Decisions are captured in [`PHASE_1_IMPLEMENTATION_REPORT.md`](./PHASE_1_IMPLEMENTATION_REPORT.md) and later reports; a separate GAP 4 Phase 0 approval artifact was not located. |
| 2 | Versioned policy schema and effective-dated configuration | COMPLETE | V22 `leave_policy_versions` stores annual entitlement, frequency, credit method, proration, year boundary, eligibility, rounding, maximum, carry-forward and negative-balance fields. |
| 3 | Authorized lifecycle/API for versioned policies and allocation gate | PARTIALLY IMPLEMENTED | `LeavePolicyVersion` has lifecycle methods, but `LeaveController` still exposes legacy `/policies`; no versioned-policy controller/service or enablement workflow was found. |
| 4 | Employment history, deactivation/reactivation, correction audit | COMPLETE | `EmployeeEmploymentService` and V22 periods/events; employee create/update/status flows call it. |
| 5 | No inference/backfill of historic employment intervals | COMPLETE | V22 leaves periods/events empty for existing employees; missing history blocks/flags preview and automatic post. |
| 6 | Company-local calendar year, custom year, leap year and accrual periods | COMPLETE | `LeavePolicyCalendar`; `CompanyTimeZoneResolver`; actual year day counts and clamped custom boundaries. |
| 7 | BigDecimal upfront/periodic monthly, quarterly, annual proration | COMPLETE | `LeaveEntitlementCalculator.calculate`; cumulative rounded entitlement less previously earned; tests cover full/midyear/last-day/leap/custom/periodic rounding. |
| 8 | Future joining, waiting/probation and employment intervals | PARTIALLY IMPLEMENTED | Calculator handles future/inactive intervals and current max(waiting, probation) rule; rule is unapproved and not every combination is covered by tests. |
| 9 | Policy-version transitions without duplicate credits | PARTIALLY IMPLEMENTED | Non-overlap DB constraint, version-specific idempotency and preview splitting exist; year-rule changes require reconciliation and no allocation workflow applies it. |
| 10 | Maximum-balance enforcement and excess-entitlement semantics | PARTIALLY IMPLEMENTED | Caps are enforced; clipped amounts are not queued. Forfeit-versus-defer remains unapproved. |
| 11 | Immutable ledger provenance for operations and lot applications | COMPLETE | V23 operation and allocation tables, constraints/triggers; V24 adds immutable source-lot retirement records. |
| 12 | Transactional idempotency and same-employee concurrency | COMPLETE | Employee row lock + unique tenant/employee/type/idempotency key; PostgreSQL concurrency/retry tests. No scheduler-claim protocol exists yet. |
| 13 | Carry-forward, source lots, expiry and recovery | PARTIALLY IMPLEMENTED | Ledger methods and provenance exist; legacy rows cannot be mapped, direct restoration reversal is unsupported, expiry is not scheduled, and rules remain unapproved. |
| 14 | Read-only employee/company previews and reconciliation dry run | COMPLETE | `LeaveEntitlementPreviewService` uses read-only transactions; test verifies no ledger/history writes. Company preview is paged (max 100). |
| 15 | Authorized historical reconciliation apply/approval | PARTIALLY IMPLEMENTED | Read-only assessment exists; no role-checked apply endpoint, approval workflow or production reconciliation. |
| 16 | UNPAID never credited as paid leave | COMPLETE | Calculator status `UNPAID_EXCLUDED`; ledger rejects UNPAID; migration constraints enforce zero paid entitlement. |
| 17 | Employee creation records employment eligibility | COMPLETE | `EmployeeService.create` and `EmployeeEmploymentService.registerHire` run transactionally. |
| 18 | Bulk-imported employees record hire/eligibility | COMPLETE | `EmployeeImportService.createEmployees` saves employees then calls `registerHire` in the import transaction. |
| 19 | Recurring/new-year accrual scheduler and missed-period recovery | PARTIALLY IMPLEMENTED | V26 due-period scheduler and chronological lookback exist; due-period discovery is exercised through DRY_RUN at scale. Execute-path missed-period catch-up after ledger interruption is not independently accepted. |
| 20 | Distributed job claiming, bounded tenant batches, failure isolation and metrics | PARTIALLY IMPLEMENTED | V26 tenant claims, bounded employee paging, retry state, metrics, and atomic claim/update/returning exist. Separate JVM tests cover claim races and claim recovery, not ledger-write recovery, stale ledger writes, connection interruption, or full lifecycle races. |
| 21 | Due expiry/carry-forward worker before balance use | PARTIALLY IMPLEMENTED | V27/V28 provenance/lifecycle services and scheduler orchestration exist. FEFO/expiry/release foundations are covered by PostgreSQL tests, but independent-process carry/expiry/deferred-release races and execute-path downtime recovery remain unverified. |
| 22 | Holiday calendar assignment and employee eligibility integration | MISSING | V19 calendar/assignment module exists; no GAP 4 service reads assignments to allocate holidays or determine leave entitlement. |
| 23 | Optional/floating holiday entitlement and prorating | MISSING | No floating-holiday entitlement/transaction model or allocation logic found. |
| 24 | Public holiday/weekend/attendance/reporting interaction | PARTIALLY IMPLEMENTED | Existing leave requests continue inclusive calendar-day counting (including weekends/holidays); no new holiday-aware working-day behavior was introduced. |
| 25 | Admin/HR versioned policy, previews, accrual history, failures and reconciliation UI | PARTIALLY IMPLEMENTED | UI has legacy `LeavePolicyPanel` and manual balance-ledger panel; no V22 policy API, accrual preview/history, failed-job or reconciliation UI. |
| 26 | Employee credited/used/available/expiry/next-accrual/holiday UI | PARTIALLY IMPLEMENTED | Existing balance cards and ledger are present; no expected accrual, expiry, entitlement provenance or applicable-calendar view. |
| 27 | Additive migrations preserve existing policy/ledger; historical migrations unchanged | COMPLETE | V22-V24 additive; V21-to-current migration regression preserves a manual ledger entry and legacy policy row. No V1-V21 file changed. |
| 28 | Boot 4 migration preserves schema/API/security behavior | COMPLETE | Boot 4.2.1 merged; full backend build/test, migration/schema validation and production image succeeded. |
| 29 | PostgreSQL 15/17 CI compatibility | COMPLETE | Latest backend CI run #115 passed both `build-test (15)` and `build-test (17)` and asserted all configured integration suites ran. |
| 30 | Full requested edge-case test matrix | PARTIALLY IMPLEMENTED | Prior Phase 3 baseline reported 365 tests on PostgreSQL 15/17; Phase 3.3 adds separate-JVM claim/recovery and 1k/10k DRY_RUN workload tests. Ledger transaction interruption, uncertain commit retry, cross-process lifecycle races and execute-path load remain untested. |
| 31 | Dependency scan scopes/gate/current vulnerability status | COMPLETE | Current build scans production and test runtime, includes test groups, keeps CVSS 7.0 gate; latest CI JSON has 176 dependencies, zero vulnerability matches. |
| 32 | OpenAPI/Swagger documentation matches current backend packaging | REGRESSION DETECTED | Backend uses `springdoc-openapi-starter-webmvc-api:3.3.0`, not the UI starter; merged frontend docs now claim interactive UI is packaged. |
| 33 | Existing production balance review and authorized rollout rehearsal | MISSING | No production data was accessed (correctly); no read-only production-compatible reconciliation rehearsal or approval exists. |
| 34 | Operational job history, failure visibility and manual recovery | MISSING | No scheduler, failed-job API/UI, operational metrics or authorized reconciliation surface exists. |

### Score calculation

| Status | Count | Points |
|---|---:|---:|
| COMPLETE | 15 | 15 |
| PARTIALLY IMPLEMENTED | 14 | 7 |
| MISSING | 4 | 0 |
| REGRESSION DETECTED | 1 | 0 |
| **Total** | **34** | **22 / 34 = 64.7%** |

## 5. Phase 1 policy and migration audit

### Migration inventory

The backend has migrations V1-V24 in order. GAP 4 additions are:

- **V22** — `leave_policy_versions`, `leave_policy_version_departments`,
  `employee_employment_periods` and immutable
  `employee_employment_history`. The policy-version exclusion constraint
  prevents overlapping company/leave-type effective ranges; employment
  intervals use `[effective_from, effective_to)` and exclude overlaps.
- **V23** — immutable `leave_balance_operations` and
  `leave_balance_entry_allocations`, idempotency uniqueness, tenant-scoped
  foreign keys, ledger metadata and signed/type/provenance constraints.
- **V24** — immutable source-lot retirement metadata, SQL NULL-safe lifecycle
  history validation, and a narrowly guarded policy lifecycle transition.

V22 backfills version-1 policy snapshots from legacy policy rows, defaults
automatic allocation to false, zeroes UNPAID paid entitlement and does not
infer employee employment history. `MigrationTenantIntegrityTest` upgrades
a populated V21 schema to V24 and verifies the manually credited ledger row
and legacy policy remain unchanged. No production-compatible deployed schema
was inspected, so only fixture-based upgrade compatibility is established.

### Policy model and service wiring

The model supports CASUAL, SICK, EARNED and UNPAID; annual/monthly/quarterly
frequency; upfront/periodic credit; calendar/custom years; inclusive policy
effective dates; joining rules; probation/waiting; rounding; maximum balance;
carry-forward and negative-balance settings; and department eligibility.
Database constraints protect tenant identity and immutable policy history.

**Gap:** these are not yet a configured policy workflow. The existing
`LeaveController` and frontend policy panel still read/write legacy
`leave_policies`. `LeavePolicyVersionRepository` is used by preview/ledger
services, but no version creation/closure/eligibility-finalization API was
found. `enableAutomaticAllocation()` only permits a finalized, active
department-scoped policy, and no authorized application service invokes it.
This keeps allocation gated but leaves no complete controlled enablement
path.

## 6. Phase 2 calculator, ledger and reconciliation audit

### Implemented and verified

- `LeaveEntitlementCalculator` is independent of controllers/scheduler and
  uses `BigDecimal`. It handles inclusive policy dates, actual leap-year
  denominators, custom year boundaries, annual/quarterly/monthly periods,
  upfront/periodic credit, joining rules, waiting/probation, future starts,
  multiple employment intervals and `UNPAID` exclusion.
- Periodic credit is based on rounded cumulative entitlement less
  `previouslyEarnedDays`, not available balance. Leave consumption therefore
  cannot cause an additional earned credit.
- `LeaveEntitlementPreviewService` calculates as-of balances/entitlements,
  compares historical credits and offers paged company preview and dry run.
  These methods are `@Transactional(readOnly = true)`.
- Ledger operations retain employee/company/leave type, policy version/year,
  period, idempotency key, actor/reason, requested/posted/earned delta and
  related entry. A row lock and unique idempotency key protect concurrent
  posting/retries; writes and lot applications are transactional.
- `LeaveAccrualLedgerService.postAutomaticAccrual` checks policy activation,
  eligibility finalization, automatic-allocation enablement, policy identity,
  employee status, hire/period history and untracked/manual history before
  posting.
- Carry-forward/expiry and restoration/debt-offset provenance are represented
  for tracked lots; the balance query excludes expired unconsumed tracked
  carry-forward before the explicit expiry transaction.

### Limitations and correctness boundaries

- `postAutomaticAccrual` is **not called by a worker**. Correct transaction
  code does not satisfy scheduler recovery, multi-replica job claiming,
  tenant failure isolation or operations visibility.
- The legacy `leave_policies` API does not populate new policy versions.
  No API currently exposes `previewEmployee`, `previewCompany` or
  `dryRunReconciliation`.
- Legacy V1-V21 ledger entries have no source-lot provenance and are not
  backfilled. The service blocks automated lot operations for ambiguous
  history; the dry run reports it, but there is no approved apply path.
- Maximum-balance overflow is clipped and not deferred. Carry-forward
  consumption order currently follows earliest expiry then effective time/ID
  (FEFO-like); neither choice is evidenced as business-approved.
- Expiry is idempotent at the ledger service, but no due-expiry worker exists.
  Restoration reversals and certain untracked historical operations remain
  unsupported.
- Policy-year rule changes and decreases that would imply negative
  adjustments require reconciliation; no automatic clawback occurs.
- Read-only preview is functional but company preview maps a page through
  individual employee previews; query/performance targets have not been
  validated at production tenant scale.

### Test evidence and untested cases

Current test references:

- [`LeaveEntitlementCalculatorTest`](../../src/test/java/com/workmark/leave/service/LeaveEntitlementCalculatorTest.java) —
  full/midyear/last-day/leap-year, future hire, periods, custom year,
  cumulative rounding, policy-version split, reactivation, waiting/probation,
  maximum, prior manual balance, UNPAID, missing/overlapping history and
  no-proration first-period regression.
- [`LeaveEntitlementPreviewServiceTest`](../../src/test/java/com/workmark/leave/service/LeaveEntitlementPreviewServiceTest.java) —
  read-only calculation without ledger/history writes.
- [`LeaveLedgerConcurrencyIntegrationTest`](../../src/test/java/com/workmark/leave/service/LeaveLedgerConcurrencyIntegrationTest.java) —
  PostgreSQL concurrent consumption/restoration, retries, carry-forward,
  expiry, reversals, stale accrual reconciliation, historical preview and
  manual-balance protection.
- [`MigrationTenantIntegrityTest`](../../src/test/java/com/workmark/database/MigrationTenantIntegrityTest.java) —
  fresh and V21-to-V24 migration, tenant constraints and preservation.
- [`EmployeeImportIntegrationTest`](../../src/test/java/com/workmark/employee/importing/EmployeeImportIntegrationTest.java) —
  import path and employment registration.

The full suite and PostgreSQL CI pass, but the original mandatory matrix is
not exhaustive. Dedicated acceptance coverage should still be added for
cross-tenant scheduler batch failure, downtime reconciliation, all company
time-zone boundaries, policy changes plus reactivation in one period,
joining-date retroactive correction approval, zero/maximum-cap transitions,
legacy consumed balances and actual holiday eligibility.

## 7. Framework migration regression and GAP 2/3 integration

### Framework and schema

`build.gradle.kts` targets Spring Boot **4.2.1**, Java **21**, Gradle wrapper
**8.14.3**. The migration report records Spring Framework 7.1.1, Spring
Security 7.2.1, Spring Data JPA 4.2.1, Hibernate 7.4.18.Final, Jackson 3.1.9,
Flyway 12.11.0 and Tomcat 11.0.30. Current source uses Boot 4 starters,
Flyway PostgreSQL integration, and springdoc API-only. `ddl-auto: validate`
and `open-in-view: false` remain configured. The full suite, migration/schema
tests, `bootJar` and CI production image build pass on the merged tree.

No GAP 4 migration regression was found in the diff from the pre-migration
base: V1-V21 are unchanged; V22-V24 are additive. CI includes V21-to-V24
upgrade coverage. No live production database was tested.

### Employee onboarding/import (GAP 2/3)

- Normal employee creation persists the employee then calls
  `EmployeeEmploymentService.registerHire` in `EmployeeService.create`'
  transaction.
- Bulk import creates employees in dependency order, saves them, then
  registers a hire event/interval for each employee in the import transaction.
- Employee status changes write employment events and close/open periods;
  joining-date corrections require a reason and create an event. Account
  activation/suspension remains a separate auth concern.
- These hooks make onboarding/import eligible for a future processor, but
  neither flow calls leave allocation today. Employee account provisioning
  is not an accrual trigger.
- Existing attendance, leave and holiday flows remain separate. Leave request
  days continue to be computed inclusively by `LeaveService`; the holiday
  calendar is not consulted for accrual or floating leave.

Migration order is valid: V20 attendance status, V21 bulk import, V22 policy
and employment history, V23 ledger operation/provenance, V24 review hardening.

## 8. Security, dependencies and infrastructure

| Item | Current verified state |
|---|---|
| Java/framework | Java 21; Spring Boot 4.2.1; Gradle 8.14.3. |
| Dependency-Check | OWASP Dependency-Check 12.2.2 scans `productionRuntimeClasspath` and `testRuntimeClasspath`; `skipTestGroups = false`; `failBuildOnCVSS = 7.0F`; HTML/JSON reports. |
| Latest vulnerability result | Backend CI run #115, head `90942b6`: dependency-scan passed. Its uploaded JSON has 176 dependencies, zero vulnerability matches and zero unique CVEs. Log says `Found 0 vulnerabilities`; NVD API key was supplied by CI. Local scan also returned zero, but emitted the no-NVD-key warning, so CI is the stronger evidence. |
| Feed/suppression caveat | CI had no Sonatype OSS Index credentials, so OSS Index was disabled. No suppression file or suppression rule was found. A successful scan is evidence for its configured data sources/scopes, not an absolute supply-chain guarantee. |
| Historical scan comparison | Phase 2 baseline: 835 records/125 unique CVEs; Phase 2.1/2.2: 273 matches/28 unique; Boot 4 candidate: 5 test-only matches/3 CVEs; after Testcontainers removal: 0/0. Latest current CI remains 0/0. |
| Testcontainers | Removed from test runtime. Local integration uses `docker-compose.integration.yml` with PostgreSQL 17; CI uses PostgreSQL 15 and 17 service containers. Missing/unavailable DB setup fails tests rather than silently skipping. |
| Swagger/OpenAPI | Current backend declares `springdoc-openapi-starter-webmvc-api:3.3.0`, not `springdoc-openapi-starter-webmvc-ui`; API docs are disabled by default via `SWAGGER_ENABLED=false`, public docs default false via `SWAGGER_PUBLIC=false`. Interactive UI is not packaged in this current backend tree. |
| CI gates/build | Backend run #115 passed PostgreSQL 15 and 17 test jobs, integration-suite count checks, `bootJar`, production image build and Dependency-Check. Publish and Azure deploy jobs were skipped. Frontend CI run #42 passed after PR #12 merge. |

### Confirmed documentation regression

The merged frontend docs (PR #12) now say Swagger UI is packaged, based on a
review comment pointing to an older backend commit. The current backend
`build.gradle.kts` replaced the UI starter with the API-only starter. Thus the
merged assertions in `docs/BACKEND_API_INVENTORY.md`,
`docs/TENANT_SECURITY_MODEL.md`, `docs/BACKEND_FRONTEND_COVERAGE_MATRIX.md`
and `docs/AUTHENTICATION_FLOW.md` are stale/incorrect against current backend
`main`. This audit did not edit either repository; correct the contract docs
in a separately authorized follow-up.

## 9. Verification results

| Verification | Result |
|---|---|
| Local full backend suite | **Passed:** 345 tests, 43 suites, 0 failures, 0 errors, 0 skipped. |
| Local PostgreSQL | `scripts/test-postgres.ps1` passed with its isolated PostgreSQL 17 service; Compose removed its container/network/volume afterward. |
| Migration regressions | Passed in the suite, including populated V21-to-V24 upgrade and preservation of legacy policy/manual balance. |
| Proration/preview/ledger | Passed; focused tests listed in §6. |
| Hibernate schema validation | `ddl-auto: validate`; full PostgreSQL-backed test/build passed. |
| Production build | `bootJar` passed locally; GitHub CI production image build passed. |
| Dependency-Check local | Completed, 176 dependencies, 0 matches/unique CVEs; no local NVD key warning was resolved by this run. |
| Dependency-Check CI | Passed on `main` run #115 with NVD key configured; report artifact confirms 176 dependencies, 0 matches/unique CVEs. |
| PostgreSQL version matrix | GitHub CI run #115 passed `build-test (15)` and `build-test (17)`, plus the required integration-suite assertion step. |
| Whitespace | Local `git diff --check` passed before report creation; rerun after saving this report. CI whitespace step passed on merged `main`. |
| Production data/Azure/deploy | Not accessed or changed by this audit. |

Latest backend workflow: [CI run #115](https://github.com/rajneesh-sys/WorkMark/actions/runs/50512883650). Latest frontend workflow: [Frontend CI run #42](https://github.com/rajneesh-sys/Workmark-UI-proj/actions/runs/50513791239).

## 10. Outstanding business decisions and blockers

Items consolidated from Phase 2, Phase 2.1, Phase 2.2 and Phase 2.3 reports.
Recommendations below are not approvals and have not been applied to
production data.

| Decision / safeguard | Current behavior and options | Recommendation | Approval / readiness effect |
|---|---|---|---|
| Maximum-balance clipping | Current code clips excess entitlement and does not defer it. Alternatives: treat cap as forfeiture, or carry a tracked entitlement backlog for later credit. | Treat as forfeiture only if policy explicitly says so; otherwise define a backlog/expiry model. | **Explicit approval required; blocks accrual semantics.** |
| Carry-forward consumption order | Code consumes FEFO-like (earliest expiry, then oldest effective/ID). Alternatives include FIFO, newest-first or proportional depletion. | Approve FEFO and expose lot-level audit detail. | **Explicit approval required before production.** |
| Carry-forward expiry rule | Policy stores expiry months; zero means no configured expiry. Confirm whether expiry date is itself eligible and how custom/calendar dates anchor. | Document a precise company-local date rule; current balance behavior treats the expiry instant/date boundary as expired. | **Explicit approval required; blocks expiry acceptance.** |
| Due expiry during downtime | Balance query excludes expired tracked carry-forward, but ledger expiry transactions still require processing. Alternatives: catch up before every mutation or block mutations until reconciliation. | Add idempotent missed-expiry processing before balance mutations/accrual. | Operational design approval; **production blocker**, not a calculation-engine blocker. |
| Policy changes and entitlement decreases | Effective-date splitting exists; no silent clawback. Negative deltas require authorized adjustment. | Apply prospectively; never auto-claw back; route corrections through audited reconciliation. | Confirm business semantics; blocks ambiguous transition cases. |
| Policy-year boundary change within a year | Preview flags a policy-year-rule change for reconciliation. Alternatives: split a year, preserve prior boundary or reconcile manually. | Require explicit effective periods and audited reconciliation; do not infer. | Approval required for affected policies. |
| Probation/waiting and reactivation | Code uses `max(probation, waiting)` rather than sum, and does not restart the wait after reactivation. | Approve max-duration and no re-waiting unless a policy explicitly overrides it. | **Explicit approval required; blocks affected eligibility cases.** |
| Negative balances | Legacy/versioned policy permits a boolean; no general ceiling/two-person approval policy exists. Alternatives: prohibit, set a ceiling, or role-approved exception. | Default deny; any allowance needs a numeric limit, roles and immutable authorization. | **Approval required before production use where enabled.** |
| Existing manual credits and historical balances | Legacy entries are untracked and automatic posting blocks ambiguous/manual history. Options: verified source mapping, reviewed opening balance, or leave unchanged. | Preserve rows; assess read-only; apply only explicitly approved adjustment operations. | **Explicit reconciliation approval required before existing-employee allocation.** |
| Historical consumption/source-lot provenance | Legacy net balances cannot reveal which lots were consumed. Do not infer. | Require evidence-backed mapping or exclude ambiguous legacy amounts from lot operations. | Blocks legacy carry-forward/expiry/reconciliation. |
| Employment-history gaps/joining-date corrections | Missing intervals are not reconstructed; correction events do not rewrite old ledger entries. | Require verified HR evidence, authorized audit event and separate delta adjustment. | Approval needed per retrospective correction process; blocks affected employees only. |
| Policy overlap/idempotency transition | DB excludes overlapping versions; idempotency key incorporates version/year/period. Historical overlaps/year-rule changes still require explicit handling. | Reject ambiguous effective ranges; use audited reconciliation for retrospective changes. | Blocks ambiguous policy history, not basic worker scaffolding. |
| Reversal of restoration credits | Current model cannot safely represent restored credit as a new independent source lot. | Keep direct reversal blocked; use compensating audited adjustment until child-lot provenance exists. | Approval/decision required for this operation only. |
| Reconciliation authorization | Dry-run exists, but no role-checked apply endpoint, preview/approval lifecycle or two-person bulk flow. | Company Admin/HR authorization, immutable actor/reason, explicit approval, and two-person approval for bulk work. | **Production reconciliation blocker.** |
| Eligibility dimensions beyond department | Current employee model/policy version supports department, not location/job classification. | Restrict automatic eligibility to verified supported attributes until scope is extended. | Approval required if a tenant needs unsupported dimensions. |
| Initial/recurrent allocation enablement | V22 defaults off; no scheduler or authorized version-management path exists. | Require a rollout gate after reconciliation and tests; do not toggle DB state directly. | **Blocks all production allocation.** |

## 11. Phase 3 readiness decision

| Gate | Development | Merge | Production enablement |
|---|---|---|---|
| Policy model, calculator, ledger, schema | Foundation exists and is merged/tested. | No current blocker on backend `main`. | Necessary but not sufficient. |
| Business-rule approval | Several accrual/carry-forward/eligibility choices remain open. | Not a blocker for already-merged foundation; must be resolved before implementing affected semantics. | Blocker. |
| Scheduler/recovery/expiry | Not implemented. | Future PR must add and test this. | Blocker. |
| Existing employee reconciliation | Read-only dry run only. | Not a blocker for unrelated foundation code. | Blocker for existing cohorts. |
| Holiday assignment | Not implemented. | Future Phase 4. | Blocker for holiday allocation; leave accrual alone can be separately scoped only after approval. |
| Frontend integration | Legacy leave UI only. | Future Phase 5. | Blocker for HR operation/visibility and employee self-service requirements. |
| Security/DB gate | Current CI pass; 0 Dependency-Check matches in latest report. | No known current backend CI blocker. | Requires fresh scan/rehearsal at release time. |

**Phase 3 development: NO-GO for production-semantic implementation until
explicit approvals** for cap, carry-forward order/expiry, probation/
reactivation and negative-balance policy. Non-production scaffolding that
cannot credit balances could be separately approved, but the current reports
record a NO-GO and this audit does not authorize it.

**Merging:** PR #11 and PR #12 are already merged; latest backend main CI and
frontend CI passed. No current merge action is pending. Future Phase 3 code
must meet the existing PostgreSQL 15/17, schema, build, Dependency-Check and
review gates.

**Production enablement: NO-GO.** No scheduler, historical reconciliation
approval/application, due-expiry processor, holiday assignment, operational
failure surface, production data rehearsal or rollout approval exists.
No production data was accessed, so actual employee balance/history
eligibility cannot be certified.

## 12. Integration dependencies and roadmap

1. **Approve semantics:** decide the items in §10 and record the decisions in
   an authoritative GAP 4 policy document.
2. **Complete policy lifecycle:** add tenant-authorized version creation,
   closure, eligibility finalization, preview and explicit enablement;
   preserve legacy policy APIs or provide a controlled compatibility bridge.
3. **Reconciliation gate:** build a read-only cohort assessment, classify
   manual/untracked balances, provide authorized reviewed adjustments and
   persist per-company/employee reconciliation completion before allocation.
4. **Phase 3 worker:** design database-backed job/period idempotency and
   distributed claiming, bounded batches, missed-period recovery, tenant
   failure isolation, metrics/logging and retry visibility. Process due
   expiries before consuming/crediting balances.
5. **Phase 4 holidays:** resolve company/calendar/location/group eligibility,
   employment bounds, public vs optional rules and floating entitlement;
   retain public holidays as calendar events rather than paid-leave debits.
6. **Phase 5 frontend:** connect only to authorized backend APIs; add versioned
   policy setup, previews, history/failures/reconciliation and employee
   accrual/expiry/calendar views. Correct the current Swagger documentation
   mismatch in the frontend repo.
7. **Phase 6/7:** add remaining high-risk edge tests, test at tenant-scale,
   rehearse additive migrations against a production-compatible sanitized
   snapshot, obtain explicit reconciliation approval and produce a separate
   rollout/rollback plan. No production data or deployment is authorized by
   this report.

## 13. Phase tracking

| Phase | Status | Verified outcome / remaining |
|---|---|---|
| Phase 0 — Architecture audit | PARTIAL | Core decisions are reflected in Phase 1/2 reports; no distinct GAP 4 Phase 0 approval artifact was located. |
| Phase 1 — Policy model and migrations | COMPLETE (schema scope) | V22 additive version/employment model, tenant constraints, disabled backfill; no version-management API. |
| Phase 2 — Proration and ledger | COMPLETE (service scope, with limitations) | Calculator, previews, provenance, idempotency and tests; no scheduler or reconciliation apply. |
| Phase 2.1 — Security audit | COMPLETE / superseded findings | Audit and fixes documented; later Boot/transport work changed dependency status. |
| Phase 2.2 — Dependency remediation | COMPLETE | Test transport removed; latest CI Dependency-Check reports 0 findings. |
| Phase 2.3 — Framework upgrade feasibility | COMPLETE | Approved Boot 4.2.1 migration was implemented/merged. |
| Phase 2.4 — Spring Boot migration | COMPLETE | PR #11 merged; current backend main passes CI. |
| Phase 2.5 — Integration-test infrastructure remediation | COMPLETE | External PostgreSQL, local isolated Compose and CI Postgres 15/17. |
| Phase 3 — Automatic accrual scheduler | NOT STARTED | No worker; decision approval and reconciliation controls remain. |
| Phase 4 — Holiday eligibility and assignment | NOT STARTED | Existing V19 calendar module only; no GAP 4 entitlement integration. |
| Phase 5 — Frontend integration | PARTIAL | Existing leave UI exists; GAP 4 versioned accrual/reconciliation views absent; docs mismatch detected. |
| Phase 6 — Security, performance and regression testing | PARTIAL | Full suite, two-Postgres CI, migration validation and dependency scan pass; no production-scale perf or complete GAP 4 acceptance matrix. |
| Phase 7 — Production readiness and rollout | NOT STARTED | No data reconciliation, authorized rollout, production access or deployment. |

## 14. Corrective actions before Phase 3 approval

1. Record business approvals for §10; distinguish required policy choices
   from nonblocking technical limitations.
2. Resolve the merged frontend documentation mismatch against current
   backend `springdoc-openapi-starter-webmvc-api`.
3. Design/version policy APIs and a protected allocation-enable lifecycle;
   keep all existing policies disabled until reviewed reconciliation.
4. Specify and implement database-backed scheduling/recovery, expiry ordering,
   metrics and failed-job controls.
5. Define approved existing-employee reconciliation and source-lot treatment.
6. Implement holiday assignment/optional entitlement separately from public
   holiday calendar events.
7. Complete the missing tests and execute production-compatible migration/
   data rehearsal only after separate authorization.

## 15. Audit trace and non-actions

Key source/report evidence:

- [`PHASE_1_IMPLEMENTATION_REPORT.md`](./PHASE_1_IMPLEMENTATION_REPORT.md),
  [`PHASE_2_IMPLEMENTATION_REPORT.md`](./PHASE_2_IMPLEMENTATION_REPORT.md),
  [`PHASE_2_1_IMPLEMENTATION_REPORT.md`](./PHASE_2_1_IMPLEMENTATION_REPORT.md),
  [`PHASE_2_2_DEPENDENCY_REMEDIATION_REPORT.md`](./PHASE_2_2_DEPENDENCY_REMEDIATION_REPORT.md),
  [`PHASE_2_3_FRAMEWORK_UPGRADE_FEASIBILITY_REPORT.md`](./PHASE_2_3_FRAMEWORK_UPGRADE_FEASIBILITY_REPORT.md),
  [`SPRING_BOOT_4_2_1_MIGRATION_REPORT.md`](./SPRING_BOOT_4_2_1_MIGRATION_REPORT.md),
  [`PHASE_2_1_TEST_TRANSPORT_REMEDIATION_REPORT.md`](./PHASE_2_1_TEST_TRANSPORT_REMEDIATION_REPORT.md).
- Source: `src/main/java/com/workmark/leave/service/LeaveEntitlementCalculator.java`,
  `LeavePolicyCalendar.java`, `LeaveEntitlementPreviewService.java`,
  `LeaveAccrualLedgerService.java`, `EmployeeEmploymentService.java`,
  `EmployeeService.java`, `EmployeeImportService.java` and
  `LeaveController.java`.
- Migrations: `src/main/resources/db/migration/V22__versioned_leave_policy_and_employment_history.sql`,
  `V23__leave_entitlement_operations_and_provenance.sql`,
  `V24__harden_leave_policy_and_source_lot_history.sql`.
- Tests: `LeaveEntitlementCalculatorTest`, `LeaveEntitlementPreviewServiceTest`,
  `LeaveLedgerConcurrencyIntegrationTest`, `MigrationTenantIntegrityTest`,
  `EmployeeImportIntegrationTest` and the full 43-suite run.

This audit did not modify application source, migrations, dependency gates or
branches; did not apply stashes; did not access production/Azure; did not
enable automatic allocation; and did not merge or deploy. Only this report
was created.
