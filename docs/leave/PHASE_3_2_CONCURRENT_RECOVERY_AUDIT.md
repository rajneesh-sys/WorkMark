# WorkMark GAP 4 - Phase 3.2 Concurrency and Recovery Audit

## Confirmed defect and correction

The baseline tenant lease did not fence automatic ledger, carry-forward or deferred lifecycle
operations strongly enough after lease expiry. A stale worker could reach a mutation between lease
renewals.

Correction:

- `LeaveAccrualLedgerService.postAutomaticAccrual(..., runId)` revalidates the live tenant claim
  immediately before ledger mutation.
- Carry-forward/expiry orchestration calls `requireSchedulerLease`.
- Deferred expiry/release revalidates the live tenant claim.
- Deferred and ledger operations use PostgreSQL rows/unique keys to prevent duplicate completion.

## Lock and identity design

- Tenant claims use `FOR UPDATE SKIP LOCKED` and run-owner lease columns.
- Employee mutations lock the employee row before validation and mutation.
- Ledger operations use the existing unique `(company, employee, leave type, idempotency key)` constraint.
- Deferred release locks deferred lots using `PESSIMISTIC_WRITE`.
- Deferred operation keys use a stable lot identity plus a deterministic released-before suffix.
- Carry and expiry retain existing immutable operation identities.

## Remaining concurrency risks

Full independent multi-replica worker interruption and commit-acknowledgement tests remain a Phase
3.3 acceptance hardening item. Lease ownership is fenced at mutation boundaries, but a failed
process acknowledgement remains an operational retry rather than an inferred ledger failure.
