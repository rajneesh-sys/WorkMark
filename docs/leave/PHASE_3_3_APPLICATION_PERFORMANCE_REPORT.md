# GAP 4 Phase 3.3 - Application Performance Report

## Summary and decision

The application-level workload was executed at **1,000 and 10,000 employees**
on an isolated local PostgreSQL 17.12 database using three independent
application JVMs. Both workloads completed in `DRY_RUN` and did not post ledger
operations or entries.

This is useful scale evidence for scheduler discovery/evaluation and dry-run
audit writes, but **not execute-path throughput, production capacity, or
ledger-write recovery evidence**. Due to the limitations below, performance
acceptance remains **partial / NO-GO**.

## Repeatable execution and environment

Verified command:

```powershell
.\gradlew.bat phase33WorkloadAcceptance --no-daemon --console=plain
```

The command ran with `WORKMARK_TEST_POSTGRES_URL`,
`WORKMARK_TEST_POSTGRES_USERNAME`, and `WORKMARK_TEST_POSTGRES_PASSWORD`
pointing to an isolated test database. The harness starts each scheduler
worker in a separate JVM and uses filesystem barriers to release all three
workers together. No production resource or data was accessed.

| Item | Observed configuration |
|---|---|
| Host | Windows; Intel i5-1135G7, 4 cores / 8 logical processors; 15.74 GiB visible RAM |
| Container runtime | Docker Desktop VM reported 8 vCPU and 8,193,609,728 bytes available memory |
| JVM | OpenJDK 21.0.13.1; each child JVM `-Xms128m -Xmx512m` |
| Application | Spring Boot 4.2.1; three independent servlet application JVMs |
| Database | PostgreSQL 17.12 (`postgres:17-alpine`), isolated test container, `pg_stat_statements` enabled |
| Worker controls | Three workers; tenant batch size 1; employee batch size 100; max employees per tenant/run 10,000 |
| Processing mode | `DRY_RUN`; no EXECUTE/production allocation |
| Dataset | Three companies per run: 100/300/600 and 100/900/9,000 employees |
| Policies | Three leave types per company; monthly, quarterly, and annual periodic frequencies vary by tenant; only policy version 1 was seeded |
| Eligibility and employment | 80% pending reconciliation, 10% verified new hire, 10% reconciled; 2% of employees are seeded inactive with deactivation history; remaining employees have synthetic employment history |
| Data gaps | No mixed policy-version transitions, in-run employment changes, leave approvals, carry-forward/expiry lots, or deferred-entitlement lots were seeded |

The dedicated PostgreSQL container was `workmark-phase33-pg17`
(`e5c99517dc388f2371b60596bedb83da625543f7d3e90dec3d91d5771c7f3718`).
Test credentials are supplied only through process environment and are not
committed.

## Results

| Metric | 1,000 employees | 10,000 employees |
|---|---:|---:|
| End-to-end scheduler interval (workers already booted) | 37.288 s | 420.747 s |
| Employees evaluated / second | 26.82 | 23.77 |
| Dry-run proposals | 3,600 | 36,000 |
| Proposal operations / second | 96.55 | 85.56 |
| Posted operations / ledger operation delta / entry delta | 0 / 0 / 0 | 0 / 0 / 0 |
| `pg_stat_statements` query calls observed during run interval | 61,958 | 617,169 |
| Retry attempts / duplicate-prevention count / failed items | 0 / 0 / 0 | 0 / 0 / 0 |
| PostgreSQL lock-wait samples | 0 | 0 |
| Sampled active transaction age, p50 / p95 / max | 22 / 299 / 599 ms (441 samples) | 42 / 231 / 739 ms (6,644 samples) |
| Scheduler run duration across 3 tenants, p50 / p95 / max | 23.873 / 37.111 / 37.111 s | 59.239 / 420.338 / 420.338 s |
| Sum of child JVM CPU time | 259.547 s | 367.406 s |
| Largest sampled child JVM heap peak | 130,220,352 bytes | 127,211,184 bytes |
| Parent test JVM heap before / after | 96,159,688 / 110,839,752 bytes | 112,745,952 / 135,788,856 bytes |

The query count is a cumulative `pg_stat_statements` count during the workload
window; it includes harness/database calls and is not a per-employee query
count. Transaction-age percentiles are samples of active PostgreSQL
transactions taken approximately every 10 ms, not measurements of every
transaction's exact start and end. The lock metric counts samples where
`pg_stat_activity` showed a lock wait; zero samples do not prove no brief
waits occurred. Child CPU time is the sum across JVMs, not host-wide CPU
utilization. Heap peak is the maximum sample per worker, not a whole-process
RSS measurement.

Per-tenant scheduler durations were:

| Workload | Small tenant | Medium tenant | Largest tenant |
|---|---:|---:|---:|
| 1k (100 / 300 / 600) | 100: 10.981 s | 300: 23.873 s | 600: 37.111 s |
| 10k (100 / 900 / 9,000) | 100: 11.056 s | 900: 59.239 s | 9,000: 420.338 s |

Workers ran concurrently on separate tenants, so this is a size-to-duration
comparison, not proof of scheduler fairness or absence of tenant starvation.
The 9,000-employee tenant took about 38 times the 100-employee tenant's
duration in the same 10k run. No repeat-pass fairness, weighted scheduling,
or execute-mode tenant contention was measured.

## Expected vs observed

| Test ID | Expected | Observed | Result |
|---|---|---|---|
| `WL-1K` | 1,000 synthetic employees evaluated through application services by concurrent independent workers; dry-run leaves entitlements unchanged | 1,000 evaluated, 3,600 proposed, 0 posted; operation and entry deltas both 0 | PASS for DRY_RUN evaluation |
| `WL-10K` | 10,000 synthetic employees evaluated through application services by concurrent independent workers; dry-run leaves entitlements unchanged | 10,000 evaluated, 36,000 proposed, 0 posted; operation and entry deltas both 0 | PASS for DRY_RUN evaluation |
| Dry-run state guard | No balance/ledger mutation, no employee cursor advancement, no `EXECUTE` cursor mode | Assertions passed for zero posted work, zero ledger deltas, null employee cursor and non-EXECUTE cursor mode; claim/run/audit coordination state is expected to change | PASS within asserted state |
| PostgreSQL migrations/schema | Fresh isolated DB applies all migrations; Spring/Hibernate context starts | Flyway validated and applied V1-V28; Hibernate ORM initialized against PostgreSQL 17.12 | PASS for this test DB |

## Limitations / remaining acceptance blockers

- This benchmark calls the actual scheduler application service and real
  PostgreSQL transactions, but only in `DRY_RUN`; it does not exercise ledger
  write throughput or prove duplicate-prevention under competing credit writes.
- Three workers each serviced a distinct tenant. The run did not make them
  contend for one tenant's ledger, nor did it stress multiple replicas over
  repeated scheduler passes.
- Database lock and transaction figures are sampled observations with the
  limitations stated above; exact per-transaction median/p95/maximum,
  database wait-event duration, and full-system CPU utilization were not
  instrumented.
- Deferred entitlement, carry-forward/expiry workloads, concurrent leave
  approval, policy publication, suspension/deactivation races, midyear policy
  transitions, and interruption/restart during a ledger write were not
  included.
- The harness did not compare timely processing with delayed execution over
  equivalent historical event histories.
- The historical policy start date makes due-period discovery relevant, but
  this run did not record a controlled missed-period outage/backlog duration
  or separately prove complete downtime catch-up.
- PostgreSQL 15 application workload was not run locally. Major-version
  compatibility is subject to final PR CI; the PostgreSQL 15 CI job on the
  preceding pushed commit does not replace a final-SHA result.

The machine handled the requested scale; no capacity numbers are inferred
beyond the observations above. These results are not a production SLO or a
claim that the required execute-path acceptance criteria have been met.
