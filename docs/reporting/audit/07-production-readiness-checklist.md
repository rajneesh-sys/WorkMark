# Phase 4A Production Readiness Checklist

## Status

| Gate | Status | Evidence/next action |
|---|---|---|
| Unauthorized disclosures | No defect reproduced; conditional | Repeat full role/tenant/export matrix in staging. |
| OOM/container restarts | **BLOCKED** | No peak heap/RSS or container load evidence. |
| Silent truncation | Pass for tested caps | Retest wide/Unicode rows and client disconnects. |
| Unexpected HTTP 500 | Not fully established | Exercise timeout, DB failure, library failure and delivery paths. |
| Heap <75% JVM maximum | **BLOCKED** | Measure with JFR/JMX/GC logs. |
| Container memory <80% limit | **BLOCKED** | Measure against actual Azure/container limit. |
| Normal API p95 degradation <=25% | **BLOCKED** | Run mixed traffic benchmark. |
| Stable repeated exports | **BLOCKED** | Sustained-run retained-heap and GC test. |
| Mandatory audit persistence | Pass for tested paths | Rehearse process interruption and DB outage operationally. |
| Safe concurrency rejection | Pass process-local tests | Validate replica aggregate behavior; do not call it global. |
| Critical/high findings | No confirmed disclosure | F4A-001 remains a HIGH release evidence blocker. |
| V18 migration | Testcontainers pass | Production-like backup/restore and rollback rehearsal required. |
| Dependency coverage | **BLOCKED** | OSS Index/NVD freshness and CVSS policy unresolved. |
| Azure capacity | **BLOCKED** | Obtain approved deployment resource and pool settings. |
| Audit retention | **BLOCKED** | 365-day value is not an enforcement mechanism. |

## Deployment constraints

Do not deploy this revision to production. Do not access live Azure or production databases as part of this audit. Preserve the existing V16/V17 reset rollout precautions. Treat an application rollback after V18 as a database compatibility exercise, not an image-only rollback.

## Recommended provisional defaults

Keep the documented row/byte/scope/concurrency defaults only as **staging starting points**. Do not raise them. A production default should be approved only after measuring the actual container and database headroom. The process-local concurrency limit must be described as per replica; tenant-global protection requires a separately justified distributed design.
