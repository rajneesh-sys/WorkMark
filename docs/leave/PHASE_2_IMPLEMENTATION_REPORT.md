# Leave automation — Phase 2 implementation report

## Status and scope

Phase 2 implements the deterministic entitlement calculator, employment
eligibility inputs, read-only entitlement/reconciliation previews, and
transactional ledger operations on top of the V22 policy and employment
models. The existing `leave_balance_entries` ledger remains the only source
of balances. V23 adds immutable operation/idempotency metadata and immutable
source-lot applications; it does not create a second balance store.

No automatic scheduler, frontend, holiday assignment, reconciliation apply
workflow, production access, or allocation enablement was added. Existing
employees with legacy ledger entries or missing employment history remain
blocked from automatic crediting. V22 backfilled policies have automatic
allocation disabled.

## Architecture and calculation rules

`LeavePolicyCalendar` supplies policy years and annual, quarterly, or monthly
periods using company-local `LocalDate` boundaries. Policy effective dates are
inclusive; employment intervals are `[effective_from, effective_to)`, so the
start date is eligible and the end date is the first ineligible date. Custom
month/day boundaries clamp to the final day of shorter months. Year
denominators use actual day counts, including 366 days in leap years.

`LeaveEntitlementCalculator` is a Spring-independent calculation component.
It accepts a policy snapshot, eligibility intervals, policy year, accrual
period, as-of date, previously earned entitlement, and current balance. All
leave amounts use `BigDecimal`. It rounds cumulative entitlement using the
policy's scale and rounding mode, then computes a due periodic credit as the
rounded cumulative target minus previously earned entitlement. Consumption
does not change earned entitlement. Future joining dates and inactive
intervals contribute no eligible days; missing and overlapping history is
reported or rejected rather than inferred.

Probation and waiting periods are each measured as complete ineligible days
from the original joining date. The implementation uses the later of their
completion dates (the maximum duration), not their sum. Reactivation starts a
new eligible interval on its effective date and does not repeat the initial
waiting/probation period. Account activation/suspension is not used as
employment eligibility.

Policy versions contribute entitlement only during their inclusive effective
dates. A version change during a period splits eligible days between the two
versions. Increases and decreases therefore change the rate for future
eligible days; previously credited leave is not clawed back. A decrease that
would require an adjustment is an authorized reconciliation, not an
automatic negative credit. Policy-year boundary changes within a year are
flagged for manual reconciliation.

Maximum-balance clipping is recorded as the difference between earned and
posted amounts. Under the current rule, clipped earned entitlement is not
queued for later credit. Confirm before Phase 3 whether capped entitlement
should instead be deferred until balance capacity becomes available.

`LeaveEntitlementPreviewService` exposes employee and paged company previews,
historical-credit comparison, and reconciliation dry runs. These are
read-only and do not write ledger, operation, or employment-history rows.
`LeaveAccrualLedgerService` is separate from calculation and owns ledger
posting, caps, idempotency, lot applications, carry-forward/expiry, and
authorized adjustments/reversals.

### Worked examples

- **Midyear hire:** 24 days annually; calendar year 2025; hire July 1; active
  through year end. There are 184 eligible days of 365, so the entitlement is
  `24 × 184 / 365 = 12.10` days at two decimal places.
- **Last-day hire:** 24 annual days; hire December 31 in 2025. One of 365 days
  is eligible, producing `24 × 1 / 365 = 0.07` days.
- **Leap-year hire:** 24 annual days; hire July 1, 2024. The year has 366
  days and 184 are eligible, producing `12.07` days.
- **Periodic rounding:** monthly 24-day entitlement rounds cumulative targets
  and posts each target minus prior entitlement. The twelve credits reconcile
  to exactly `24.00`, rather than twelve independently rounded monthly
  fractions.
- **Version change within a quarter:** version 1 provides 24 annual days
  through January 15; version 2 provides 12 annual days beginning January 16.
  For the first 2025 quarter, the rounded effective-day credits are `0.99` and
  `2.47`, respectively. The old version is not clawed back.

## Ledger, idempotency, and carry-forward

V23 adds:

- `leave_balance_operations` for immutable operation type, idempotency key,
  policy version, policy year/period, requested/posted/earned deltas, actor,
  reason, and related ledger entry.
- `operation_id` and policy/period/source metadata on ledger entries, with
  composite tenant-scoped foreign keys and a unique operation-to-entry link.
- `leave_balance_entry_allocations` to track which source credit lot was
  consumed, restored, expired, debt-offset, or reversed.
- PostgreSQL constraints/triggers for signed transaction types, paid-leave
  only ledger rows, operation-entry consistency, source-lot limits, and
  immutable operation/allocation history.

Each mutating service operation locks the employee row within the tenant and
posts its operation plus ledger entry and lot applications in one database
transaction. The unique `(company, employee, leave type, idempotency key)`
constraint is the retry/concurrency backstop. Automatic accrual keys include
policy version, policy year, and accrual-period bounds. Reversals require an
actor, reason, and idempotency key; a source lot can only be debited by its
unconsumed remainder. Reversing a restoration credit is rejected because
the current model cannot safely attribute that credit as a new source lot.

Carry-forward copies only traced allocation/accrual lots, limited by the
year-end policy cap and available balance. It posts the capped carry amount
and an expiry entry for the full remaining source-lot amount, thereby
retiring the old-year lot without double-counting the carried amount.
Consumption/restoration allocations determine the actual remaining lot, so
already-consumed leave is not expired. Carried-forward credits are not
re-carried in a later year; they retain their configured own expiry.

Tracked credits with an expiry date remain in the ledger balance until an
explicit expiry transaction is posted. This avoids silent ledger changes,
but means expiry processing must run before expired credits are available to
employees. Phase 2 provides the bounded, idempotent expiry operation; it does
not schedule it. Phase 3 must process due expiries before enabling recurring
allocations or employee balance/consumption flows.

Rows predating V23 remain untracked and are not backfilled. The service blocks
automatic credit, carry-forward/expiry, and reversals where historical rows
make lot provenance ambiguous. The read-only dry run reports the untracked
net balance and requires manual review; no automatic reconciliation is
applied.

## Employment lifecycle and compatibility

New employee creation and bulk import record a hire event and initial
employment interval. Employee status changes close or open an eligibility
interval and write an immutable lifecycle event. Joining-date corrections
require an explicit reason and create an audit event; they do not rewrite old
ledger rows. Existing APIs and leave request flows continue to use the
existing ledger. Legacy manual balance rows are preserved and remain
distinguishable from V23-tracked operations.

Employment history can be incomplete for existing employees. The
implementation never derives prior status intervals from current employee or
account state. Retrospective corrections require a separately authorized,
audited adjustment. Department eligibility is supported; other dimensions
such as location/job classifications are not present in the current employee
model and are not inferred.

## Files changed

Phase 2 additions and direct integrations:

- `src/main/resources/db/migration/V23__leave_entitlement_operations_and_provenance.sql`
- `src/main/java/com/workmark/leave/service/LeavePolicyCalendar.java`
- `src/main/java/com/workmark/leave/service/LeaveEntitlementCalculator.java`
- `src/main/java/com/workmark/leave/service/LeaveEntitlementPreviewService.java`
- `src/main/java/com/workmark/leave/service/LeaveAccrualLedgerService.java`
- `src/main/java/com/workmark/leave/entity/LeaveBalanceOperation.java`
- `src/main/java/com/workmark/leave/entity/LeaveBalanceOperationType.java`
- `src/main/java/com/workmark/leave/repository/LeaveBalanceOperationRepository.java`
- `src/main/java/com/workmark/leave/repository/LeavePolicyVersionRepository.java`
- `src/main/java/com/workmark/leave/repository/LeavePolicyVersionDepartmentRepository.java`
- `src/main/java/com/workmark/employee/service/EmployeeEmploymentService.java`
- `src/main/java/com/workmark/employee/entity/EmployeeEmploymentEvent.java`
- `src/main/java/com/workmark/employee/entity/EmployeeEmploymentPeriod.java`
- `src/main/java/com/workmark/employee/repository/EmployeeEmploymentEventRepository.java`
- `src/main/java/com/workmark/employee/repository/EmployeeEmploymentPeriodRepository.java`
- `src/main/java/com/workmark/employee/service/EmployeeService.java`
- `src/main/java/com/workmark/employee/importing/EmployeeImportService.java`
- `src/main/java/com/workmark/leave/service/LeaveLedgerService.java`
- `src/main/java/com/workmark/leave/repository/LeaveBalanceEntryRepository.java`
- `src/main/java/com/workmark/leave/entity/LeaveBalanceEntry.java`
- `src/main/java/com/workmark/leave/entity/LeaveTransactionType.java`

V22 and its policy/employment model were Phase 1 work and remain in the
uncommitted worktree; no historical migration was edited. Tests were added or
updated for proration, preview read-only behavior, carry-forward/expiry,
reversal, employee creation/import, and the migration constraints. The OWASP
scan configuration in `build.gradle.kts` was corrected to scan Spring Boot's
`productionRuntimeClasspath`; `runtimeClasspath` had been treated as a test
configuration and scanned zero dependencies.

## Worker shutdown investigation

The full suite reproduced PostgreSQL connection-refused errors from
`AccountTokenOutboxWorker`, `PasswordResetRequestWorker`, and
`EmployeeImportMaintenance` after their class-scoped Testcontainers had
stopped. The stack traces showed scheduled tasks still running against the
stopped test database while Spring test contexts remained cached; this was a
test-context/container lifecycle defect, not evidence that production workers
silently swallow database errors.

The affected `@SpringBootTest`/Testcontainers classes now close their Spring
context after each test class using the test-only
`CloseTestContextAfterClass` annotation. The complete backend suite passed
after that lifecycle fix without the prior connection-refused worker traces.
No database errors are suppressed or caught by the application code.

## Verification and dependency scan

- Complete Gradle test suite: **passed, 329 tests; 0 failures, 0 errors, 0
  skipped**.
- PostgreSQL/Flyway integration and schema validation: **passed**. The
  `LeaveLedgerConcurrencyIntegrationTest` ran all 8 PostgreSQL tests,
  including V23 migration-backed carry-forward, expiry, retry/idempotency,
  and concurrent ledger operations.
- Backend build/package: **passed** (`gradlew.bat build -x test`).
- OWASP Dependency-Check: **passed**; 126 production runtime dependencies
  scanned, 42 dependencies flagged, and 835 vulnerability records. The
  final build reused the completed scan as up-to-date. Findings require
  dependency-by-dependency verification because Dependency-Check can produce
  false positives. No dependency upgrades or suppressions were made as part
  of Phase 2. See the generated `build/reports/dependency-check-report.html`.
- Worker shutdown regression check: the complete suite passed without the
  previous worker connection-refused traces.

## Security, concurrency, limitations, and decision

Tenant integrity is enforced with composite foreign keys on operation,
policy, employee, actor, ledger, and lot references. Read/write lookups are
tenant-scoped; employee row locks serialize same-employee ledger changes
across replicas, and database uniqueness protects retries. Ledger and
provenance writes are atomic; migration and PostgreSQL integration tests
exercise the V23 schema and transactional constraints.

Remaining Phase 2 limitations:

- No authorized HTTP policy-adjustment/reversal endpoint exists. Any future
  caller must enforce Company Admin/HR authorization and retain actor/reason
  metadata.
- Reversals of restoration credits are blocked pending a source-lot model
  that can represent restored credit provenance.
- Existing untracked ledger history requires explicit reconciliation and
  cannot safely participate in lot-based carry-forward or expiry.
- The maximum-balance policy needs business confirmation on whether clipped
  entitlement is forfeited or deferred.
- Expiry is ledger-backed but unscheduled; due expiries must be processed
  before using balances after expiry dates.
- Location/job eligibility, holiday assignment, public/optional holiday
  treatment, and UI/API integration are not part of Phase 2.
- The dependency scan found significant baseline findings; verify and
  remediate confirmed vulnerable production dependencies before a production
  rollout.

**Recommendation: NO-GO for Phase 3 production enablement.** Do not enable
recurring credits until the dependency findings are triaged, maximum-balance
semantics are approved, reconciliation authorization/gating is designed, and
Phase 3 processes missed accruals and due expiries before balances are used.
The Phase 2 calculation and ledger layers are ready for review, but automatic
allocation remains disabled.
