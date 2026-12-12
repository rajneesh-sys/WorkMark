# Phase 4A Performance and Memory Audit

## Implemented resource controls

* CSV rows default to 50,000; XLSX rows default to 25,000.
* Scope is capped at 50,000 employees.
* Output is held in a fixed-size in-memory `ExportBuffer`, default 8 MiB.
* Query timeout is set to 30 seconds and JDBC statements set fetch size/query timeout.
* Global and per-tenant concurrency are process-local and default to two.
* The container configuration declares 1 CPU and 768 MiB memory ([docker-compose.yml:68](../../docker-compose.yml#L68)).

The output cap is enforced while writing, before response commitment, but allocation of the fixed buffer and POI/workbook intermediates occurs before the final size outcome. The `ExportProperties` startup check is not a measurement-based heap budget.

## Available benchmark evidence

Existing documentation reports one synthetic single-tenant Testcontainers/MockMvc observation for 25,000 short directory rows: CSV 2,014,293 bytes in 2,209 ms and XLSX 1,417,961 bytes in 3,661 ms; a later repeat observed 1,106 ms and 1,523 ms. These are single requests, short values and no heap/RSS/GC measurements.

No reproducible evidence was found for:

* 1,000/10,000/50,000 CSV and 1,000/10,000/25,000 XLSX datasets;
* two maximum-size concurrent exports, mixed formats, three-plus requests or sustained repetition;
* wide rows, long strings, Unicode/high-cardinality data, slow clients or disconnects;
* normal API latency degradation, database pool utilization, container restarts or CPU/thread saturation;
* JFR/JMX/GC logs, peak/retained heap, allocation rate or process RSS.

Therefore the provisional acceptance targets (heap <75% JVM maximum, container <80% limit, no OOM/restarts, normal API p95 degradation <=25%) are **unverified**, not passed.

## Required reproducible test protocol

Use an isolated PostgreSQL 15/17 Testcontainers or sanitized staging database. Record dataset cardinality/skew, JVM version and flags, container CPU/memory, pool sizes, cold/warm state and concurrency. Run:

```powershell
.\gradlew.bat test --no-daemon --rerun-tasks
```

For capacity, use a dedicated load harness against the export and normal read endpoints; capture p50/p95/p99, throughput, status failures, query timeouts, heap/allocation/GC, process RSS, CPU, threads and database connections. Do not use final file size as a memory proxy. Repeat after any limit change.

## Findings

**F4A-001 (HIGH):** capacity and memory safety are not release-proven. The implementation’s controls are useful, but the available measurements cannot establish safe defaults for the declared container. Three or more simultaneous requests are expected to reject at process-local capacity, but cross-replica behavior is unmeasured.

## Operational observations

The limiter is an in-process `HashMap` and does not coordinate Azure replicas ([ExportLimiter.java:15](../../src/main/java/com/workmark/reporting/ExportLimiter.java#L15)). A per-process limit of two can become two per replica. Do not describe it as a tenant-global control. Slow-client delivery occurs after generation and revalidation, so database transactions are not held during response delivery; client disconnect behavior is only test-level evidence.
