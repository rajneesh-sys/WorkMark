# GAP 4 Phase 3.3 - Final Acceptance Report

**Review date:** 2026-12-25
**Branch:** `feature/gap-4-phase-3-accrual-scheduler`
**PR:** [#13](https://github.com/rajneesh-sys/WorkMark/pull/13)
**Phase 3.3 source baseline:** `ea9171c16ed1a11ba30fb0c6e8fdf317357e626f`

## Executive decision

| Verdict | Decision | Reason |
|---|---|---|
| **A. Phase 3 development acceptance** | **NO-GO** | Separate-process tenant claim and claim recovery pass, and 1k/10k DRY_RUN workloads pass. Required ledger-transaction interruption, uncertain-commit retry, stale ledger-write fencing, independent lifecycle races, and execute-path application workload are not demonstrated. |
| **B. Phase 4 development** | **NO-GO** | Mandatory Phase 3 correctness and acceptance evidence remains outstanding and could affect holiday allocation interactions. Phase 4 work is not included or counted as completed. |
| **C. Production enablement** | **NO-GO** | Automatic allocation remains disabled; production execution, data access, deployment, and reconciliation apply were not performed. Separate security, operational, performance, reconciliation, and rollout approvals remain required. |

No newly observed product defect was confirmed by these acceptance runs. The
untested scenarios are acceptance gaps, not proof of correctness. No production
code, database migration, authorization gate, or allocation default was
changed in this continuation.

## Branch, PR, and CI state

- PR #13 was open, targeted `main`, and unmerged when checked.
- Checked PR head: `ea9171c16ed1a11ba30fb0c6e8fdf317357e626f`.
- CI run #125 for that exact pushed SHA completed successfully:
  `build-test (15)`, `build-test (17)`, and `dependency-scan` all succeeded.
  Publish and Azure deploy jobs were skipped, as expected for a pull request.
  Copilot review completed successfully.
- The remote PR check does not cover local changes until they are committed
  and pushed. **Final pushed-SHA CI status must be read from PR #13 after the
  final report commit; no pending job may be reported as passed.**
- The branch already contains the upstream `main` integration merge reported
  by the preceding Phase 3 work. No rebase, reset, force-push, merge of PR #13,
  or migration rewrite was performed here.

## Verification performed in this continuation

| Verification | Command / test | Environment | Result |
|---|---|---|---|
| Independent process claim/recovery | `.\gradlew.bat phase33ReplicaAcceptance --no-daemon --console=plain` | Isolated PostgreSQL 17.12; Windows; Java 21.0.13.1 | PASS, 1 test; two-/three-replica races, pre-commit claim rollback, post-commit claim survival, expired-lease takeover, stale renewal rejection |
| Application workload | `.\gradlew.bat phase33WorkloadAcceptance --no-daemon --console=plain` | Isolated PostgreSQL 17.12; three child application JVMs; DRY_RUN | PASS, 1 test; 1,000 and 10,000 employee workloads; zero ledger operations/entries |
| Flyway/Hibernate on fresh test DB | Spring test context in each acceptance run | PostgreSQL 17.12 | PASS; Flyway validated/applied V1-V28; Hibernate initialized |
| Acceptance runner syntax | PowerShell parser on `scripts/test-postgres.ps1` | Windows PowerShell | PASS |
| GitHub CI | CI run #125, exact SHA above | GitHub Actions | PASS on checked baseline SHA; final pushed SHA requires separate confirmation |
| Full local PostgreSQL 15/17 suites after this continuation | Not rerun locally | — | Pending final-SHA CI; do not infer from PG17-only acceptance runs |
| Local `bootJar`, Docker image build, Dependency-Check after this continuation | Not rerun locally | — | Baseline CI dependency scan passed; final-SHA CI is required |

The first local launch of the replica task omitted the required PostgreSQL
test environment variables and failed during test context initialization.
The isolated test DB variables were then supplied without exposing or
committing credentials, and the test passed. This was harness setup, not a
product failure.

## Concurrency and recovery findings

The test evidence records separate child OS process IDs and PostgreSQL backend
PIDs. In the successful two-process race, Java PIDs 8844 and 26052 used
PostgreSQL backend PIDs 415 and 416 (parent backend PID 404); exactly one
worker claimed the tenant. In the three-process race, Java PIDs 18500, 11888,
and 8872 used backend PIDs 438, 437, and 451; exactly one worker claimed the
tenant. Claim output backend IDs were asserted to match each worker's
independent connection.

Forced termination before claim commit rolled back the lease; forced
termination after claim commit preserved the lease; after expiry another JVM
took ownership; the old owner could not renew. The full scenario matrix and
actual process identifiers are recorded in
[`PHASE_3_3_INDEPENDENT_CONCURRENCY_ACCEPTANCE.md`](./PHASE_3_3_INDEPENDENT_CONCURRENCY_ACCEPTANCE.md).

This evidence is deliberately bounded: no process was killed inside an
accrual ledger transaction or after ledger commit but before acknowledgement;
no stale worker attempted a ledger write; no database connection interruption
or uncertain ledger commit was injected; and deferred-release/carry/expiry or
company/employee/policy/approval races were not run across processes.
Therefore, zero duplicate credits has **not** been proven by this continuation.

## Application workload summary

| Dataset | Scheduler elapsed | Employees/s | Proposals | Query calls | Ledger delta | Max child heap peak |
|---|---:|---:|---:|---:|---:|---:|
| 1,000 employees; tenants 100/300/600 | 37.288 s | 26.82 | 3,600 | 61,958 | 0 operations / 0 entries | 130,220,352 bytes |
| 10,000 employees; tenants 100/900/9,000 | 420.747 s | 23.77 | 36,000 | 617,169 | 0 operations / 0 entries | 127,211,184 bytes |

The benchmark uses the actual scheduler service and PostgreSQL transactions
in `DRY_RUN`; it is not a benchmark of execute-mode ledger throughput. Query
counts include harness calls, transaction ages and lock waits are sampled
rather than exact transaction-duration measurements, and CPU measurements
are child-process CPU time rather than host utilization. The largest tenant
took 420.338 seconds in the 10k run versus 11.056 seconds for the smallest.
This shows scale-dependent duration but not fairness under repeated passes or
tenant contention. Full data composition, detailed measurements, and
limitations are in
[`PHASE_3_3_APPLICATION_PERFORMANCE_REPORT.md`](./PHASE_3_3_APPLICATION_PERFORMANCE_REPORT.md).

## Security and safety

- Automatic allocation remains `DISABLED` by default; the global rollout
  gate remains false and test runs explicitly used `DRY_RUN`.
- No production environment variable, tenant setting, policy, or database
  gate was changed to enable execution.
- Tests used only synthetic data in an isolated test database.
- No deployment, Azure production access, reconciliation apply, or production
  data access occurred.
- The preceding pushed commit's dependency scan passed its CVSS 7.0 gate with
  zero reported vulnerabilities across 176 dependencies. Final-SHA scan must
  still complete before any acceptance decision.
- OSS Index was unavailable in the prior local scan because Sonatype
  credentials were not available; the successful configured Dependency-Check
  job is not evidence that this external source was queried.
- The acceptance worker emitted process/backend identifiers and result
  counters only; test evidence contains synthetic UUIDs. Test credentials
  were read from the isolated container environment and are not committed.

## Original 18-gap inventory and progress

- **Closed:** G01, G02, G13, G18 (4 of 18).
- **Open:** G03–G12 and G14–G17 (14 of 18). G04–G06 now have substantial
  implementation, but are not acceptance-closed due to the missing
  execute/recovery and independent lifecycle evidence above.
- Phase 4 holiday gaps G07–G09 and Phase 5 UI gaps G10–G11 remain deferred
  and are not counted as Phase 3 completions.
- Existing 34-checkpoint progress score: **64.7%** (15 complete, 14 partial,
  4 missing, 1 regression). This is not a release-readiness metric.

Detailed requirement-to-code/test evidence is in
[`PHASE_3_REQUIREMENTS_TRACEABILITY.md`](./PHASE_3_REQUIREMENTS_TRACEABILITY.md).
The operational repeatability instructions are in
[`PHASE_3_OPERATIONAL_RUNBOOK.md`](./PHASE_3_OPERATIONAL_RUNBOOK.md).

## Exact remaining work for GO

1. Add controlled multi-JVM failure injection during an accrual ledger
   transaction and after commit/before acknowledgement; assert rollback or
   idempotent retry, no duplicate ledger credit, and no lost eligible
   entitlement.
2. Prove stale-worker ledger mutations are fenced after takeover and test
   database connection interruption and uncertain-commit retry.
3. Run independent-process concurrent deferred release, carry-forward,
   expiry, company suspension, employee deactivation, policy publication,
   leave approval, and accrual processing with tenant/provenance invariants.
4. Extend workload data to exercise mixed policy versions, controlled missed
   period backlogs, lifecycle events, carry/expiry and deferred entitlement;
   compare timely vs delayed histories and add execute-path measurements in
   an isolated test DB without changing production gates.
5. Record exact transaction duration percentiles, wait durations, system
   resource utilization, retry/conflict counts, and fairness across repeated
   competing tenant workloads; do not substitute sampled snapshots for exact
   measurements.
6. Verify full PostgreSQL 15 and 17 suites, migrations/schema, build, image,
   dependency scan, and GitHub CI on the final pushed commit. Keep PR #13 open
   and unmerged pending independent review.

**Final recommendation: NO-GO for Phase 3 completion, NO-GO for Phase 4
development, and NO-GO for production enablement.** Production activation
requires separate security, operational, performance, reconciliation, and
rollout approvals even after Phase 3 development acceptance.
