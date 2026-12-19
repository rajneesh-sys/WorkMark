# Spring Boot 4.2.1 Pre-Migration Baseline

Captured before the Spring Boot migration on the dedicated branch
`migration/spring-boot-4.2.1`.

## Repository state

| Item | Baseline |
|---|---|
| Backend repository | `Workmark-Backend-proj` |
| Branch before migration | `feature/bulk-employee-import` |
| Pre-migration HEAD | `7e3a62b7a145da78bfe7cf33d827df22cd581100` (`Harden employee import state and limits`) |
| Migration branch | `migration/spring-boot-4.2.1` |
| Worktree at branch creation | Already dirty. Existing GAP 1/2/3 and GAP 4 work was carried forward unchanged; 25 tracked files had 723 insertions / 33 deletions, with additional untracked Phase 1/2 source, tests, additive V22/V23 migrations, and reports. HEAD alone is not the complete pre-migration snapshot. |
| Frontend repository | `Workmark-UI-proj`, branch `feature/bulk-employee-import`, HEAD `19f86e3c860a6197ca1267295d6780552da01f43`; clean at inspection. No frontend code changes are planned. |

Pending worktree changes cover employee import/onboarding, password
activation/reset and transactional email outbox, tenant migration/security,
holiday management, reporting, leave ledger, and the Phase 1/2 accrual model.
The migration must preserve those changes and their integration tests; do not
revert or split dependent files from the worktree.

## Dependency versions before migration

| Component | Resolved baseline |
|---|---|
| Java toolchain | 21 |
| Gradle wrapper | 8.14.3 |
| Spring Boot Gradle plugin / BOM | 3.5.16 |
| Spring Framework | 6.2.19 |
| Spring Security | 6.5.11 |
| Spring Data JPA | 3.5.13 |
| Hibernate ORM | 6.6.53.Final |
| Jackson | 2.21.10 |
| Flyway | 11.7.2 |
| PostgreSQL JDBC | 42.7.15 |
| Tomcat | 10.1.63 |
| Springdoc UI starter | 2.8.17 |
| Swagger UI WebJar / bundled DOMPurify | 5.36.0 / 3.4.17 |
| JJWT | 0.12.6 |
| Apache POI OOXML | 6.0.0 |
| Commons CSV | 1.14.1 |
| Testcontainers declarations / resolved modules | 1.21.3 / 1.21.4 |
| docker-java / shaded transport libraries | 3.4.2 / HttpClient 5.0.3, HttpCore and HttpCore H2 5.0.2 |
| JUnit Jupiter / Mockito | 5.12.2 / 5.17.0 |
| Dependency-Check Gradle plugin | 12.2.2 |

## Test and security baseline

- Forced `.\gradlew.bat test --rerun-tasks --no-daemon`: **331 tests,
  0 failures, 0 errors, 0 skipped**. The baseline includes the existing
  Testcontainers PostgreSQL integration, migration, ledger concurrency,
  authentication/authorization, employee onboarding/import, holiday, and
  reporting tests. Existing deprecation/unchecked compiler warnings remain.
- Forced `.\gradlew.bat dependencyCheckAnalyze --rerun-tasks --no-daemon`:
  report generated, then expected failure at the unchanged CVSS 7.0 gate.
  Result: **273 artifact/CVE matches, 28 unique CVEs**; severity counts
  **7 Critical, 11 High, 9 Medium, 1 Low**. Production contributes
  246 matches / 25 unique CVEs; test-only dependencies add 27 matches /
  3 unique CVEs. No suppressions were introduced.
- Test-only findings include CVE-2026-54399 and CVE-2026-54428 in shaded
  HttpCore/H2 5.0.2, and CVE-2026-64607 in shaded HttpClient 5.0.3 inside
  `docker-java-transport-zerodep:3.4.2`.
- Runtime includes Swagger UI 5.36.0, whose bundled DOMPurify 3.4.17 is
  flagged for CVE-2026-140391 and CVE-2026-144292.
- The Spring Framework/Security/Data JPA findings are on the current
  versions listed above. The scan is not a clean baseline and the CVSS gate
  is intentionally not weakened.
- The NVD timestamps and complete scan findings are in the generated
  `build/reports/dependency-check-report.json` and HTML report at the baseline
  point. The full vulnerability-to-fix mapping is in
  [Phase 2.3 feasibility](./PHASE_2_3_FRAMEWORK_UPGRADE_FEASIBILITY_REPORT.md).

No Flyway migration was applied to production. V22/V23 remain additive and
must remain unchanged. The frontend repository does not call Swagger UI; its
REST integration remains through the existing `/api/v1` contracts.
