# GAP 4 Phase 3.3 - Independent Concurrency Acceptance

## Decision

**Partial pass; acceptance remains NO-GO.** The isolated PostgreSQL test
demonstrates real independent JVMs and database sessions for tenant claim
contention, pre-commit claim rollback, committed claim recovery, lease
takeover, and stale renewal rejection. It does not exercise the accrual ledger
transaction boundary or the remaining lifecycle/database-interruption races
listed below. No duplicate-credit safety claim is made from claim-only tests.

## Repeatable execution

From the backend repository root, run the isolated Compose-backed harness:

```powershell
.\scripts\test-postgres.ps1 -Phase33Acceptance
```

The script started isolated Compose project
`workmark-integration-acca63a717` on host port 55432, with PostgreSQL 17.12
and `pg_stat_statements` preloaded. It sets
`WORKMARK_TEST_POSTGRES_URL`, `WORKMARK_TEST_POSTGRES_USERNAME`, and
`WORKMARK_TEST_POSTGRES_PASSWORD`, invokes both opt-in Gradle tasks, and
removes the temporary Compose project in `finally`. Each test class creates
and drops its own uniquely named database. Test-only credentials are not
committed; child JVMs receive the database settings through their environment,
not command-line arguments.

Environment: Windows, Java 21.0.13.1, Intel i5-1135G7 host (4 cores/8 logical
processors, 15.74 GiB visible RAM); Docker Desktop reported 8 vCPU and
8,193,609,728 bytes of available VM memory. Workers run the servlet
application in independent child JVMs. Barriers use temporary filesystem
files; no production lock, claim, or fencing logic is bypassed.

## Results

| Test ID | Controlled action and assertions | Result |
|---|---|---|
| `MCP-2` | Two child JVMs wait at a filesystem barrier, then call the atomic claim service for the same company. The test asserts unique OS PIDs, unique PostgreSQL backend PIDs, only one company claim, and that the backend PID used by each claim matches that worker's ready connection. | PASS |
| `MCP-3` | Same race with three child JVMs. | PASS |
| `MCP-PRECOMMIT-KILL` | Worker claims inside an outer transaction and blocks before commit. Parent forcibly terminates the worker, then asserts the uncommitted lease is absent (database rollback). | PASS |
| `MCP-POSTCOMMIT-KILL` | Worker commits its claim, blocks before acknowledgement, then is forcibly terminated. The committed owner remains visible until the test expires the lease. | PASS |
| `MCP-TAKEOVER` | A new independent JVM claims after the persisted lease is expired; the new run becomes owner. | PASS |
| `MCP-STALE-RENEW` | Old owner attempts renewal after takeover; result is `false` and the new owner remains persisted. | PASS |

The successful two-replica run used Java PIDs **14612** and **18620**, with
PostgreSQL backend PIDs **151** and **152** (parent backend PID **104**); only
PID 14612 claimed the tenant. The three-replica run used Java PIDs **20576**,
**11536**, and **27852**, with backend PIDs **216**, **215**, and **214**;
only PID 27852 claimed the tenant. These are actual child-process and server
connection identifiers from the test output, not simulated thread identities.

The pre-commit terminated process was PID **23316** (backend PID 281); the
post-commit terminated process was PID **20472** (backend PID 320). Expired
lease takeover ran in PID **21092** (backend PID 352), and stale renewal was
attempted by PID **18180**. The process-evidence file in the local Gradle build output is
`build/reports/phase-3-3/independent-process-evidence.txt`; it is generated
evidence and is not a source-controlled artifact.

## Not tested / acceptance blockers

The following scenarios were **not executed by this harness**. Passing the
claim tests above must not be presented as evidence for them.

| Scenario | Missing assertion/evidence |
|---|---|
| Kill during an accrual ledger transaction | No process was killed while credit, provenance, lot application, or employee state was in the ledger transaction. |
| Kill after ledger commit but before worker acknowledgement | No uncertain ledger-commit/retry cycle was injected. |
| Stale worker ledger mutation | The old worker's renewal was rejected, but no stale worker attempted an accrual, carry/expiry, or deferred-release write after takeover. |
| Database connection interruption | No network/connection termination was injected inside a claim or ledger transaction. |
| Retry after uncertain commit | No lost commit acknowledgement was simulated or reconciled against the idempotency key. |
| Deferred release, carry-forward and expiry races | These were not run from independent application processes. |
| Concurrent suspension, deactivation, policy publication, approval, and accrual | Not covered by this test. |
| No lost eligible entitlement / no duplicate ledger credit | The harness only claims tenants and intentionally performs no ledger mutation, so it does not prove these invariants. |

The dry-run workload described in
[`PHASE_3_3_APPLICATION_PERFORMANCE_REPORT.md`](./PHASE_3_3_APPLICATION_PERFORMANCE_REPORT.md)
also creates no ledger credits and is not a substitute for execute-path recovery
evidence. Production allocation remains disabled; no production data or
resources were accessed.
