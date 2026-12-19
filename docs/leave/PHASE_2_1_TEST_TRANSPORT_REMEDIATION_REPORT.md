# Phase 2.1 test-transport remediation report

## Result

All three remaining test-only Dependency-Check findings were removed by
removing Testcontainers and its docker-java transport from the test runtime
graph. The production-runtime dependency graph was not changed by this
remediation; Spring Boot 4.2.1 and its zero-runtime-finding result are
preserved.

The latest public Maven Central releases checked were Testcontainers 2.0.5
and docker-java ZeroDep transport 3.7.1. The previously evaluated 3.7.1
shaded dependency graph still contained vulnerable components, so no
official stable patched transport was selected. The approved PostgreSQL
service architecture is implemented instead; no unstable API, fork,
suppression, scope exclusion, or CVSS threshold change was used.

## Dependency comparison

| State | Dependency-Check matches | Unique CVEs | Runtime findings | Test-only findings |
|---|---:|---:|---:|---:|
| Before transport replacement | 5 | 3 | 0 | 5 matches / 3 CVEs |
| After transport replacement | 0 | 0 | 0 | 0 |

| Removed CVE | Previous component | Previous path | Result |
|---|---|---|---|
| CVE-2026-54399 (HIGH, CVSS 7.5) | Apache HttpCore 5.0.2 | Shaded by docker-java ZeroDep 3.4.2 → Testcontainers 1.21.4 | Transport dependency removed |
| CVE-2026-54428 (HIGH, CVSS 7.5) | Apache HttpCore H2 5.0.2 | Shaded by docker-java ZeroDep 3.4.2 → Testcontainers 1.21.4 | Transport dependency removed |
| CVE-2026-64607 (MEDIUM, CVSS 5.3) | Apache HttpClient 5.0.3 | Shaded by docker-java ZeroDep 3.4.2 → Testcontainers 1.21.4 | Transport dependency removed |

The OWASP Dependency-Check 12.2.2 scan passed with zero findings. Its
configuration is unchanged: both `productionRuntimeClasspath` and
`testRuntimeClasspath` are scanned, test groups are included, and the
CVSS 7.0 failure threshold remains active. OSS Index was unavailable because
its credentials were not configured; no suppression file was introduced.

## PostgreSQL integration architecture

- CI runs the full test suite in a PostgreSQL 15/17 matrix using ephemeral
  GitHub Actions service containers.
- Local runs use `docker-compose.integration.yml` and
  `scripts/test-postgres.ps1`. The compose project name is unique per run,
  the database port binds to loopback, and `finally` removes the service and
  its volume whether tests pass or fail.
- `PostgresTestDatabase` creates a uniquely named database per integration
  test class, registers its JDBC URL/user/password through
  `@DynamicPropertySource`, and initializes `btree_gist` in that database.
  Migration tests use their own isolated class database as well.
- PostgreSQL settings are mandatory. Missing settings, unreachable service,
  missing `CREATEDB` capability, or extension initialization failures
  produce explicit test failures; integration tests are never silently
  skipped.
- Each test class retains its former database isolation. Migration paths,
  Hibernate schema validation, tenant constraints, transaction rollback,
  ledger idempotency/concurrency, and other PostgreSQL behaviors continue
  to run against PostgreSQL rather than H2 or mocks.

## Modified files

- Build and dependency graph: `build.gradle.kts`.
- CI: `.github/workflows/ci.yml`.
- Local test setup and usage: `docker-compose.integration.yml`,
  `scripts/test-postgres.ps1`, and `README.md`.
- Shared test database lifecycle: `src/test/java/com/workmark/testing/PostgresTestDatabase.java`
  and `PostgresTestDatabaseTest.java`.
- Converted all 14 PostgreSQL integration suites: migration safety and
  tenant integrity; company onboarding; employee import; leave ledger
  concurrency; holiday controller, security, and repository; reporting;
  password-reset HTTP/boundary/queue/rate-limit; and account-token outbox.
- Removed the now-unused `src/test/resources/postgres-test-init.sql`.

No application runtime code, API contract, schema migration, frontend
behavior, production database, or leave-allocation setting was changed.

## Verification

| Check | PostgreSQL 15 | PostgreSQL 17 |
|---|---:|---:|
| Full backend suite | Passed | Passed |
| Total tests | 334 | 334 |
| Failures / errors / skipped | 0 / 0 / 0 | 0 / 0 / 0 |
| PostgreSQL integration suites | 14 | 14 |
| PostgreSQL integration tests | 174 | 174 |
| `bootJar` | Passed | Passed |

Additional verification:

- The local Compose configuration validates, and Docker Compose health
  gating reports PostgreSQL ready before Gradle starts.
- Both local integration runs removed their unique service containers,
  networks, and volumes after completion.
- The production Docker image built successfully after the transport
  removal.
- `dependencyCheckAnalyze` passed with zero vulnerabilities and the original
  threshold/scope.
- GitHub Actions has been updated to exercise the PostgreSQL 15/17 matrix
  and verify every integration suite. The workflow itself must complete
  successfully on the pushed branch before merge approval.

## Recommendation

**GO for review; NO-GO for merge until the GitHub Actions matrix and
Dependency-Check jobs pass on the pushed branch.** Production deployment and
Phase 3 remain out of scope. No merge, deployment, production-data access,
or automatic leave allocation was performed.
