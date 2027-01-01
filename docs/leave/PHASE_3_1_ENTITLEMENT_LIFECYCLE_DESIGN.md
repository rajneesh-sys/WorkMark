# WorkMark GAP 4 - Phase 3.1 Entitlement Lifecycle Design

## Implemented lifecycle primitives

The immutable `leave_balance_operations` and `leave_balance_entries` rows remain the sole
ledger and balance authority. V27 adds `entitlement_source` provenance to every ledger operation:

- upfront allocation
- periodic accrual
- carry-forward
- verified manual credit
- authorized reconciliation adjustment
- consumption
- expiry
- restoration
- reversal

The provenance column is validated against the immutable operation type and is not a balance table.

## FEFO

Consumption uses the existing open-credit-lot query. Eligible lots are ordered by earliest expiry,
then effective time, then stable entry ID. Expired lots are excluded at query time and strict
boundaries use the company zone. Allocation rows preserve source/destination attribution and are
immutable.

## Expiry before mutation

Paid ledger mutations now reconcile due carry-forward expiry before calculating balance:
consumption, restoration, manual transaction and automatic accrual invoke
`expireDueCarryForwardBeforeMutation`. Historical/untracked entries are not inferred and block
lot lifecycle processing.

## Carry-forward orchestration

The tenant employee processor:

- proposes carry/expiry in dry-run mode without ledger writes;
- in execute mode expires due lots first;
- processes the previous policy year once at/after its first due date;
- reuses the existing idempotent `carryForward` operation keys;
- blocks historical ledger provenance rather than synthesizing carry/expiry lots.

Policy-year rule changes remain reconciliation blockers. Missed periods older than the
configured lookback remain flagged rather than silently skipped.

## D03 deferred entitlement

Deferred entitlement remains unsupported and fail closed. V25 requires a policy with deferred
excess to remain disabled. No code invents deferred availability, expiry or carry-forward rules.
The exact missing decisions are: when deferred entitlement becomes available, when it expires,
whether it carries between policy years, and which deterministic release ordering applies.

Forfeiture is permitted only for policies already validated as explicitly approved by the
existing policy model. Lowering a maximum never rewrites existing ledger balances.

## Event effective date

Carry-forward entries use the day after the old policy year. Expiry entries use the strict
company-local expiry start date. Ledger posting timestamps remain the actual transaction time.
