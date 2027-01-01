# GAP 4 Phase 2.6 - Corrective Action Plan

## Latest implementation status

This status supersedes the planning baseline and recommendations below;
the original plan is retained as a traceable record of the approved scope.

- **Approved decisions:** D01–D12 are recorded as approved, with the
  implementation safeguards, in `PHASE_2_6_BUSINESS_DECISIONS.md`.
- **Implemented plan items:** G01 versioned-policy lifecycle controls, G02
  employee/type eligibility and reconciliation-review gates, G13 Swagger
  documentation correction, and G18 consolidated decision record.
- **Original 18-gap inventory:** G01, G02, G13, and G18 are closed. The
  remaining 14 gaps (G03–G12 and G14–G17) are still open; G04–G06 now have
  substantial Phase 3 implementation, but are not marked closed until the
  remaining recovery, concurrency, and acceptance evidence is complete.
- **Phase 3 development prerequisites:** 0 outstanding. Recommendation is
  GO to begin Phase 3 development only in disabled/dry-run mode after
  separate authorization. The accrual worker itself is not implemented.
- **Production enablement packages:** 5 remain for a full historical-cohort
  rollout: G03 reconciliation apply, G04 worker and catch-up, G05 distributed
  coordination/operations, G06 carry-forward/expiry orchestration, and G17
  authorized migration/data rehearsal. G03 may be avoided only for a
  restricted verified-new-hire-only pilot that excludes historical cohorts.
- **Phase 3.3 evidence update:** isolated PostgreSQL 17.12 tests passed for
  separate-JVM tenant claim races with two/three replicas, pre-commit claim
  rollback, committed claim takeover, and stale renewal rejection. Independent
  application JVMs also evaluated 1,000 and 10,000 synthetic employees in
  DRY_RUN with zero ledger changes. Ledger-transaction interruption, uncertain
  commit retry, stale ledger writes, independent lifecycle races, and
  execute-path workload remain unverified; Phase 3 acceptance is NO-GO.
- **18-gap status:** closed = 4 (G01, G02, G13, G18); implementation/acceptance
  open = 14 (G03–G12, G14–G17). Deferred Phase 4/5 packages are not counted as
  completed Phase 3 work.
- **Revised GAP 4 criteria score:** 64.7% (17 complete, 10 partial, 7 missing,
  0 regressions of 34); the original planning baseline was 60.3%.
- **Automatic allocation remains disabled.** The V25 database guard is
  fail-closed. No scheduler, reconciliation-apply workflow, production-data
  access, merge, or deployment is included.

Implementation details and verification are in
[`PHASE_2_6_IMPLEMENTATION_REPORT.md`](./PHASE_2_6_IMPLEMENTATION_REPORT.md).

**Status of sections below:** Historical plan baseline; do not treat their
pre-implementation statuses, estimates, or counts as current.
**Goal:** Close the minimum policy and control prerequisites for safe Phase 3
development without repeating completed dependency remediation or framework
migration work.

## 1. Executive conclusion

The complete Phase 1 and Phase 2 implementation is preserved in backend
`main`. The current merged tree contains V22-V24, the versioned policy and
employment-history model, the BigDecimal calculator, immutable ledger
provenance, read-only previews, reconciliation dry-run, lifecycle hooks, and
their tests. No missing Phase 1/2 commit, migration, or source file was found.
The Boot 4 migration did not revert this code.

This is not equivalent to completion of all GAP 4 requirements. The following
remain incomplete: versioned-policy lifecycle/authorization, an explicit
existing-employee reconciliation gate, recurring accrual and recovery
processing, expiry/carry-forward orchestration, holiday assignment, and
accrual-specific UI/operations. Employee creation and bulk import record
employment history but do not allocate leave. Existing policies are still
managed through the legacy API.

**Phase 2.6 should close rule approvals and minimal policy/enrollment gates.
It should not implement the Phase 3 scheduler.** Production reconciliation
apply and production data rehearsal remain separate release gates.

## 2. Preserved security and framework baseline

Do not repeat or undo completed remediation absent new evidence of regression.
The latest readiness audit verified:

- Spring Boot 4.2.1 and Java 21.
- OWASP Dependency-Check 12.2.2 reports 176 dependencies and zero
  vulnerability matches in the scanned production and test runtime scopes.
- `failBuildOnCVSS = 7.0F`, `skipTestGroups = false`, and both
  `productionRuntimeClasspath` and `testRuntimeClasspath` remain scanned.
- Testcontainers is removed. Real PostgreSQL integration tests use isolated
  PostgreSQL 17 locally and PostgreSQL 15/17 GitHub Actions services.
- Latest merged backend CI passed both PostgreSQL jobs, migration/schema
  checks, `bootJar`, production image build and Dependency-Check.

No dependency scan or framework migration was rerun for this planning task.
Future code changes must pass the normal, unchanged CI gates; do not lower
the threshold, omit scopes, add blanket suppressions, or restore Swagger UI.

## 3. Phase 1/2 preservation and remaining logic

| Area | Conclusion |
|---|---|
| Branch integration | Backend feature commit `1f6bf20`, review fixes `72d943d`, and migration branch tree are ancestors/equal to merged backend `main` (`90942b6` in the latest audit). No missing Phase 1/2 implementation was found only in a local branch or stash. |
| Phase 1 | V22 is additive. Backfilled policy versions are allocation-disabled; no historic employment intervals are inferred. V21-to-V24 migration tests preserve legacy policy and ledger rows. |
| Phase 2 | Calculator, calendar, preview, accrual ledger service, operation/source-lot provenance, employee lifecycle integration and tests are present. V23 adds provenance/idempotency and V24 review hardening. |
| Incomplete logic | There is no recurring worker, job claim/recovery loop, due-expiry runner, reconciliation-apply workflow, versioned-policy management API, floating-holiday entitlement, or GAP 4 frontend. |
| Framework regression | No Phase 1/2 source or migration regression was identified from Boot 4.2.1. The Swagger UI removal is intentional; the merged frontend docs that still claim UI packaging are a documentation regression, not a restored dependency. |
| GAP 2/3 integration | Normal employee creation and bulk import call `EmployeeEmploymentService.registerHire`; status changes write employment events/periods. These are future eligibility inputs, not allocation triggers. Account/company lifecycle remains separate. |
| Migration compatibility | V1-V21 remain unchanged; V22-V24 are additive. The populated V21-to-V24 regression fixture passed. Production schema/data was not accessed. |

Primary evidence:

- `docs/leave/PHASE_1_IMPLEMENTATION_REPORT.md`,
  `docs/leave/PHASE_2_IMPLEMENTATION_REPORT.md`,
  `docs/leave/PHASE_2_1_IMPLEMENTATION_REPORT.md`,
  `docs/leave/PHASE_2_2_DEPENDENCY_REMEDIATION_REPORT.md`,
  `docs/leave/PHASE_2_3_FRAMEWORK_UPGRADE_FEASIBILITY_REPORT.md`,
  `docs/leave/SPRING_BOOT_4_2_1_MIGRATION_REPORT.md`,
  `docs/leave/PHASE_2_1_TEST_TRANSPORT_REMEDIATION_REPORT.md`.
- `src/main/resources/db/migration/V22__versioned_leave_policy_and_employment_history.sql`,
  `V23__leave_entitlement_operations_and_provenance.sql`,
  `V24__harden_leave_policy_and_source_lot_history.sql`.
- `src/main/java/com/workmark/leave/service/LeaveEntitlementCalculator.java`,
  `LeavePolicyCalendar.java`, `LeaveEntitlementPreviewService.java`,
  `LeaveAccrualLedgerService.java`, `LeaveLedgerService.java`,
  `LeaveController.java`, `LeavePolicyVersion.java`,
  `src/main/java/com/workmark/employee/service/EmployeeEmploymentService.java`,
  `EmployeeService.java`, and
  `src/main/java/com/workmark/employee/importing/EmployeeImportService.java`.
- `LeaveEntitlementCalculatorTest`, `LeaveEntitlementPreviewServiceTest`,
  `LeaveLedgerConcurrencyIntegrationTest`, `MigrationTenantIntegrityTest`,
  and `EmployeeImportIntegrationTest`.

## 4. Consolidated gap inventory

Severity describes business/operational risk, not CVSS. Effort is an
engineering estimate in person-days, excluding approval wait, production
access approval, and separate Phase 4/5 delivery. Related matrix checkpoints
from the current readiness report are noted for traceability.

### G01 - Versioned policy lifecycle and enablement path

- **Severity/classification:** High. Phase 3 development precondition and
  production enablement blocker.
- **Affected components:** `LeavePolicyVersion.java`;
  `LeavePolicyVersionRepository.java`; `LeaveController.java`;
  `LeaveLedgerService.java`; frontend `LeavePolicyPanel.tsx`.
- **Evidence:** Entity lifecycle methods exist, but `/api/v1/leaves/policies`
  and its UI still operate on legacy `LeavePolicy`. No V22 version creation,
  closure, department-finalization, or allocation-enable service/API was
  found. `enableAutomaticAllocation()` only permits department scope and has
  no application call path.
- **Missing:** Authorized lifecycle operations and a controlled route from
  approved version configuration to an enabled version. All-employee policy
  versions need a valid, gated enablement path too.
- **Corrective action:** Add a tenant-scoped version lifecycle service and
  role-checked API, preserving legacy endpoints. Finalize eligibility
  immutably, reject effective-date overlap, and require explicit
  reconciliation/enrollment gates before enabling any existing cohort.
- **DB/API:** V22 tables appear sufficient for policy lifecycle. Add a
  migration only if the selected audit/approval state is not representable;
  never edit V22-V24. Add version CRUD/close/finalize/enable API operations.
- **Tests:** Authenticated HR/Admin allowed; manager/employee/other-tenant
  denied; invalid transitions rejected; all-employee and department-scoped
  versions; overlap and concurrent enable attempts; all migrated versions
  remain disabled.
- **Dependencies:** Approve D03-D05 and D12; G02.
- **Effort:** 5-8 days.
- **Phase 2.6:** Mandatory design/control prerequisite. Frontend authoring is
  deferred to Phase 5.

### G02 - Explicit existing-employee enrollment/reconciliation gate

- **Severity/classification:** Critical. Hard Phase 3 safety prerequisite
  and production enablement blocker.
- **Affected components:** `V22`, `LeaveAccrualLedgerService.java`
  (`validateNewEmployeeAutomaticEligibility`), `EmployeeEmploymentService`,
  `EmployeeImportService`, `LeaveEntitlementPreviewService`.
- **Evidence:** V22 defaults migrated policy versions off and leaves existing
  employment history empty. Automatic posting requires ACTIVE status, a
  HIRED event and an interval and blocks untracked/manual ledger rows. These
  are useful safeguards, but there is no persisted status recording that an
  existing employee/leave type was explicitly assessed and approved for
  automatic allocation.
- **Missing:** A durable, tenant-scoped status gate that distinguishes a
  genuine newly hired employee from a historic employee/import row and
  records explicit reconciliation completion. Existing records must stay
  ineligible even if someone later adds a hire interval without reconciling
  balances.
- **Corrective action:** Introduce an explicit `PENDING / APPROVED / EXCLUDED`
  employee/leave-type (or finer policy-period) enrollment state, with
  immutable reviewer, reason, timestamp and approved-through period. Add a
  final `RECONCILED` state: a no-adjustment review may enter it with evidence;
  a non-zero adjustment remains blocked until G03 applies it transactionally.
  Set existing employees to PENDING by default. Mark new hires eligible only
  from a verified hire event, and route historical-date imports to PENDING.
  The worker must accept only `RECONCILED` historical records (or a verified
  post-cutover new-hire path), never `APPROVED`/`PENDING` alone.
- **DB/API:** Likely additive V25 reconciliation/enrollment table with
  composite tenant FKs and unique employee/type/policy scope. Add a
  role-checked status/approval API. No old rows are rewritten.
- **Tests:** Migrated employees default pending; history insertion alone does
  not approve; historical-date bulk import stays pending; genuine new hire
  passes only with active finalized policy; unauthorized/cross-tenant
  approval fails; concurrent retries are idempotent; no ledger writes before
  approval.
- **Dependencies:** D06/D07 and G01.
- **Effort:** 6-10 days.
- **Phase 2.6:** Mandatory before connecting any worker write path. This is a
  gate, not permission to reconcile production data.

### G03 - Authorized historical reconciliation apply workflow

- **Severity/classification:** High. Production enablement blocker; not
  needed for scheduler dry-run development.
- **Affected components:** `LeaveEntitlementPreviewService.java`
  (`dryRunReconciliation`), `LeaveAccrualLedgerService.java`
  (`postPolicyAdjustment`, `postManualTransaction`), `LeaveController.java`
  (`POST /balances/transactions`), `LeaveBalanceOperation.java`.
- **Evidence:** Read-only comparison exists. The generic HR/Admin balance
  transaction route can post reasoned manual/policy/eligibility adjustments;
  the ledger service has transactional operation support. There is no
  reconciliation case lifecycle that binds a dry-run snapshot to reviewed
  application, no bulk two-person approval, and no completion state linked
  to G02.
- **Missing:** Safe preview-to-apply workflow with immutable approval, stale
  preview detection, unique reconciliation operation identity and a link
  from applied ledger transactions to the approved case.
- **Corrective action:** Create a reconciliation case from a read-only
  assessment; require reviewer approval (two-person for company-wide bulk);
  revalidate current balance/version under employee lock at apply; post only
  ledger compensation entries with reason/source metadata; mark state only
  in the same transaction. Keep legacy transactions and leave requests.
- **DB/API:** Add case/approval records if current operation metadata cannot
  express approval and source assessment. Add preview, approve, apply and
  status endpoints; retain existing single-entry endpoint.
- **Tests:** No mutation on preview; stale preview conflicts; same case
  cannot double-apply under concurrent requests; rollback leaves no partial
  ledger/state; actor/reason/version/period are recorded; cross-tenant
  isolation; ambiguous history remains blocked.
- **Dependencies:** D06-D07; G02.
- **Effort:** 7-12 days.
- **Phase 2.6:** Production-only path; plan now, implement before production
  enablement. Do not access production data in Phase 2.6.

### G04 - Recurring accrual period worker and missed-period recovery

- **Severity/classification:** Critical. Phase 3 delivery scope; blocks
  completion of Phase 3, not safe dry-run development.
- **Affected components:** `LeaveAccrualLedgerService.java`
  (`postAutomaticAccrual`), `LeavePolicyCalendar.java`,
  `LeaveEntitlementCalculator.java`; existing scheduled-worker conventions
  in auth/import packages.
- **Evidence:** Period calculation and idempotent per-operation posting exist;
  no leave scheduler/worker invokes them.
- **Missing:** Due-period discovery, per-company local date cutoffs,
  chronological catch-up and recovery after downtime.
- **Corrective action:** Implement a bounded worker that enumerates active
  finalized enabled policies and eligible employees; process each due period
  chronologically; compute cumulative earned target minus persisted
  entitlement; isolate unresolved employees instead of silently crediting
  or skipping them.
- **DB/API:** Reuse the per-period unique ledger operation key. Add durable
  job/tenant checkpoint state only if needed for resume/failure visibility;
  any new schema must be additive. No automatic enablement by migration.
- **Tests:** monthly/quarterly/annual due periods; partial and future periods;
  downtime catch-up; duplicate runs; policy transition across periods;
  rollback; company time zones; no ineligible/inactive dates; source status
  remains off by default.
- **Dependencies:** D03-D05, D09-D10; G01-G02, G05.
- **Effort:** 8-13 days.

### G05 - Distributed worker claims, bounded tenant batches, and operations

- **Severity/classification:** High. Phase 3 delivery scope and production
  reliability requirement.
- **Affected components:** New leave worker/job service and migration if a
  durable claim/run table is selected; existing
  `LeaveAccrualLedgerService.java` and tenant/time-zone repositories.
- **Evidence:** Employee row locks and unique operation keys protect
  concurrent ledger operations; there is no leave-job claim, tenant progress,
  retry state, failure dashboard, metrics or job history.
- **Missing:** Multi-replica run coordination, bounded paging, tenant failure
  isolation, retry/restart state, structured operational events and
  actionable metrics.
- **Corrective action:** Use database-backed run/period idempotency and a
  short-lived claim/lease or equivalent supported database coordination.
  Keep employee transactions short; isolate failures per tenant/employee;
  do not rely on an in-memory lock or singleton scheduler.
- **DB/API:** Add append-only job run/attempt records and unique period keys
  if ledger operation rows alone cannot represent failed/no-op job attempts.
  Add Super Admin/authorized HR operational read endpoints; no direct SQL
  operations for recovery.
- **Tests:** Concurrent replica simulation with PostgreSQL; lease timeout and
  restart; duplicate run; bounded paging; one tenant failure does not stop
  others; retry does not duplicate ledger; metrics distinguish attempted,
  posted, skipped and failed.
- **Dependencies:** G04; D09-D10.
- **Effort:** 7-11 days.

### G06 - Carry-forward/expiry orchestration

- **Severity/classification:** High. Phase 3 year-boundary delivery scope;
  blocks carrying/expiring leave until D01/D02/D03 are approved.
- **Affected components:** `LeaveAccrualLedgerService.java`
  (`carryForward`, `expireCarryForward`), `LeaveBalanceEntryRepository.java`,
  `LeaveBalanceEntryAllocation`/`LeaveBalanceOperation`, `LeavePolicyCalendar`.
- **Evidence:** Transactional idempotent service operations and traced lot
  expiry exist. No worker calls them. The current service uses expiry-first
  lot order; an expired tracked lot is excluded from as-of balance before
  its explicit expiry ledger transaction posts.
- **Missing:** Scheduled new-year carry-forward and due-expiry processing,
  chronology/recovery, approved consumption ordering and date boundary.
- **Corrective action:** After D01-D03, run expiry before carry-forward and
  before the first balance mutation requiring due-expiry consistency; carry
  only eligible traced lots; never recarry a carried lot beyond its own
  expiry; process missed boundaries idempotently.
- **DB/API:** Existing provenance is sufficient for tracked lots; add job
  records only for recovery visibility. Do not synthesize source lots for
  legacy ledger entries.
- **Tests:** FEFO/FIFO chosen semantics; exact expiry midnight in several
  zones; partially consumed lot; restoration after expiry; duplicate/year
  boundary retry; zero expiry; policy transition; downtime and rollback.
- **Dependencies:** D01-D03, D05, D09; G04-G05, G07.
- **Effort:** 5-9 days.

### G07 - Public holiday calendar assignment and eligibility

- **Severity/classification:** Medium. Deferred Phase 4, not a Phase 3
  blocker.
- **Affected components:** Existing V19 holiday calendar entities/services
  and employee/department/location models; new holiday assignment service.
- **Evidence:** Calendar management exists, but no GAP 4 service evaluates
  assignment, employee group, employment start/end, or holiday date.
- **Missing:** Automatic applicable-calendar resolution and auditable
  employee assignment visibility.
- **Corrective action:** Implement Phase 4 resolver using tenant, assigned
  calendar, supported location/group, employment bounds and effective dates.
- **DB/API:** Reuse V19 assignment schema if adequate; add constraints/API
  only for unsupported scope. Public events remain calendar records, not
  paid leave transactions.
- **Tests:** company isolation; employee group/location matching; employment
  start/end bounds; mandatory vs optional calendar entries; timezone/date
  boundary.
- **Dependencies:** D10-D12; existing holiday module.
- **Effort:** 6-10 days.

### G08 - Optional/floating holiday entitlement

- **Severity/classification:** Medium. Deferred Phase 4; not a Phase 3
  blocker.
- **Affected components:** New holiday entitlement domain plus V19 calendar
  selection; potential employee API/UI.
- **Evidence:** No floating-holiday balance/provenance model exists.
- **Missing:** Policy quota, selection/debit limits, expiry and explicitly
  opted-in prorating.
- **Corrective action:** Implement only after D11. Keep separate from public
  holiday events and ordinary paid leave. If selected entitlement is a
  limited day balance, use auditable provenance and policy-year limits.
- **DB/API:** Add separate floating entitlement tables/operations if D11
  selects a ledger; do not place public holidays in `leave_balance_entries`.
- **Tests:** optional selection cap, duplicate selection, employment dates,
  explicit/disabled proration, expiry, tenant/calendar eligibility.
- **Dependencies:** D11; G07.
- **Effort:** 6-12 days depending on ledger choice.

### G09 - Holiday/weekend/attendance and leave-day interaction

- **Severity/classification:** Medium. Deferred Phase 4.
- **Affected components:** `LeaveService` leave-day calculation, V19 holiday
  calendar, attendance/reporting and leave tests.
- **Evidence:** Existing leave requests count inclusive calendar days and do
  not consult the holiday calendar; current behavior was preserved.
- **Missing:** An approved working-day/holiday counting rule and consistent
  reporting across leave, attendance and holiday calendars.
- **Corrective action:** Keep current behavior until Phase 4 design approval;
  then make day-count strategy explicit and update all affected reports in
  one controlled change.
- **DB/API:** No schema change unless policy needs a configurable day-count
  rule; preserve existing request snapshots.
- **Tests:** leave spans weekends/public holidays, half days, region-specific
  calendars, attendance reconciliation and historical request compatibility.
- **Dependencies:** D11; G07-G08.
- **Effort:** 4-8 days plus reporting verification.

### G10 - Admin/HR accrual workflow UI

- **Severity/classification:** Medium. Deferred Phase 5.
- **Affected components:** Frontend `LeavePolicyPanel.tsx`,
  `LeaveBalanceAdminPanel.tsx`, leave query/API types; corresponding
  versioned-policy and preview APIs.
- **Evidence:** Current policy panel edits legacy policies; balance panel
  posts manual ledger transactions. No V22 policy/version preview,
  reconciliation, job history, or failure views exist.
- **Missing:** Version setup, preview, approval/reconciliation, accrual
  history, job failures, and authorized recovery visibility.
- **Corrective action:** Build after backend contracts and access controls
  exist. Do not expose direct enablement or database toggles from the UI.
- **DB/API:** Frontend only after G01-G03/G05 APIs are stable.
- **Tests:** role-gated controls, error/retry states, tenant-scoped employee
  selection, accurate preview vs ledger, no mutation on preview.
- **Dependencies:** G01-G03, G05.
- **Effort:** 8-14 days.

### G11 - Employee accrual/expiry/holiday self-service

- **Severity/classification:** Medium. Deferred Phase 5.
- **Affected components:** Existing balance cards and leave ledger/history UI,
  new employee APIs for entitlement and applicable calendar.
- **Evidence:** Current UI shows balances/history, but not credited/used/
  available provenance, expiry lots, next accrual or applicable holiday
  calendar.
- **Missing:** Auditable entitlement and expiry information, next expected
  accrual when determinable, and applicable holiday view.
- **Corrective action:** Build from server-authoritative APIs after
  Phase 3/4 semantics are finalized.
- **DB/API:** Read-only employee-scoped endpoints; no browser-side entitlement
  calculations.
- **Tests:** employee sees own records only; zone-aware date display; expired
  lot distinction; hidden next date for disabled/ambiguous policy.
- **Dependencies:** G04-G09 and stable API contracts.
- **Effort:** 5-9 days.

### G12 - Incomplete GAP 4 acceptance-test breadth

- **Severity/classification:** Medium. Phase 6 acceptance work; individual
  regressions must accompany the feature that introduces them.
- **Affected components:** `LeaveEntitlementCalculatorTest`,
  `LeaveLedgerConcurrencyIntegrationTest`, `MigrationTenantIntegrityTest`,
  employee import tests, future worker/holiday tests.
- **Evidence:** 345 full-suite tests and PostgreSQL 15/17 CI passed, but the
  prior audit found no dedicated test for every original scenario (all
  timezone/status/history/holiday combinations, full worker downtime,
  tenant batch failure, production-scale cohort).
- **Missing:** Full acceptance matrix and worker/holiday concurrency/load
  coverage.
- **Corrective action:** Add focused tests with each Phase 2.6/3/4 change;
  maintain a traceability list and mark unsupported cases explicitly.
- **DB/API:** Tests only unless test fixtures expose schema mismatch.
- **Tests:** exact scenario coverage: timezone boundaries, historical-date
  imports, company suspension, multiple lifecycle cycles, cap transition,
  policy version rollover, retry/rollback, cross-tenant worker isolation,
  optional holidays and no writes on preview.
- **Dependencies:** Decisions and corresponding implementation.
- **Effort:** 5-10 days over feature phases.

### G13 - Swagger UI documentation regression

- **Severity/classification:** Low, documentation correctness/security
  hygiene; non-blocking technical correction.
- **Affected files:** Frontend repo:
  `docs/BACKEND_API_INVENTORY.md`, `docs/AUTHENTICATION_FLOW.md`,
  `docs/BACKEND_FRONTEND_COVERAGE_MATRIX.md`, `docs/TENANT_SECURITY_MODEL.md`.
  Backend evidence: `build.gradle.kts`, `SwaggerConfig.java`,
  `SecurityConfiguration.java`, `application.yml`,
  `application-dev.yml`, `application-prod.yml`.
- **Evidence:** Current backend uses `springdoc-openapi-starter-webmvc-api`,
  not the UI starter. The four frontend docs still claim `/swagger-ui.html`
  is packaged. `SWAGGER_ENABLED` defaults false; development explicitly
  enables API JSON. When API JSON is enabled, it is authenticated unless
  `SWAGGER_PUBLIC=true`; production defaults disabled and non-public.
- **Missing:** Accurate docs and practical safe API exploration
  instructions. No Postman collection or IntelliJ `.http` request file was
  found in the repository search.
- **Corrective action:** State that interactive Swagger UI was removed for
  security reasons and must not be restored; describe conditional
  `/v3/api-docs` availability and
  authentication/public settings. Recommend importing the authenticated
  OpenAPI JSON into Postman or using IntelliJ HTTP Client `.http` requests
  with local environment variables. Do not place credentials/tokens in
  checked-in examples. Verify the static `docs/integration/openapi.yaml`
  scope/freshness before presenting it as the complete contract.
- **DB/API:** Documentation only. Do not add a Swagger UI dependency.
- **Tests:** Link/path and doc search; validate no doc claims UI exists and
  no secret/example token is committed.
- **Dependencies:** None.
- **Effort:** 0.5-1.5 days.

### G14 - Unsupported eligibility dimensions

- **Severity/classification:** Low/conditional. Non-blocking technical debt
  if department-only is approved; otherwise production blocker for that
  tenant policy.
- **Affected components:** `LeavePolicyVersion`, V22 department eligibility,
  employee profile schema, policy lifecycle API.
- **Evidence:** Department membership is supported and immutable after
  finalization; location/job classification are absent and not inferred.
- **Missing:** Verified criteria for any policy requiring unsupported
  dimensions.
- **Corrective action:** Restrict Phase 3 to department/all-employee scope;
  reject unsupported filters. Extend employee attributes only with an
  authoritative source and owner.
- **DB/API:** No change for first release; additive fields/constraints only
  if D12 selects an extension.
- **Tests:** Reject unknown criteria; tenant-scoped finalized department
  membership; no inferred location/job filter.
- **Dependencies:** D12.
- **Effort:** 0 days if deferred; 4-8 days for a validated extension.

### G15 - Reversal of restoration-credit provenance

- **Severity/classification:** Low. Non-blocking technical limitation for
  direct reversal of a restoration credit.
- **Affected components:** `LeaveAccrualLedgerService.java`
  (`postReversal`), V23 source-lot allocations, V24 retirement metadata.
- **Evidence:** Direct restoration reversal is rejected because a restored
  amount cannot safely be attributed as an independent source lot.
- **Missing:** A child-lot model for a restoration and its later reversal.
- **Corrective action:** Keep direct reversal blocked; use an authorized,
  reasoned compensating adjustment. Design child-lot provenance only if
  business operations require direct reversal.
- **DB/API:** No Phase 2.6 migration; future additive child-lot reference if
  selected.
- **Tests:** Reversal remains rejected and leaves balance unchanged; any
  compensating adjustment records actor/reason and is idempotent.
- **Dependencies:** None for Phase 3.
- **Effort:** 0 days to retain current guard; 3-6 days if child lots are
  approved.

### G16 - Company-preview scale/performance validation

- **Severity/classification:** Low/medium. Non-blocking technical debt.
- **Affected components:** `LeaveEntitlementPreviewService.java`
  (`previewCompany`) and employee/policy repositories.
- **Evidence:** Company preview is paged (maximum page size 100) and invokes
  employee preview per row; production tenant-scale query targets were not
  measured.
- **Missing:** Query-count/latency baseline at realistic employee counts.
- **Corrective action:** Add query-count and bounded-load benchmarks after
  policy API is stable; optimize only measured hotspots.
- **DB/API:** No schema change unless query plan evidence requires one.
- **Tests:** Test bounded page size and tenant scoping; benchmark representative
  1k/10k employee data fixtures without writing ledger entries.
- **Dependencies:** G01.
- **Effort:** 2-4 days.

### G17 - Production-compatible migration and data rehearsal

- **Severity/classification:** High. Production enablement blocker only.
- **Affected components:** V22-V24 Flyway upgrade path, reconciliation dry run,
  release and operations procedures.
- **Evidence:** V21-to-V24 test fixture passes; no production-compatible
  deployed schema/data or sanitized production snapshot was accessed.
- **Missing:** A read-only upgrade/reconciliation rehearsal against an
  authorized representative schema and data volume.
- **Corrective action:** Before production enablement, rehearse additive
  migration, schema validation, dry-run classification, rollback/recovery
  plan and approval evidence in an authorized non-production environment.
- **DB/API:** No production access under this plan. No destructive migration;
  preserve V1-V24.
- **Tests:** Restore/sanitized schema migration, row-count/checksum
  preservation, constraint validation, ledger total comparison and
  reconciliation report review.
- **Dependencies:** G02-G03 and explicit authorization.
- **Effort:** 3-6 days plus environment scheduling.

### G18 - Standalone Phase 0 decision record

- **Severity/classification:** Low. Documentation traceability only; not a
  business-rule reopening or Phase 3 blocker.
- **Affected files:** `docs/leave/PHASE_1_IMPLEMENTATION_REPORT.md`,
  current readiness report, this decision record.
- **Evidence:** No separate Phase 0 audit/sign-off file was found; Phase 1
  report contains the approved decisions and prior Phase 1 approval is
  recorded in the conversation.
- **Missing:** A single durable pointer distinguishing approved rules from
  later unresolved rules.
- **Corrective action:** Treat the settled rules in
  `PHASE_2_6_BUSINESS_DECISIONS.md` as the consolidated decision record after
  approval; do not create a replacement history or amend old reports.
- **DB/API:** None.
- **Tests:** Link/reference validation only.
- **Dependencies:** User approval of this consolidated record.
- **Effort:** 0.5 day.

## 5. Phase 2.6 implementation plan (approved planning baseline)

The following work was proposed in the original plan. Its implementation
status is summarized at the beginning of this document and fully detailed in
the Phase 2.6 implementation report. The original estimates are retained for
traceability; no merge or deployment is included.

### Mandatory before a Phase 3 worker can be connected to an automatic-write
path

| Priority | Action | Acceptance criteria | Regression tests | Estimate |
|---:|---|---|---|---:|
| P0 | Approve the relevant decisions in `PHASE_2_6_BUSINESS_DECISIONS.md`; document accepted choices and explicitly deferred Phase 4 rules. | Decision IDs and accepted alternatives are recorded; no unresolved value is silently encoded. Existing approved date, employment, account-suspension, UNPAID and public-holiday rules remain unchanged. | Approval-record consistency review; policy example tests derived from each accepted decision. | Owner decision |
| P0 | Add tenant-authorized version lifecycle service/API (G01), retaining legacy leave-policy routes. Include all-employee and department scopes; no direct DB/manual flag enablement. | Create/close/finalize/activate/enable operations enforce immutable fields, non-overlap, role and tenant checks. Every migrated policy remains disabled. | API authorization matrix, concurrent enablement, overlap rejection, lifecycle invariant and legacy API regression tests. | 5-8 days |
| P0 | Add explicit employee/type reconciliation enrollment gate (G02), defaulting all migrated/historic employees to PENDING; identify true new hires separately from historical-date imports. | Worker-facing eligibility cannot be granted solely by adding employment history. Only a verified post-cutover hire or a RECONCILED historical record can pass. | Existing employee with no balance, manual balance, untracked rows, corrected hire, and historical-date bulk import all remain blocked until explicit state permits them; cross-tenant approval denied. | 6-10 days |
| P1 | Add authorization and stale-state guards for dry-run review state (G02); only a reviewed no-adjustment case may reach RECONCILED. A non-zero adjustment remains blocked until G03's separately gated apply workflow exists. | Preview is read-only. State transitions record actor/reason/time and are tenant-scoped; no review silently changes ledger or unlocks a non-zero reconciliation. | No preview writes, duplicate review conflict, stale assessment, rollback and status audit tests. | 3-5 days |
| P1 | Add focused regression tests for accepted Phase 2.6 rules and migration defaults (G12). | PostgreSQL integration test proves no allocation occurs without enabled policy plus explicit employee eligibility/reconciliation state. | Existing 345-test baseline plus new calculator, API, tenant, idempotency and migration coverage passes on supported DB matrix in CI. | 3-5 days |

**Phase 2.6 estimate:** approximately **17-28 engineering days**, excluding
business approval and the separately gated reconciliation-apply feature.
This estimate is not additive to all Phase 3/4/5 work.

### Production-only controls (not prerequisites to write a disabled worker)

1. Implement reconciliation apply (G03) with approval binding, same-
   transaction ledger writes, idempotency, stale balance detection, and
   company-wide two-person approval before any existing cohort is enabled.
2. Obtain explicit owner authorization for a sanitized/representative
   migration and data rehearsal (G17). Do not use production data as part of
   Phase 2.6.
3. Keep automatic allocation off until policy lifecycle, enrollment status,
   reconciliation result, review evidence and release approval all agree.

### Phase 3 delivery (not Phase 2.6 work)

After Phase 2.6 approvals/control changes are accepted, Phase 3 implements
G04-G06: periodic worker, bounded database-backed coordination, tenant
failure isolation, missed-period catch-up, carry-forward/expiry, metrics and
operator visibility. The worker must use existing immutable ledger APIs and
never infer employment or source-lot history. Keep it in dry-run or disabled
mode until explicit production approval.

### Optional / later-phase work

- **Phase 4:** G07-G09 holiday assignment, floating entitlement, and
  leave/attendance holiday interaction.
- **Phase 5:** G10-G11 admin and employee accrual workflows. Correct docs can
  be made independently and do not require new backend security scope.
- **Phase 6:** G12 full acceptance matrix, load/concurrency characterization,
  and regression tests as features land.
- **Non-blocking:** G13 Swagger/API documentation correction; G14 optional
  eligibility dimensions; G15 direct restoration reversal; G16 preview
  performance optimization; G18 decision-record traceability.

## 6. Swagger documentation correction plan

No existing interactive Swagger UI should be restored. The current backend
uses `springdoc-openapi-starter-webmvc-api`, not the UI starter. The generated
OpenAPI JSON route is `/v3/api-docs`; `SWAGGER_ENABLED` defaults false in
production (and in the base configuration), while the development profile
enables it. If enabled, `SecurityConfiguration` permits public access only
when `SWAGGER_PUBLIC=true`; otherwise normal authentication applies. Keep
production API docs disabled unless a separate security decision approves
otherwise.

Correct these frontend documents:

- `Workmark-UI-proj/docs/BACKEND_API_INVENTORY.md`
- `Workmark-UI-proj/docs/AUTHENTICATION_FLOW.md`
- `Workmark-UI-proj/docs/BACKEND_FRONTEND_COVERAGE_MATRIX.md`
- `Workmark-UI-proj/docs/TENANT_SECURITY_MODEL.md`

Recommended documentation language:

> The backend does not package interactive Swagger UI; it was removed for
> security reasons. When enabled by
> `SWAGGER_ENABLED`, the generated OpenAPI JSON is available at
> `/v3/api-docs`; it is authenticated unless `SWAGGER_PUBLIC=true`. Production
> defaults to disabled and non-public. Do not expose the document publicly
> without explicit approval. For API exploration, import an authorized
> OpenAPI document into Postman or use IntelliJ IDEA HTTP Client `.http`
> requests with local environment variables. Never commit tokens, passwords,
> or live tenant data.

The checked-in backend `docs/integration/openapi.yaml` is a static contract
with limited scope, not necessarily the complete generated API. Confirm its
freshness before recommending it as a complete import source. No Postman
collection or IntelliJ `.http` file was found in the current repository
search; examples may be added in a documentation-only follow-up. Do not
commit credentials or restore the UI dependency.

## 7. Exit criteria for Phase 3 development and production

### GO for Phase 3 worker implementation

- Core Phase 3 decisions D03, D04, D09 and D10 are approved; D01/D02/D05
  are approved before implementing carry-forward/expiry or affected policy
  year transitions.
- G01 lifecycle/enablement semantics are designed so all policy versions
  remain disabled by default and cannot bypass tenant authorization.
- G02 default-pending existing employee gate and verified-new-hire rules are
  specified and covered by tests.
- Phase 3 is explicitly scoped as disabled/dry-run until release approval.
- No framework or dependency change is included absent new evidence.

### GO for production enablement (separate approval; not achieved here)

- G03 reconciliation approval/apply and G17 authorized migration/data
  rehearsal pass.
- G04-G06 worker, recovery, expiry and job observability pass PostgreSQL
  concurrency/idempotency and tenant-isolation tests.
- Current policies and each employee cohort have reviewed eligibility and
  reconciliation state; every old policy stays disabled until explicitly
  approved.
- Current standard CI passes, including PostgreSQL 15/17 and existing
  dependency gates; no new scan evidence contradicts the verified zero-match
  baseline.
- Separate release owner approves rollout, monitoring and rollback. No
  production enablement is authorized by this plan.

## 8. Planning summary

The counts below describe the **pre-implementation planning baseline**, not
the current status. See the latest implementation status at the top.

| Measure | Result |
|---|---:|
| Outstanding business decisions | 12 |
| Consolidated confirmed implementation/documentation gaps | 18 |
| Hard Phase 3 development preconditions | 2 (G01, G02) |
| Phase 3 delivery work packages | 3 (G04, G05, G06) |
| Distinct production enablement gap packages | 4 (G01, G02, G03, G17) |
| Phase 4 deferred gap packages | 3 (G07-G09) |
| Phase 5 deferred UI packages | 2 (G10-G11) |
| Phase 6 acceptance/coverage package | 1 (G12) |
| Non-blocking documentation/technical debt packages | 5 (G13-G16, G18) |
| Planning-baseline overall GAP 4 progress | **60.3%** |

Phase 4, Phase 5, and production rollout remain deliberately outside Phase 3
development scope. The updated progress assessment is 64.7%; see the current
progress report and implementation report.
