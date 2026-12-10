# Proposed implementation phases and release gates

Phase 0 is conditionally approved, Phases 1 and 2 conditionally accepted, and Phase 3 authorized. The reporting-specific inactive-record decision is recorded in [RBAC](05-rbac-and-tenant-security.md). Phase 4 needs separate approval. Do not deploy, modify Azure, push or merge without separate explicit approval.

## Phase 1: bounded read-only reporting foundation

Implement security-derived scoped relation, typed validation, scalar/group projections, current workforce summaries and joining-date trend, recorded attendance and leave lists/summaries. Keep existing APIs unchanged. Configurable reporting defaults are 366 inclusive days, page size 20 and maximum 100. Deliver tests for role/tenant predicates including counts, current attribution, timezones and response contract; document OpenAPI and README. Use existing indexes initially and measure plans. No schema change assumed. Gate: all targeted tests, full regression suite, scoped PostgreSQL integration tests and API/security review pass; only supported metrics are exposed. Pending/upcoming, balances, turnaround, exports and export audit remain outside Phase 1.

## Phase 2: leave coverage and data quality

Implemented scoped upcoming and pending cohorts, pending age with unknown-history coverage, current-department/type groupings and employee-grouped leave summary. Existing status/type/department/start-month reports are reused. New balance, utilization and turnaround reports are deferred pending validated legacy coverage and business definitions; existing ledger APIs are unchanged. Synthetic plans and focused PostgreSQL tests are documented, but production-like performance, event coverage and full security review remain release gates.

## Phase 3: audited, bounded exports

Approve export audience, content, format library, audit schema, retention cleanup design, snapshot/revocation semantics, size and operational budgets. Defaults are 50,000 CSV rows, 25,000 XLSX rows and 365 days audit retention; validate against measured performance. Add additive audit migration and controlled CSV/XLSX generation, shared row scope and filter validation. No automatic destructive cleanup until reviewed. Require init-audit success before output, safe text and no sensitive fields. Gate: formula injection tests, multi-tenant and reassignment tests, disconnect/crash and audit-failure tests, cap/timeout/temp-file tests, dependency review, migration and rollback rehearsal. No payroll-ready claim.

Phase 3 implementation adds V18 and memory-only exports; see [contract](04-api-contract.md). Release gates above remain open unless supported by recorded evidence, especially production-like performance, dependency review, privileged database access and staging rehearsal.

## Phase 4: performance, rollout readiness and explicit release approval

Benchmark sanitized production-like sizes and tenant skew. Add only measured indexes with versioned migration and assessed locking/rollback plan; verify `EXPLAIN (ANALYZE, BUFFERS)` with actual parameters. Run all tests, migration fresh/populated upgrade, backup/restore and mixed-version staging rehearsal, test timeout/load/export limits. Produce deployment/rollback runbook, frontend integration and monitoring. Require separate approval to deploy.

## Separate future prerequisites, not implicitly approved

Effective-dated employee status, join/exit, department/manager and timezone histories; shifts/work schedules, holidays, employment eligibility, half-day allocation and payroll policies. These require data ownership, audit, import, temporal correctness, access and migration design before attendance percentage, absenteeism, missing check-in, historical trends or payroll-ready summaries can be enabled. Existing historical information cannot be reliably reconstructed from current `updated_at`.

## Per-phase deliverable

Report implemented features; files; database changes and rollback compatibility; API contracts; tenant/RBAC/security impacts; actual test commands/results; known limitations; frontend integration; remaining risks and next approvals. Update README and static/dynamic OpenAPI as applicable. Never disable tests or weaken controls to satisfy a gate.
