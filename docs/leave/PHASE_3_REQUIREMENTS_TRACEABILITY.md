# WorkMark GAP 4 - Phase 3 Requirement Traceability

| Requirement | Status | Evidence |
|---|---|---|
| Three explicit modes | Implemented | `LeaveAccrualProcessingMode` and gate |
| Default disabled | Implemented | Scheduler properties and V25/V26 defaults |
| Global and tenant fail closed | Implemented | `LeaveAccrualExecutionGate` |
| Company lifecycle gate | Implemented | Tenant processor and archive disable hook |
| Employee reconciliation gate | Implemented | Existing eligibility repository and employee processor |
| Department/UNPAID eligibility | Implemented | Scope filtering and UNPAID exclusions |
| Monthly/quarterly/annual/upfront | Implemented | Due-period discovery and existing calendar |
| Leap-year/local-date periods | Implemented | Existing calendar and discovery tests |
| Stable paging and bounded batches | Implemented | Tenant leases and employee keyset methods |
| Existing proration reuse | Implemented | `LeaveEntitlementCalculator` |
| Stable ledger idempotency | Implemented | Existing operation key and unique DB operation key |
| Concurrent replica protection | Partial | Separate JVM races prove unique atomic tenant claim; independent stale ledger-write/duplicate-credit proof remains |
| Downtime catch-up | Partial | Chronological discovery and lookback flag; expiry/carry orchestration incomplete |
| Carry-forward/expiry FEFO | Existing foundation; orchestration incomplete | Existing ledger lot model and `LeaveAccrualLedgerService` |
| Retry classification/backoff | Implemented | Failure classifier and tenant claim state |
| Metrics and audit items | Implemented | Micrometer metrics and append-only run items |
| PostgreSQL 15/17 migration verification | Implemented | Migration suite and full matrix |
| Entitlement provenance | Implemented | V27 operation source and database source/type trigger |
| FEFO with stable tie-break | Implemented | Open-credit-lot query and PostgreSQL allocation coverage |
| Expiry before balance mutation | Implemented | Ledger mutation guards and delayed-expiry integration test |
| Carry-forward year transition | Implemented | Existing ledger carry service invoked from employee lifecycle orchestration |
| Deferred entitlement release | Implemented | V28 lot model, FEFO release, expiry and atomic ledger credit |
| Atomic tenant claim | Implemented | CTE `FOR UPDATE SKIP LOCKED` claim/update/returning; 2/3 independent-JVM PostgreSQL races pass |
| Independent OS/container replicas | Partial | Child application JVMs have distinct OS PIDs and PostgreSQL backend PIDs; claim scope only |
| Worker interruption at commit boundaries | Partial | Claim rollback before commit and claim survival/takeover after commit pass; ledger interruption/uncertain commit not tested |
| 1,000/10,000 app-level workload | Partial | Actual scheduler service evaluated 1k/10k synthetic employees in DRY_RUN; execute-path throughput not measured |
| Production execute capability | Blocked | API reject and V25 false gate |

**Overall Phase 3 status:** Phase 3.3 completion is NO-GO pending independent
ledger-transaction/recovery and execute-path workload evidence; production
enablement remains NO-GO.

## Phase 3.3 acceptance evidence (2026-12-25)

The commands below were run on Windows from the backend repository root with
`WORKMARK_TEST_POSTGRES_URL`,
`WORKMARK_TEST_POSTGRES_USERNAME`, and
`WORKMARK_TEST_POSTGRES_PASSWORD` set for an isolated PostgreSQL 17.12
container. Test-only credentials are not included here. The process and
workload tasks are deliberately opt-in and are excluded from the default
Gradle `test` task because the workload takes several minutes.

| Acceptance criterion | Test / command | Expected | Observed / result | Evidence and limitation |
|---|---|---|---|---|
| Independent replicas use isolated processes and PostgreSQL sessions | `MCP-2`, `MCP-3`; `.\gradlew.bat phase33ReplicaAcceptance --no-daemon --console=plain` | Each child has a unique OS PID/backend PID; same-tenant contention yields one claim | PASS for 2 and 3 replicas; the assertion ties each claim's backend PID to that worker process | [`PHASE_3_3_INDEPENDENT_CONCURRENCY_ACCEPTANCE.md`](./PHASE_3_3_INDEPENDENT_CONCURRENCY_ACCEPTANCE.md); claim-only, not ledger-write safety |
| Claim transaction rollback on abrupt pre-commit death | `MCP-PRECOMMIT-KILL`; same command | Uncommitted claim is rolled back and can be recovered | PASS; lease absent after force-killing the blocked worker | Does not kill during an accrual ledger transaction |
| Committed claim recovery and lease takeover | `MCP-POSTCOMMIT-KILL`, `MCP-TAKEOVER`; same command | Committed claim survives process death; expired lease can be taken by another run | PASS | Does not simulate uncertain ledger commit |
| Stale worker fencing | `MCP-STALE-RENEW`; same command | Stale owner cannot renew or displace current owner | PASS for renewal only; stale ledger mutation was not attempted | Accrual/carry/expiry/deferred-release stale-write acceptance remains open |
| 1,000 and 10,000 employee scheduler workload | `WL-1K`, `WL-10K`; `.\gradlew.bat phase33WorkloadAcceptance --no-daemon --console=plain` | Real application services and PostgreSQL transactions process synthetic tenant data at target scale | PASS for DRY_RUN evaluation after latest execution; no ledger operations or entries were added | [`PHASE_3_3_APPLICATION_PERFORMANCE_REPORT.md`](./PHASE_3_3_APPLICATION_PERFORMANCE_REPORT.md); not execute-path throughput or duplicate-prevention evidence |
| Dry-run safety | `WL-1K`, `WL-10K`; same workload command | No entitlement/ledger postings or employee cursor advancement; scheduler run/audit and claim coordination writes are expected | PASS for zero posted operations, zero operation/entry deltas, and no employee cursor / EXECUTE mode mutation | Synthetic workload has no existing lifecycle lots; completion-state mutation is not independently asserted by this workload test |
| PostgreSQL 15/17 regression and current CI | CI workflow for exact `ea9171c16ed1a11ba30fb0c6e8fdf317357e626f` | Both database jobs and dependency scan succeed | PASS on that pushed SHA; later local-only test/doc changes are not covered until the final pushed SHA has checks | PR #13 was open and targeted `main`; final-SHA CI is a release gate |
| Ledger transaction interruption and retry idempotency | No independent-process test in this run | No duplicate credit/operation, no lost entitlement, and safe retry after uncertain commit | NOT VERIFIED | Phase 3.3 blocker |
| Concurrent deferred release, carry-forward and expiry | No independent-process test in this run | One lifecycle operation per source/period; FEFO/provenance preserved | NOT VERIFIED | Existing PostgreSQL service tests are not separate JVM race evidence |
| Database connection interruption and safe backlog restart | No failure injection in this run | Rollback/recovery without lost eligible work or stale writes | NOT VERIFIED | Phase 3.3 blocker |
| Concurrent company suspension, employee deactivation, policy publication, leave approval and accrual | No multi-process lifecycle-race test in this run | Eligibility and tenant gates serialize safely with accrual | NOT VERIFIED | Phase 3.3 blocker |

**Acceptance summary:** the claim/recovery subset and target-size dry-run
workloads are demonstrated. Ledger commit-boundary recovery, stale ledger
write fencing, cross-process lifecycle races, and execute-path workload
behavior are not demonstrated. These missing criteria prevent Phase 3 GO.
