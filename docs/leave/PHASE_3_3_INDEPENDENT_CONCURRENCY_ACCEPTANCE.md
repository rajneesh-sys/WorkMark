# GAP 4 Phase 3.3 - Independent Concurrency Acceptance

## Decision

**Partial pass; acceptance remains NO-GO.** The isolated PostgreSQL test
demonstrates real independent JVMs and database sessions for tenant claim
contention, pre-commit claim rollback, committed claim recovery, lease
takeover, and stale renewal rejection. It does not exercise the accrual ledger
transaction boundary or the remaining lifecycle/database-interruption races
listed below. No duplicate-credit safety claim is made from claim-only tests.

## Repeatable execution

From the backend repository root, provide an isolated PostgreSQL database that
allows the test user to create and drop databases, then set:

```powershell
$env:WORKMARK_TEST_POSTGRES_URL = "jdbc:postgresql://127.0.0.1:55433/postgres"
$env:WORKMARK_TEST_POSTGRES_USERNAME = "<isolated-test-user>"
$env:WORKMARK_TEST_POSTGRES_PASSWORD = "<isolated-test-password>"
.\gradlew.bat phase33ReplicaAcceptance --no-daemon --console=plain
```

The verified invocation was `.\gradlew.bat phase33ReplicaAcceptance
--no-daemon --console=plain`. The database was a dedicated local Docker
PostgreSQL 17.12 container (`workmark-phase33-pg17`, container ID
`e5c99517dc388f2371b60596bedb83da625543f7d3e90dec3d91d5771c7f3718`) on
host port 55433 with `pg_stat_statements` preloaded. The URL and credentials
were supplied only to the test process; test-only credentials are not
committed. The harness creates a uniquely named database per test class and
drops it after the context closes.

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

The successful two-replica run used Java PIDs **8844** and **26052**, with
PostgreSQL backend PIDs **415** and **416** (parent backend PID **404**); only
PID 8844 claimed the tenant. The three-replica run used Java PIDs **18500**,
**11888**, and **8872**, with backend PIDs **438**, **437**, and **451**;
only PID 11888 claimed the tenant. These are actual child-process and server
connection identifiers from the test output, not simulated thread identities.

The pre-commit terminated process was PID **14576** (backend PID 468); the
post-commit terminated process was PID **17548** (backend PID 479). Expired
lease takeover ran in PID **24956** (backend PID 490), and stale renewal was
attempted by PID **18228**. The process-evidence file in the local Gradle build output is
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
