# Phase 4A Security Audit

## Scope and authentication

`JwtAuthenticationFilter` reloads the account and checks token version and current validity ([JwtAuthenticationFilter.java:30](../../src/main/java/com/workmark/security/JwtAuthenticationFilter.java#L30)). `JwtService` verifies signature, issuer, audience and expiration ([JwtService.java:45](../../src/main/java/com/workmark/security/JwtService.java#L45)). Reporting derives tenant identity from `CurrentUser`; request tenant selectors are not accepted.

The reporting service applies tenant and employee predicates before joins, grouping, counts and pagination ([ReportingService.java:433](../../src/main/java/com/workmark/reporting/ReportingService.java#L433)). Company Admin/HR are tenant scoped, managers are current direct reports, employees are self scoped, and Super Admin is denied. Explicit inaccessible IDs return the scoped not-found result. Existing tests exercise two tenants, manager reassignment, inactive history, company/account changes and Super Admin denial.

## Export lifecycle

The lifecycle records REQUESTED and STARTED before generation, generates into a bounded buffer, records GENERATED, revalidates the JWT/account/company/role and each initially scoped employee, then sets response headers and delivers. The revalidation is set-based and fails closed on authorization/database errors ([ReportExportService.java:34](../../src/main/java/com/workmark/reporting/ReportExportService.java#L34), [ExportAuthorization.java:27](../../src/main/java/com/workmark/reporting/ExportAuthorization.java#L27)).

The first byte is deliberately written before DELIVERY_STARTED is persisted; if that mandatory event fails, delivery stops and the result is partial. Already transmitted bytes cannot be recalled. The tests document this accepted residual race ([ReportingIntegrationTest.java:749](../../src/test/java/com/workmark/reporting/ReportingIntegrationTest.java#L749)).

## File security

CSV values are neutralized when a formula prefix follows whitespace, controls or format characters ([ExportWriter.java:68](../../src/main/java/com/workmark/reporting/ExportWriter.java#L68)). XLSX cells are typed as strings for nonnumeric values and the test rejects formula cells. The writer uses `DeferredSXSSFWorkbook.writeAvoidingTempFiles` ([ExportWriter.java:88](../../src/main/java/com/workmark/reporting/ExportWriter.java#L88)). This is supported by a test that replaces POI's temp-file strategy; it is not a full third-party/library filesystem audit.

Response metadata includes `no-store`, `nosniff`, fixed filenames and only `Content-Disposition`/`X-Export-Request-Id` CORS exposure ([ReportExportService.java:64](../../src/main/java/com/workmark/reporting/ReportExportService.java#L64), [SecurityConfiguration.java:95](../../src/main/java/com/workmark/security/SecurityConfiguration.java#L95)). Reasons, comments, tokens and report contents are not written to V18 audit rows.

## Findings

### F4A-001 — HIGH — Capacity and memory safety are not release-proven

**Confidence:** High.  
**Evidence:** Each export allocates an `8 MiB` default byte array immediately ([ExportBuffer.java:14](../../src/main/java/com/workmark/reporting/ExportBuffer.java#L14)); XLSX additionally allocates POI workbook structures ([ExportWriter.java:88](../../src/main/java/com/workmark/reporting/ExportWriter.java#L88)). The startup heuristic is only a coarse formula ([ExportProperties.java:41](../../src/main/java/com/workmark/reporting/ExportProperties.java#L41). The repository has no JFR/JMX/GC/RSS measurements for maximum-size exports.  
**Impact:** A final file below the cap can still create materially larger transient heap and CPU pressure; concurrent exports can exhaust the container or degrade ordinary requests.  
**Release block:** Yes. This is an evidence blocker, not an observed OOM.  
**Remediation/tests:** Run controlled 50,000-row CSV and 25,000-row XLSX tests with realistic Unicode/wide values at one, two and three concurrent requests. Capture heap/RSS/GC/CPU and normal API p95; set limits from measured headroom.

### F4A-002 — MEDIUM — Audit retention is policy-only

**Confidence:** High.  
**Evidence:** `auditRetentionDays` is validated but never used for deletion or archival ([ExportProperties.java:33](../../src/main/java/com/workmark/reporting/ExportProperties.java#L33)); V18 creates an indexed append-only table ([V18__report_export_audit.sql:1](../../src/main/resources/db/migration/V18__report_export_audit.sql#L1)).  
**Impact:** Audit rows grow without bound, eventually increasing storage, index and query/backup cost.  
**Release block:** Yes until an operational retention owner, capacity forecast and approved cleanup/archival procedure exist. Do not add destructive cleanup in Phase 4A.  
**Remediation/tests:** Define a separately reviewed retention job or DBA procedure, least-privilege access, monitoring and restore behavior; test it against synthetic rows.

### F4A-003 — MEDIUM — Dependency vulnerability coverage is incomplete

**Confidence:** High.  
**Evidence:** The build scans only `runtimeClasspath` ([build.gradle.kts:54](../../build.gradle.kts#L54)); the local scan explicitly disabled Sonatype OSS Index because credentials were unavailable and has no configured CVSS failure threshold.  
**Impact:** “Zero findings” does not establish zero vulnerabilities or complete transitive supply-chain coverage.  
**Release block:** Yes until the accepted analyzer/data-source limitation is reviewed and a vulnerability policy is applied.  
**Remediation/tests:** Run with current NVD data and approved OSS Index/Guide credentials in CI, review Apache POI/Commons CSV advisories, and enforce an agreed severity threshold without disabling analyzers.

## No confirmed bypasses

The reviewed tests and SQL did not reproduce cross-tenant leakage, former-direct-report access, aggregate scope expansion, expired/revoked-token acceptance, formula execution, or ordinary audit mutation. Privileged database DDL/TRUNCATE remains outside the application trigger’s protection and must be governed by database privileges.
