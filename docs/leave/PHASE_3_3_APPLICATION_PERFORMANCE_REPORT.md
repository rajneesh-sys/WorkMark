# WorkMark GAP 4 - Phase 3.3 Application Performance Report

## Achieved evidence

The final PostgreSQL 15 and 17 suites are application-context integration suites, but this
phase did not provide a reproducible full 1,000/10,000-employee application scheduler process
benchmark. The bounded synthetic database keyset workload remains the only scale evidence.

## Synthetic keyset measurements

PostgreSQL local container, 10,000 synthetic employee rows:

| Case | Execution | Shared buffers |
|---|---:|---:|
| Composite keyset without `(company_id,id)` index | 1.452 ms | 73 |
| Composite keyset with `(company_id,id)` index | 0.154 ms | 4 |

## Target scale status

- 1,000 employees: not measured as an application scheduler workload.
- 10,000 employees: keyset-only 10,000-row probe measured.
- Multiple companies: only bounded synthetic tenant claim test coverage.
- Mixed policy configurations: covered by unit/calculation tests, not a large workload.
- Concurrent workers: real PostgreSQL transaction test, no OS/container replicas.
- Missed-period backlog: discovery unit coverage only.
- Heap/CPU/lock wait/transaction duration: not measured in this environment.

These limitations are release blockers for the acceptance level requested. They must not be
interpreted as evidence of production throughput or capacity.
