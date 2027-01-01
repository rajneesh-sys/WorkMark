# WorkMark GAP 4 - Phase 3 Operational Runbook

**Automatic allocation remains disabled.**

## Safe defaults

- `app.leave.accrual.scheduler.mode`: `DISABLED`
- tenant control: missing row means `DISABLED`
- global V25 rollout: `FALSE`
- account suspension, employee status and company status remain independent

## Tenant control

Use the authenticated tenant API:

- `GET /api/v1/leaves/accrual-scheduler/control`
- `POST /api/v1/leaves/accrual-scheduler/control`
- `POST /api/v1/leaves/accrual-scheduler/resume`

The allowed control values are `DISABLED` and `DRY_RUN`. Every change requires a nonblank
audit reason of at most 1000 characters. `EXECUTE` is rejected during this phase.

Example dry-run enablement:

```json
{
  "mode": "DRY_RUN",
  "reason": "Authorized isolated dry-run review"
}
```

## Operator handling

Inspect run records and append-only run items by database or authorized operator tooling.
Do not use direct SQL to alter balances or completed accrual identities.

- `GLOBAL_ROLLOUT_GATE_CLOSED`: V25 rollout is false.
- `COMPANY_NOT_ACTIVE`: company is suspended or archived.
- `PENDING_RECONCILIATION`: employee/type remains blocked.
- `AMBIGUOUS_EMPLOYMENT_HISTORY`: stop the employee for evidence review.
- `BACKLOG_EXCEEDS_LOOKBACK_WINDOW`: stop and classify the backlog rather than bypassing
  the lookback control.
- `UNSUPPORTED_POLICY_*`: correct or disable the policy.
- `CONCURRENCY_CONFLICT`: retry on the next bounded pass.
- `RETRYABLE_INFRASTRUCTURE`: inspect database health and wait for bounded backoff.

Resume only after the underlying failure is corrected. Archived companies are intentionally
halted and remain disabled when restored.

## Entitlement lifecycle handling

- Strict carry-forward expiry is enforced before consumption, restoration, manual and
  automatic accrual mutations even when the scheduler is delayed.
- Historical/untracked ledger rows block carry/expiry lifecycle processing until reconciliation.
- FEFO uses earliest expiry, then source effective time, then source entry ID.
- Dry-run reports carry-forward and expiry proposals but posts no ledger entry and creates no
  lifecycle completion state.
- Deferred-entitlement policies remain unsupported. Do not enable or approximate release,
  expiry or carry behavior until explicit policy rules are approved.

## Restart and rollout

The scheduler has no singleton requirement. Tenants are claimed by database lease and ledger
operation uniqueness prevents duplicate credits. Restarting a replica does not advance
entitlement checkpoints; dry-run never advances entitlement completion. Do not enable
production allocation or reconciliation apply in this phase.

## Deferred entitlement

- Deferred lot creation is transactionally part of a credited accrual where the maximum balance
  requires partial credit.
- Deferred entitlement does not increase available balance.
- Release requires active company/employment, reconciled eligibility and positive capacity.
- The earliest-expiring deferred lot releases first.
- Expired deferred lots are state-expired and never released.
- Dry-run creates no deferred lots, release credits or deferred expiry events.

## Phase 3.3 replica operation

- Tenant claims are atomic PostgreSQL leases; do not preselect and update leases separately.
- Stale lease renewals are rejected.
- If a process is terminated, wait for lease expiry or explicitly resume only after investigation.
- Never alter `lease_run_id`, operation keys or ledger rows directly to repair work.
- Independent replicas must revalidate eligibility inside the employee/ledger transaction.

## Isolated Phase 3.3 acceptance harness

Run only against a disposable test database. The harness starts independent
application JVMs, and the PostgreSQL test user must be allowed to create and
drop per-test databases. It does not contact production or enable allocation.

```powershell
$env:WORKMARK_TEST_POSTGRES_PORT = "55433"
.\scripts\test-postgres.ps1 -Phase33Acceptance
```

The script starts a uniquely named Compose project from
`docker-compose.integration.yml`, defaults to PostgreSQL 17, exports
test-only credentials to the test process, runs these opt-in Gradle tasks,
and removes the Compose project and its volume in `finally`:

- `phase33ReplicaAcceptance`
- `phase33WorkloadAcceptance`

Set `WORKMARK_TEST_POSTGRES_IMAGE` to `postgres:15-alpine` or
`postgres:17-alpine` before running to exercise the corresponding major
version. The Phase 3.3 reports record the exact environment used for the
evidence in this branch. Do not run two harness instances on the same
published host port.

The replica harness currently demonstrates atomic tenant-claim contention,
pre-commit claim rollback, post-commit claim survival, expired-lease takeover,
and stale renewal rejection. It does **not** establish stale-worker fencing
for ledger writes, database connection interruption, or uncertain ledger
commit recovery. A claim lease or scheduler audit run may change in DRY_RUN;
the mode must not create ledger operations/entries, change employee balances,
advance the employee cursor, or mark entitlement lifecycle operations complete.
Use the workload report's results and limitations; do not treat DRY_RUN
throughput as execute-path capacity or release evidence.
