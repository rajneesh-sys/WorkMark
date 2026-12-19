# Leave automation — Phase 1 implementation report

## Status and scope

Phase 1 adds versioned leave-policy and employment-eligibility persistence.
It does not implement accrual calculations, ledger credits, reconciliation
workflows, scheduler processing, holiday deduction rules, frontend changes, or
production activation. Existing leave-policy endpoints and the existing
`leave_policies` row remain in place for compatibility; integration of those
endpoints with the new version model is a later phase.

No production database or Azure resource was accessed. No existing leave
request, balance entry, or policy row was deleted or rewritten. Automatic
allocation is disabled on every policy version created by the migration.

## Schema and model

Migration `V22__versioned_leave_policy_and_employment_history.sql` is additive.
It adds:

- `leave_policy_versions`, linked to the existing policy identity using
  `(leave_policy_id, company_id)`. Each snapshot stores annual entitlement,
  frequency, credit method, proration, policy-year definition, effective
  dates, joining-date rule, probation/waiting periods, rounding mode/scale,
  maximum balance, carry-forward limit/expiry, negative-balance behavior,
  accrual eligibility during paid/unpaid leave, department scope, active
  state, and the automatic-allocation gate.
- `leave_policy_version_departments`, with composite tenant-scoped foreign
  keys to both the policy version and department. A policy version can be
  finalized only after its configured department set is persisted. Unfinalized
  department-scoped versions cannot be activated or accrue automatically.
  Finalized criteria cannot be inserted, updated, or deleted afterward.
- `employee_employment_periods` for effective eligibility intervals and
  `employee_employment_history` for immutable hire, deactivation,
  reactivation, and joining-date correction events. These tables reference
  employees and actors using company-scoped foreign keys. They do not model
  user-account suspension or login state.

Java entities, enums, and `LeavePolicyVersionRepository` provide the typed
persistence model. `UNPAID` policy versions are constrained to zero paid
entitlement and disabled automatic allocation. Department eligibility is the
only employee grouping dimension represented because that is the supported
employee attribute; location/job classifications are not inferred.

Policy-version configuration and finalized eligibility sets are immutable.
The only allowed state changes are one-time eligibility finalization,
activation after finalization, and closure by setting `effective_to`; no
policy values can be edited. Database exclusion constraints prevent
overlapping policy effective dates per company and leave type. Employment
intervals use `[effective_from, effective_to)` semantics: the start is
eligible and the end date is the first ineligible day. Their exclusion
constraint prevents overlapping intervals for an employee. Adjacent
employment intervals are valid and support multiple
activation/deactivation cycles.

## Backfill and safety behavior

For each existing `leave_policies` row, V22 creates a version-1 snapshot with
an effective start equal to the migration-time company-local date. This is a
cutover baseline, not a claim that the policy had that historical effective
date; earlier policy revisions were not retained by the existing schema.
Existing annual/carry-forward/negative-balance/active values are preserved in
the snapshot except for `UNPAID`, whose versioned paid entitlement and
carry-forward are zero. The original legacy policy row is unchanged.

Backfilled versions default to annual/upfront credit, calendar year, joining
date proration, `HALF_UP` at two decimal places, accrual during paid leave,
no accrual during unpaid leave, all-employee scope, and
`automatic_allocation_enabled = false`. The existing configured carry-forward
expiry value is retained for paid policies. These defaults describe the
versioned model only; they do not enable new credit behavior while the legacy
API remains authoritative.

No employment period or lifecycle event is backfilled. Current employee
status and joining date cannot reconstruct prior deactivation/reactivation
intervals; such history remains unknown until explicitly established. The
existing balance ledger is untouched.

## Business-rule decisions for the next phase

- All policy dates are company-local `LocalDate` values. Policy
  `effective_from` and `effective_to` are inclusive; a changed version begins
  on its `effective_from`, while the preceding version closes the day before.
- A policy year is the interval from its configured start date through the day
  before the next start date. The denominator is the actual day count, so leap
  years naturally use 366 days. For a custom start day that does not exist in
  a month/year (for example February 29 in a non-leap year), resolve it to the
  month's last valid day.
- Waiting/probation days are complete ineligible days starting on the joining
  date. The eligibility date is the later of policy-effective date, joining
  rule, waiting-period completion, and probation completion.
- When periodic accrual is implemented, compute each credit as the rounded
  cumulative eligible entitlement through the period end minus prior
  cumulative credits for that policy version/year. All intermediate
  calculations use `BigDecimal`; configured rounding applies at scale 0, 1,
  or 2. This avoids cumulative rounding drift.
- Paid/unpaid leave eligibility is controlled by the policy flags and later
  applies only to approved leave intervals. `UNPAID` itself never receives
  paid leave credits.
- Reactivation resumes eligibility on its effective date and never
  back-credits an inactive interval. Authorized retrospective corrections
  require an audited lifecycle event and a separate authorized ledger
  adjustment; historical entries are not recalculated.
- Before Phase 2, confirm the operational interpretation of maximum-balance
  caps and the exact expiry anchor for carry-forward lots. Phase 1 stores
  these settings but does not apply them.

## Migration and branch review

The backend and frontend worktrees were clean at the start of Phase 1 and both
were on `feature/bulk-employee-import`. The available local/remote branch
refs did not include branches named GAP 2 or GAP 3, so those pending changes
could not be compared. The V22 migration follows the checked-out backend
schema through V21 and adds no changes to historical migration files. Bulk
imports continue to create employees through the existing import flow; event
recording and accrual integration for that flow are intentionally not part of
this schema-only phase.

## Verification

The following targeted backend integration suites passed:

- `MigrationTenantIntegrityTest`: 4 tests, including fresh migration,
  V21-to-V22 upgrade, preservation of a manually credited ledger row,
  disabled accrual backfill, no inferred employment history, unpaid policy
  constraints, effective-period overlap rejection, tenant-scoped department
  references, and immutable history.
- `LeaveLedgerConcurrencyIntegrationTest`: 5 tests.
- `HolidayCalendarRepositoryIntegrationTest`: 8 tests.

The complete backend suite also passed: 39 suites, 310 tests, 0 failures,
0 errors, and 0 skipped. Hibernate schema validation passed with the new
entities. Existing production-profile scheduled workers emitted transient
database connection-refused errors while Testcontainers PostgreSQL instances
were stopping; test assertions and the Gradle build succeeded.

## Phase 1 exit and boundary

The additive storage model is ready for Phase 2 integration. Phase 2 must wire
policy version creation/closure and lifecycle events into authorized service
transactions, add the BigDecimal proration engine, and keep the existing
ledger as the sole balance source. Phase 3 must add reconciliation gates and
database-backed idempotent accrual processing before any recurring credits
are enabled. No Phase 2 work or production enablement is included here.
