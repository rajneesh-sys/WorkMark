# Phase 4A Database and Migration Audit

## Migration status

The checkout contains V1 through V18. V18 creates `report_export_audit_events`, tenant-scoped actor foreign keys, uniqueness by request/event, company-time and request indexes, and an UPDATE/DELETE trigger ([V18__report_export_audit.sql:1](../../src/main/resources/db/migration/V18__report_export_audit.sql#L1)).

The full suite passed the fresh migration and populated V17-to-V18 upgrade test. The test verifies cross-tenant actor rejection and ordinary UPDATE/DELETE rejection ([MigrationTenantIntegrityTest.java:38](../../src/test/java/com/workmark/database/MigrationTenantIntegrityTest.java#L38)). This is not a production backup/restore, checksum, mixed-version or rollback rehearsal. Flyway forward migration does not automatically roll back when the application image is reverted.

## Query review

Reporting queries use parameter binding, tenant/company predicates on joins, scoped employee relations before aggregation, deterministic allowlisted ordering and bounded page/export rows ([ReportingService.java:433](../../src/main/java/com/workmark/reporting/ReportingService.java#L433)). Existing documentation records isolated synthetic PostgreSQL plans, but those were warm-cache single runs and not production-like.

No representative `EXPLAIN (ANALYZE, BUFFERS)` evidence was produced in this audit for maximum export scopes, manager skew, count-plus-page queries, concurrent exports, timeout behavior or connection pressure. No additive index is recommended from the available evidence.

## Findings

### F4A-004 — MEDIUM — V18 rollback and production migration evidence incomplete

**Confidence:** High.  
**Evidence:** V18 is additive and tested on fresh/populated test schemas, but no authorized staging backup/restore, checksum validation, old-application/new-schema compatibility, lock-duration or rollback rehearsal was available.  
**Impact:** Reverting the application image alone may leave the database at V18; failure recovery could lose writes or leave audit/application compatibility unresolved.  
**Release block:** Yes.  
**Remediation/tests:** On a sanitized V17-like backup, rehearse V18 upgrade, verify `flyway_schema_history`, audit constraints/indexes, application startup and representative requests. Rehearse restore with the prior compatible image and explicitly document writes lost since backup. Do not edit historical migrations.

## Required database evidence

Capture parameterized plans and timings for all report/export families with realistic tenant cardinality and skew, including rows scanned/returned, buffers, sort/temp usage, statement timeout, transaction duration, pool usage and concurrent writes. Validate indexes before proposing V19. Audit growth and retention/archival must be included in backup and restore tests.
