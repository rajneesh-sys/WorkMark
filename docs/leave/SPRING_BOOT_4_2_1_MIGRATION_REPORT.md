# Spring Boot 4.2.1 migration and test-transport report

> Remediation update: the Testcontainers transport was subsequently removed
> and replaced with ephemeral PostgreSQL services. Current results are in
> [the test-transport remediation report](./PHASE_2_1_TEST_TRANSPORT_REMEDIATION_REPORT.md).

## Executive summary

The approved Spring Boot 4.2.1 migration is implemented on
`migration/spring-boot-4.2.1`. Java 21, the existing APIs, authentication,
authorization, tenant isolation, and Flyway history are preserved. The
migration removes all currently reported production-runtime vulnerabilities
from the Dependency-Check result. The scan still fails its unchanged CVSS
7.0 gate on three test-only Apache HttpComponents CVEs in the Testcontainers
Docker transport.

The backend, PostgreSQL integration tests, schema validation at application
startup, production JAR build, Docker image build, frontend checks, and
mocked end-to-end tests passed. No suppression was added, no security gate
was weakened, and no production data, deployment, merge, or automatic leave
allocation was used.

**Decision:** suitable for a draft PR and review; **NO-GO for merge or
release** until the test-only findings are resolved or an explicitly
accepted exception is approved. The external-PostgreSQL test option below is
a proposal only; it has not been implemented.

## Dependency-Check results

The scan uses OWASP Dependency-Check 12.2.2. NVD data in the report was
checked at `2026-12-19T16:31:45+0530` and last modified at
`2026-12-19T08:38:36Z`.

| Scan state | Total component/CVE matches | Unique CVEs | Production runtime | Test-only |
|---|---:|---:|---:|---:|
| Before migration, after removing Swagger UI | 269 | 26 | 242 matches / 23 CVEs | 27 matches / 3 CVEs |
| After Boot 4.2.1 migration | 5 | 3 | 0 matches / 0 CVEs | 5 matches / 3 CVEs |

The reduction is 264 component/CVE matches and 23 unique runtime CVEs. The
three test-only CVEs were also present before migration. Earlier CI output
reported zero runtime vulnerabilities, but did not retain the resolved
dependency inventory, NVD timestamps, or full report. The current report
confirms the present graph; available evidence is insufficient to identify
why that historical scan reported zero. Expanding scan scope to include test
dependencies explains only why test findings are included; it does not
explain the prior runtime zero.

| Severity | Unique CVEs after migration | Runtime | Test-only |
|---|---:|---:|---:|
| CRITICAL | 0 | 0 | 0 |
| HIGH | 2 | 0 | 2 |
| MEDIUM | 1 | 0 | 1 |
| LOW | 0 | 0 | 0 |

### Remaining flagged dependencies

All findings are in the test runtime graph, through
`org.testcontainers:junit-jupiter:1.21.4` or
`org.testcontainers:postgresql:1.21.4` → docker-java 3.4.2 ZeroDep transport.
The Apache libraries are shaded in that transport and are not application
runtime dependencies.

| CVE | Severity / CVSS | Resolved component | Dependency path / scope | Fixed version boundary |
|---|---|---|---|---|
| CVE-2026-54399 | HIGH / 7.5 | Apache HttpCore 5.0.2 | Shaded by docker-java 3.4.2 ZeroDep → Testcontainers 1.21.4; test-only | HttpCore 5.4.3 |
| CVE-2026-54428 | HIGH / 7.5 | Apache HttpCore H2 5.0.2 | Shaded by docker-java 3.4.2 ZeroDep → Testcontainers 1.21.4; test-only | HttpCore H2 5.4.3 |
| CVE-2026-64607 | MEDIUM / 5.3 | Apache HttpClient 5.0.3 | Shaded by docker-java 3.4.2 ZeroDep → Testcontainers 1.21.4; test-only | HttpClient 5.6.3 |

These are exact affected-version matches, not identified false positives.
Their exploitability is limited to the test process and depends on a hostile
or compromised Docker endpoint; they are not in the deployed WorkMark
runtime graph. No blanket or narrow suppression was added.

`build.gradle.kts` retains scans of `productionRuntimeClasspath` and
`testRuntimeClasspath`, `skipTestGroups = false`, and
`failBuildOnCVSS = 7.0F`. CI continues to upload both HTML and JSON reports.
Accordingly, `dependencyCheckAnalyze` correctly exits unsuccessfully until
the two HIGH findings are resolved.

The configured scan does not include build-plugin or development-only
configurations, and no findings from those scopes were asserted. OSS Index
analysis was disabled because no Sonatype credentials were configured. No
suppression file was found or introduced.

## Framework and dependency changes

| Component | Before | After |
|---|---:|---:|
| Spring Boot | 3.5.16 | 4.2.1 |
| Spring Framework | 6.2.19 | 7.1.1 |
| Spring Security | 6.5.11 | 7.2.1 |
| Spring Data JPA | 3.5.13 | 4.2.1 |
| Hibernate ORM | 6.6.53.Final | 7.4.18.Final |
| Jackson | 2.21.10 | 3.1.9 |
| Flyway | 11.7.2 | 12.11.0 |
| Tomcat | 10.1.63 | 11.0.30 |
| Testcontainers | 1.21.4 | 1.21.4 (pinned consistently) |

The exact pre-migration versions reflect the resolved dependency graph before
the Boot 4 change; Testcontainers remains pinned to avoid mixing Boot 4's
Testcontainers 2.0.5 core with 1.21.x modules.

The build now uses Boot 4 modular MVC, Jackson, Flyway, and focused test
starters. Application and test mapper imports were migrated to Jackson 3
(`tools.jackson.*`); Jackson annotations remain under
`com.fasterxml.jackson.annotation`. Boot 4's BOM now manages Tomcat 11, and
the obsolete Tomcat 10 override was removed. The incompatible Jackson BOM
override was removed so Boot 4 can manage Jackson 3.

Springdoc was upgraded to 3.3.0's API-only starter. The production JAR
contains OpenAPI core/annotation libraries but no Swagger UI or DOMPurify
assets. `/v3/api-docs` remains available under the existing profile and
authorization configuration. This also removes the prior production UI
asset findings without suppressions.

No public API, authorization rule, tenant boundary, JWT contract, or leave
behavior was intentionally changed. No historical Flyway migration was
modified. The already-existing additive GAP migrations V22 and V23 remain
part of the worktree and were exercised by migration regression tests; they
are not Boot-upgrade migrations.

## PostgreSQL integration transport assessment

### Option A — alternate docker-java Apache transport

The official docker-java Apache HttpClient transport exists, but no
supported, stable selection path was verified for the current Testcontainers
setup. The custom provider approach relies on an API marked `@UnstableAPI`;
upstream transport work was not released as a verified stable fix at the
time of assessment. **Not recommended for this migration.**

### Option B — external PostgreSQL service containers

This is the recommended route to remove the test-only Testcontainers
transport dependency while retaining real PostgreSQL integration tests.
Proposed implementation:

1. Provide disposable PostgreSQL 15 and 17 service containers in GitHub
   Actions and a separate, non-persistent local integration-test Compose
   stack. Do not reuse the development database volume.
2. Supply JDBC connection details explicitly to the test process; do not
   fall back to H2 or mocks.
3. Add a shared test database lifecycle helper. Each of the 14
   Testcontainers-backed test classes should use an isolated database,
   initialize required extensions such as `btree_gist`, close its Spring
   context, and drop its database. CI/local teardown must remove containers
   even after failures.
4. Preserve PostgreSQL migration coverage, Hibernate validation, tenant
   isolation, and concurrency cases. Verify PostgreSQL 15 and 17, then remove
   Testcontainers dependencies and rerun Dependency-Check.

Advantages: eliminates the flagged Docker transport graph, keeps actual
PostgreSQL behavior, and reuses service containers across test classes.
Costs/risks: requires refactoring test lifecycle and CI/local orchestration;
database creation/cleanup must be reliable, and running tests directly
without the integration service must fail with a clear setup error.
**No implementation has been made pending the requested architecture
review.**

### Option C — retain Testcontainers

This avoids test infrastructure changes but leaves the unchanged CVSS gate
failing. It is acceptable only as an interim draft branch; not a merge or
release recommendation.

## Verification

| Check | Result |
|---|---|
| Backend `clean test bootJar` | Passed: 332 tests, 0 failures, 0 errors, 0 skipped, 41 suites |
| PostgreSQL/Testcontainers coverage | Passed: 14 suites, 174 tests; zero failures, errors, or skips |
| Flyway migration regression | Passed, including fresh and populated prior-schema upgrade paths |
| Hibernate schema validation | Passed during PostgreSQL-backed application context startup (`spring.jpa.hibernate.ddl-auto: validate`) |
| Backend production JAR | Passed |
| Docker production image | Passed; final build completed successfully |
| Frontend unit tests | Passed: 248 tests |
| Frontend production build | Passed with safe placeholder API origins |
| Mocked Playwright E2E | Passed: 35/35 |
| Live frontend/API integration | Not run; requires the documented isolated API/frontend target, dedicated credentials, and test-data authorization |
| `git diff --check` | Passed in backend and frontend; frontend documentation reports a line-ending warning only |
| OWASP Dependency-Check | Expected failure: 2 HIGH and 1 MEDIUM test-only CVEs remain above/below the 7.0 gate |

## Modified areas

- Backend Gradle configuration and README.
- Boot 4 starter dependencies, Springdoc API-only dependency, and consistent
  Testcontainers pin.
- Jackson 3, Boot 4 MVC/test, and multipart-property imports in application
  and test code.
- CI scan report artifact collection and test Docker API compatibility
  comment.
- No frontend accrual UI, scheduler, production reconciliation, deployment,
  or automatic leave allocation.

## Recommendation

- **Draft PR/review: GO.**
- **Merge/release: NO-GO** until the CVSS gate passes or an explicit,
  documented exception is authorized.
- **External PostgreSQL transport replacement: pending approval** of the
  design above.
- **Phase 3 development: NO-GO** until the Phase 2 business decisions and
  test-transport remediation are approved.
- **Production enablement: NO-GO.** No production allocation or deployment
  was performed.
