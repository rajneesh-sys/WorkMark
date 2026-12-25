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
| Concurrent replica protection | Partial | Tenant leases and ledger uniqueness; full replica test remaining |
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
| Atomic tenant claim | Implemented | CTE `FOR UPDATE SKIP LOCKED` claim/update/returning and PostgreSQL replica test |
| Independent OS/container replicas | Not evidenced | Separate-process worker harness not available |
| Worker interruption at commit boundaries | Not evidenced | Transaction rollback/uncertain outcome tests remain incomplete |
| 1,000/10,000 app-level workload | Partial | 10,000-row keyset probe only; no application scheduler benchmark |
| Production execute capability | Blocked | API reject and V25 false gate |

**Overall Phase 3 status:** development complete for disabled/dry-run scope; production
enablement and complete carry-forward/expiry orchestration remain NO-GO.
