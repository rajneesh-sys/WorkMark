# WorkMark GAP 4 - Phase 3.3 Independent Concurrency Acceptance

**Branch baseline:** `feature/gap-4-phase-3-accrual-scheduler`

## Branch integration

Current `main` was merged into the feature branch using a normal merge commit. No history
rewriting or force-push was used. Upstream PR #12 and the merged migration/main work are
preserved; PR #13 remains open.

## Multi-replica evidence

A PostgreSQL integration test starts two independent worker transactions using separate
executor threads, calls `LeaveAccrualTenantClaimService.claim` concurrently, and verifies that
the same tenant cannot be returned by both workers. The test also expires the winning lease
and verifies stale `renew`/recovery behavior.

The test is process-independent only to the extent supported by the test environment: each
worker has an independently committed transaction, but it executes inside the Spring test JVM.
It is not represented as two OS/container application processes.

## Confirmed defect corrected

The original `claim` implementation selected candidate tenants and then updated leases in a
separate statement. Concurrent workers could observe the same tenant before either update
committed.

Correction:

- one CTE lock/update/returning statement atomically selects and claims candidates;
- `FOR UPDATE SKIP LOCKED` prevents local lock waits;
- the update also rechecks active lease ownership/expiry;
- stale renewals fail unless the run still owns an unexpired lease.

## Existing concurrency evidence

The PostgreSQL suite additionally covers:

- stale scheduler lease cannot post accrual or release deferred entitlement;
- concurrent deferred release;
- concurrent ledger consumption/restoration;
- carry-forward idempotency;
- expiry idempotency;
- reversal and stale accrual reconciliation.

## Remaining acceptance limitation

The requested separate OS/container replicas, worker termination during transaction, and
post-commit-before-acknowledgement are not fully exercised as application processes. Bounded
recovery and database uniqueness are demonstrated; Phase 3.3 is therefore NO-GO for claiming
complete independent multi-process acceptance until an external worker-process harness is run.
