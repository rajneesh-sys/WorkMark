# WorkMark GAP 4 - Phase 3 Architecture and Design

**Status:** Implemented as disabled/dry-run infrastructure; production execute remains blocked.

## Safety model

An accrual operation is permitted only when all gates agree:

1. Global application mode is not `DISABLED`.
2. The tenant control exists and is not `DISABLED`.
3. The company status is `ACTIVE`.
4. The V25 singleton rollout gate is enabled for `EXECUTE`.
5. The policy is active, finalized, paid and allocation-enabled.
6. The employee is active, reconciled or a verified post-cutover hire, and tracked.
7. Employment, department and leave-type eligibility are valid.

The effective mode is the lowest of the application, tenant and global gates. Any missing
control is `DISABLED`. `EXECUTE` tenant changes are rejected by the API and service. The
default application mode is `DISABLED`.

## Scheduler flow

```text
Scheduled tick
  -> create run record
  -> claim bounded tenant batch with PostgreSQL lease
  -> resolve global/tenant/company gate
  -> load active effective policies
  -> keyset-page bounded employee batch
  -> resolve audited employment intervals
  -> validate enrollment and department/leave eligibility
  -> discover due periods chronologically
  -> calculate cumulative entitlement
  -> DRY_RUN: append proposal only
  -> EXECUTE: revalidate, lock employee, post ledger, append operation-linked item
  -> release or renew tenant lease
  -> backoff/retry or halt repeated failures
```

Postgres uniqueness on the existing ledger operation key remains the final duplicate-credit
barrier. Tenants use a `FOR UPDATE SKIP LOCKED` lease plus an employee keyset cursor.

## Database additions

V26 adds:

- tenant controls and immutable control events;
- scheduler run records and counters;
- tenant leases/cursors/bounded retry state;
- append-only run items with tenant, employee, policy and ledger-operation FKs.

V26 never changes policy, enrollment or ledger data. An archive transition sets the tenant
control to `DISABLED`; restoring an archived company does not re-enable it.

## Downtime and periods

The due-period discoverer uses the existing policy calendar and prorating calculator. It
orders effective periods and uses the existing stable accrual operation key. Backlogs older
than the configurable lookback floor are flagged, not silently skipped. Existing ledger
operations are used to prevent duplicate periods. The retirement/carry-forward/expiry
worker still requires separate enabled orchestration before production release.
