# Phase 4A Remediation Plan and Phase 4B Proposal

## Priority 0 — release evidence

1. Build a sanitized production-like benchmark dataset with realistic tenant skew, long/Unicode values and high-cardinality departments/employees.
2. Measure CSV at 1,000/10,000/50,000 rows and XLSX at 1,000/10,000/25,000 rows, one/two/three-plus concurrent, mixed formats and sustained repetition.
3. Capture request percentiles, throughput, row/byte failures, heap/allocation/GC, RSS/container memory, CPU, threads, pool connections, query timings and ordinary API p95.
4. Re-run with actual Azure Container Apps CPU/memory, replica min/max/concurrency and PostgreSQL pool/connection limits. Record values; do not infer them from this repository.
5. Run representative `EXPLAIN (ANALYZE, BUFFERS)` plans and propose V19 only if measured workload justifies an additive index.

## Priority 1 — audit and operations

1. Define and approve retention ownership, archival/deletion mechanism, least-privilege database access, monitoring, backup and restore behavior for the 365-day policy.
2. Add reconciliation/alerting for incomplete export audit lifecycles after process interruption, without claiming client receipt from server flush.
3. Complete dependency analyzer coverage, current advisory review and CVSS policy; retain scan artifacts on failure.
4. Rehearse fresh V1-V18 migration, populated V17-to-V18 upgrade, Flyway validation/checksum, backup/restore and compatible old-image/new-schema behavior on sanitized staging.

## Priority 2 — regression hardening

Add focused tests for maximum realistic value widths, all formula-prefix/control variants, query timeout and connection failure, cancellation/slow clients, process interruption, audit retention procedure, multi-replica concurrency assumptions and OpenAPI response/header conformance.

## Phase 4B proposal

Phase 4B may implement only approved remediations after the evidence review:

* measured export limits and observability;
* additive migration(s) only when supported by query plans;
* reviewed retention/archival mechanism;
* dependency/CI policy changes;
* regression tests for newly evidenced defects.

Do not add Redis, Kafka, distributed locks, payroll metrics, attendance percentages, exit trends, leave utilization or other deferred business functionality without a separate requirement and security review. Do not modify V1-V18 historical migrations.

## Exit criteria

Return to Phase 4A for a final sign-off only after all blocked checklist rows are supported by reproducible staging evidence, no unresolved critical/high security findings remain, the backup/rollback plan is rehearsed, and explicit release approval is granted.
