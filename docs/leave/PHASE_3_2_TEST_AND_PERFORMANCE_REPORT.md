# WorkMark GAP 4 - Phase 3.2 Test and Performance Report

## Database verification

| Verification | Result |
|---|---|
| PostgreSQL 17 | PASS - 364 tests, 46 suites, zero failures/errors/skips |
| PostgreSQL 15 | PASS - 364 tests, 46 suites, zero failures/errors/skips |
| Flyway clean upgrade through V28 | PASS |
| Hibernate schema validation | PASS |
| `bootJar` | PASS |
| Added FEFO/deferred/lease coverage | PASS |

## Synthetic keyset performance

PostgreSQL 17-equivalent local container, 10,000 synthetic employee rows:

| Case | Execution | Shared buffers |
|---|---:|---:|
| Before composite keyset index | 1.452 ms | 73 |
| With `(company_id, id)` index | 0.154 ms | 4 |

This is a bounded synthetic probe, not a production-capacity claim. Memory, throughput,
multiple-worker lock contention and a reproducible 1,000/10,000-employee application workload
remain Phase 3.3 acceptance work.
