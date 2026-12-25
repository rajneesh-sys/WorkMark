# WorkMark GAP 4 - Phase 3.1 Implementation Report

**Status:** Implemented in disabled/dry-run mode; production execution remains blocked.

## Delivered

- V27 entitlement provenance migration.
- `LeaveEntitlementSource` operation provenance enum.
- Database trigger and constraint tying provenance to operation type.
- Existing FEFO lot query retains earliest expiry, effective time and entry ID ordering.
- Due carry-forward expiry reconciliation before consumption, restoration, manual and
  automatic accrual mutations.
- Employee lifecycle processing for dry-run expiry/carry proposals.
- Execute-mode carry-forward and expiry use existing idempotent ledger operations.
- Historical/untracked ledger provenance blocks lifecycle processing.
- Phase 3.1 PostgreSQL FEFO and delayed-expiry tests.
- Migration assertions advanced to V27.

## Modified files

- `V27__phase_3_1_entitlement_provenance.sql`
- `LeaveBalanceOperation` and `LeaveEntitlementSource`
- `LeaveAccrualLedgerService`
- `LeaveBalanceEntryRepository`
- `LeaveAccrualEmployeeProcessor`
- `LeaveLedgerConcurrencyIntegrationTest`
- Migration assertions and CI suite thresholds

## D03 status

Deferred release and expiry remain unimplemented. Deferred policies are rejected from scheduler
processing and policy activation remains governed by V25. The exact missing approval must cover
release availability, expiry, carry-forward and deterministic release ordering.

## Remaining gaps

- Comprehensive concurrent replica/recovery hardening remains Phase 3.2.
- Deferred entitlement release/expiry/carry semantics await explicit approval.
- Large synthetic tenant/load evidence is incomplete.
- No reconciliation apply or production enablement was implemented.
