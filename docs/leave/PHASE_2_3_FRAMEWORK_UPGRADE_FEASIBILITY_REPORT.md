# WorkMark GAP 4 — Phase 2.3 Framework Upgrade Feasibility

## Executive summary

**Recommendation: approve a separately scoped Spring Boot 4.2.1 migration for
implementation planning, but do not begin the migration until explicitly
approved.** Boot 4.2.1 is the latest stable Boot line checked on 2026-12-19
and its managed Spring Framework, Spring Security, and Spring Data JPA
versions are beyond the open-source fixed boundaries for the Spring CVEs in
the current report. Boot 4.0.11 and 4.1.4 are also fixed-version candidates,
but 4.2.1 is the newest stable patch line.

No dependency changes, code changes, suppressions, migrations, or
configuration changes were made in this assessment. The current Dependency-
Check gate and dependency graph are retained. The non-Spring findings do not
all disappear with Boot 4: the currently published Swagger UI still bundles
the flagged DOMPurify version, and Testcontainers 2.x / docker-java 3.7.1
does not provide a verified clean replacement for the shaded Apache transport.
No compatible, independently low-risk dependency fix was found to apply
without changing behavior or leaving the flagged code in place.

**Phase 3 remains NO-GO** pending dependency remediation approval and the
business-rule approvals listed in the Phase 2.2 report. Production enablement
remains NO-GO. No scheduler, frontend, production reconciliation, or
automatic allocation was implemented or enabled.

## Scan baseline and discrepancy

The retained final Dependency-Check JSON is from Dependency-Check 12.2.2.
Its NVD data was checked at `2026-12-19T16:31:45+0530` and last modified at
`2026-12-19T08:38:36Z`. The current scan contains **273 artifact/CVE matches,
28 unique CVEs, and 25 flagged component records**. Of these, production
runtime contributes 246 matches / 25 unique CVEs; test-only dependencies add
27 matches / 3 unique CVEs. Test-only findings are CVE-2026-54399,
CVE-2026-54428, and CVE-2026-64607.

| Severity (Dependency-Check/NVD) | Unique CVEs | Production runtime | Test-only additions |
|---|---:|---:|---:|
| CRITICAL | 7 | 7 | 0 |
| HIGH | 11 | 9 | 2 |
| MEDIUM | 9 | 8 | 1 |
| LOW | 1 | 1 | 0 |
| **Total** | **28** | **25** | **3** |

Earlier Phase 2 baseline material recorded 835 vulnerability records and
125 unique CVEs. Compatible updates made before Phase 2.2 reduced the
comparable production-runtime result to 246 matches / 25 unique CVEs. The
current expanded scan adds the three test-only CVEs and is not directly
comparable to a production-only total.

The older successful CI run that logged zero vulnerabilities did not retain
the resolved dependency inventory, NVD timestamps, or a full report. The
scope correction (`skipTestGroups = false`) explains why the latest scan
includes test-only results; it does **not** explain the historical
production-runtime zero. The exact cause cannot be established from retained
evidence. The current NVD feed is recent according to its report timestamps;
there is no evidence that the historical zero proves a clean graph. OSS
Index analysis was not available because credentials were not configured.
No suppression file was found or introduced.

The 28 scanner matches are valid component/version matches; no incorrect
CPE/product identification was confirmed. A version match is not proof that
the affected feature is reachable in WorkMark. Feature applicability below
is a code-path assessment, not a false-positive classification or a reason
to suppress the finding.

## CVE-to-fix and applicability matrix

The severity and CVSS values below are those reported by Dependency-Check
(NVD/RetireJS). Some Spring advisory pages assign a different qualitative
severity from the NVD CVSS; do not silently replace the scan score with the
vendor rating. Open-source Spring fixed boundaries were verified from the
Spring advisories: Framework 7.0.9; Security 7.0.7 / 7.1.1; and Data JPA
4.0.7 / 4.1.1. The corresponding 6.2.20, 6.5.12, and 3.5.14 patches are
Enterprise-only. A vendor quote is required to assess commercial patch cost.

Boot BOM versions in this table:

| BOM | Spring Framework | Spring Security | Spring Data JPA |
|---|---:|---:|---:|
| Boot 3.5.16 (current) | 6.2.19 | 6.5.11 | 3.5.13 |
| Boot 4.0.11 | 7.0.12 | 7.0.10 | 4.0.10 |
| Boot 4.1.4 | 7.0.12 | 7.1.4 | 4.1.4 |
| Boot 4.2.1 | 7.1.1 | 7.2.1 | 4.2.1 |

| CVE | Severity / CVSS | Resolved dependency and path | Affected behavior and WorkMark applicability | Fix boundary / recommendation |
|---|---|---|---|---|
| [CVE-2026-47884](https://nvd.nist.gov/vuln/detail/CVE-2026-47884) | CRITICAL / 9.8 | Spring Framework 6.2.19; transitive Boot runtime | XSLT view mapping can enable an unsafe view path. No affected XSLT view/catch-all path was identified. | OSS Framework 7.0.9; 6.2.20 Enterprise-only. Boot 4.0.11/4.1.4/4.2.1 are beyond the OSS boundary. |
| [CVE-2026-47890](https://nvd.nist.gov/vuln/detail/CVE-2026-47890) | CRITICAL / 9.8 | Spring Framework 6.2.19; transitive Boot runtime | Server-sent-event fragment handling; WorkMark does not use the affected functional streaming path. | Same Framework boundary; Boot 4 candidates resolve it. |
| [CVE-2026-47891](https://nvd.nist.gov/vuln/detail/CVE-2026-47891) | CRITICAL / 9.8 | Spring Framework 6.2.19; transitive Boot runtime | WebFlux/Aalto multipart memory exhaustion; WorkMark uses Spring MVC and does not include that path. | Same Framework boundary; Boot 4 candidates resolve it. |
| [CVE-2026-47892](https://nvd.nist.gov/vuln/detail/CVE-2026-47892) | CRITICAL / 9.8 | Spring Framework 6.2.19; transitive Boot runtime | Functional WebFlux route/header predicate bypass; WorkMark uses annotated MVC controllers, not functional endpoints. | Same Framework boundary; Boot 4 candidates resolve it. |
| [CVE-2026-59283](https://nvd.nist.gov/vuln/detail/CVE-2026-59283) | CRITICAL / 9.1 | Spring Framework 6.2.19; transitive Boot runtime | Compiled SpEL can bypass a `SimpleEvaluationContext` guard. No user-controlled compiled SpEL path was identified. | Same Framework boundary; Boot 4 candidates resolve it. |
| [CVE-2026-59313](https://nvd.nist.gov/vuln/detail/CVE-2026-59313) | CRITICAL / 9.8 | Spring Framework 6.2.19; transitive Boot runtime | Functional MVC SSE response handling; no affected functional endpoint path was identified. | Spring advisory boundary is Framework 7.0.9; Boot 4 candidates are beyond it. |
| [CVE-2026-59270](https://nvd.nist.gov/vuln/detail/CVE-2026-59270) | CRITICAL / 9.1 | Spring Security 6.5.11; transitive Boot runtime | Embedded LDAP test/server admin binding exposure; WorkMark does not use embedded LDAP. | OSS Security 7.0.7/7.1.1; 6.5.12 Enterprise-only. Boot 4 candidates resolve it. |
| [CVE-2026-41707](https://nvd.nist.gov/vuln/detail/CVE-2026-41707) | HIGH / 7.4 | Spring Security 6.5.11; transitive Boot runtime | DPoP replay protection/cache behavior; WorkMark uses its existing JWT flow and has no DPoP integration. | OSS Security 7.0.7/7.1.1; 6.5.12 Enterprise-only. Boot 4 candidates resolve it. |
| [CVE-2026-47841](https://nvd.nist.gov/vuln/detail/CVE-2026-47841) | HIGH / 7.4 | Spring Security 6.5.11; transitive Boot runtime | WebAuthn distributed-session verification behavior; no WebAuthn integration was identified. | Same Security boundary; Boot 4 candidates resolve it. |
| [CVE-2026-47885](https://nvd.nist.gov/vuln/detail/CVE-2026-47885) | HIGH / 7.5 | Spring Framework 6.2.19; transitive Boot runtime | WebFlux multipart `PartEvent` limit bypass; WorkMark uses MVC. | OSS Framework 7.0.9; 6.2.20 Enterprise-only. Boot 4 candidates resolve it. |
| [CVE-2026-47886](https://nvd.nist.gov/vuln/detail/CVE-2026-47886) | HIGH / 7.5 | Spring Framework 6.2.19; transitive Boot runtime | User-controlled SpEL exponent can cause resource exhaustion; no such expression path was identified. | Same Framework boundary; Boot 4 candidates resolve it. |
| [CVE-2026-47888](https://nvd.nist.gov/vuln/detail/CVE-2026-47888) | HIGH / 7.5 | Spring Framework 6.2.19; transitive Boot runtime | Malformed RSocket frame resource leak; WorkMark has no RSocket endpoint/dependency path. | Same Framework boundary; Boot 4 candidates resolve it. |
| [CVE-2026-47889](https://nvd.nist.gov/vuln/detail/CVE-2026-47889) | HIGH / 7.5 | Spring Framework 6.2.19; transitive Boot runtime | WebFlux/Jetty SameSite cookie handling; WorkMark uses its MVC/Tomcat stack. | Same Framework boundary; Boot 4 candidates resolve it. |
| [CVE-2026-47893](https://nvd.nist.gov/vuln/detail/CVE-2026-47893) | HIGH / 7.5 | Spring Framework 6.2.19; transitive Boot runtime | WebSocket exception details may expose headers; no affected WebSocket path was identified. | Same Framework boundary; Boot 4 candidates resolve it. |
| [CVE-2026-59282](https://nvd.nist.gov/vuln/detail/CVE-2026-59282) | HIGH / 7.5 | Spring Framework 6.2.19; transitive Boot runtime | Data binding to a self-populating list can cause DoS; reviewed DTO binding did not show the affected structure. | Same Framework boundary; Boot 4 candidates resolve it. |
| [CVE-2026-144292](https://nvd.nist.gov/vuln/detail/CVE-2026-144292) | HIGH / CVSS unavailable in scanner source | DOMPurify 3.4.17 bundled in Swagger UI 5.36.0; direct production WebJar and Springdoc UI | DOM-based XSS sanitizer issue. Component match is exact; vulnerable reparse/options were not demonstrated. Swagger UI is disabled by default and public exposure is separately gated, but an environment enabling it retains risk. | DOMPurify fix boundary 3.5.0. Latest checked Swagger UI/WebJar remains 5.36.0 and bundles 3.4.17; Boot 4/Springdoc 3.3.0 does not fix this. Keep UI disabled; reassess when a patched bundle is published. |
| [CVE-2026-54399](https://nvd.nist.gov/vuln/detail/CVE-2026-54399) | HIGH / 7.5 | Shaded Apache HttpCore 5.0.2 inside docker-java ZeroDep transport; test-only via Testcontainers 1.21.4 → docker-java 3.4.2 | HTTP/1 parser resource exhaustion requires attacker control of the test Docker endpoint; not on deployed runtime. | Core 5.4.3+ is a fix boundary. Boot 4 manages Testcontainers 2.0.5/docker-java 3.7.1, but the tested 3.7.1 shaded graph still had findings; do not apply without a clean verified transport. |
| [CVE-2026-54428](https://nvd.nist.gov/vuln/detail/CVE-2026-54428) | HIGH / 7.5 | Shaded Apache HttpCore H2 5.0.2; same test-only path | HPACK memory exhaustion; exposure restricted to test Docker transport. | Core 5.4.3+ is a fix boundary. The Boot 4 test-graph candidate was not a clean fix; keep test-only risk tracked and retest after upstream transport update. |
| [CVE-2026-47834](https://nvd.nist.gov/vuln/detail/CVE-2026-47834) | MEDIUM / 6.5 | Spring Data JPA 3.5.13; transitive Boot runtime | Native pageable query sort injection requires untrusted sort input. The reviewed repositories use bounded/allow-listed sorts; no matching vulnerable path was found. | OSS Data JPA 4.0.7/4.1.1; 3.5.14 Enterprise-only. Boot 4 candidates resolve it. |
| [CVE-2026-47842](https://nvd.nist.gov/vuln/detail/CVE-2026-47842) | MEDIUM / 6.5 | Spring Security 6.5.11; transitive Boot runtime | `AesBytesEncryptor` fixed-IV behavior; WorkMark does not use the affected encryptor configuration. | OSS Security 7.0.7/7.1.1; 6.5.12 Enterprise-only. Boot 4 candidates resolve it. |
| [CVE-2026-59276](https://nvd.nist.gov/vuln/detail/CVE-2026-59276) | MEDIUM / 5.9 | Spring Security 6.5.11; transitive Boot runtime | Timing behavior in a sensitive-value comparison; no affected comparison implementation was identified in reviewed WorkMark paths. | Same Security boundary; Boot 4 candidates resolve it. |
| [CVE-2026-47883](https://nvd.nist.gov/vuln/detail/CVE-2026-47883) | MEDIUM / 6.1 | Spring Framework 6.2.19; transitive Boot runtime | Broad `UrlHandlerFilter` patterns may enable open redirect; WorkMark does not configure the affected filter. | OSS Framework 7.0.9; 6.2.20 Enterprise-only. Boot 4 candidates resolve it. |
| [CVE-2026-47887](https://nvd.nist.gov/vuln/detail/CVE-2026-47887) | MEDIUM / 6.1 | Spring Framework 6.2.19; transitive Boot runtime | Missing prefix in `UrlFilenameViewController` may enable redirect; no such controller was identified. | Same Framework boundary; Boot 4 candidates resolve it. |
| [CVE-2026-59280](https://nvd.nist.gov/vuln/detail/CVE-2026-59280) | MEDIUM / 4.3 | Spring Framework 6.2.19; transitive Boot runtime | FreeMarker `SpringTemplateLoader` path traversal from an untrusted view; WorkMark does not use FreeMarker. | Same Framework boundary; Boot 4 candidates resolve it. |
| [CVE-2026-59281](https://nvd.nist.gov/vuln/detail/CVE-2026-59281) | MEDIUM / 6.1 | Spring Framework 6.2.19; transitive Boot runtime | Escaped rendering/error-page XSS; WorkMark's API validation errors are JSON responses, not affected server-side views. | Same Framework boundary; Boot 4 candidates resolve it. |
| [CVE-2026-140391](https://osv.dev/vulnerability/CVE-2026-140391) | MEDIUM / CVSS unavailable in scanner source | DOMPurify 3.4.17 bundled in Swagger UI 5.36.0; production UI asset | Sanitizer issue; version is exact, but the exploit chain was not demonstrated. Risk applies if Swagger UI is enabled. | DOMPurify 3.4.18+ is the fix boundary. Latest checked UI bundle remains affected; Boot 4 does not fix it. |
| [CVE-2026-64607](https://nvd.nist.gov/vuln/detail/CVE-2026-64607) | MEDIUM / 5.3 | Shaded Apache HttpClient 5.0.3 in docker-java ZeroDep; test-only | Connection leak with malformed Content-Encoding; not in deployed runtime. | HttpClient 5.6.3+ is the fix boundary. Testcontainers 2.0.5/docker-java 3.7.1 did not provide a clean verified replacement. |
| [CVE-2026-59314](https://nvd.nist.gov/vuln/detail/CVE-2026-59314) | LOW / 3.7 | Spring Framework 6.2.19; transitive Boot runtime | Malicious Content-Disposition filename response splitting; export names are fixed or UUID-derived in reviewed paths. | Spring advisories place the open-source Framework fix at 7.0.9; Boot 4 candidates are beyond it. |

### Dependency-scope inventory

| Component | Resolved version and scope | Dependency path |
|---|---|---|
| Spring Framework modules | 6.2.19, production runtime and test | Transitive from Spring Boot 3.5.16 starters/BOM; the affected `spring-test` copy is test-only. |
| Spring Security modules | 6.5.11, production runtime and test | Transitive from `spring-boot-starter-security`; `spring-security-test` is test-only. |
| Spring Data JPA | 3.5.13, production runtime | Transitive from `spring-boot-starter-data-jpa`. |
| Swagger UI / DOMPurify | Swagger UI 5.36.0 / DOMPurify 3.4.17, production runtime | Direct WebJar plus Springdoc UI dependency. |
| Apache HttpComponents | Shaded HttpClient 5.0.3, HttpCore/H2 5.0.2, test-only | Testcontainers 1.21.3 declarations resolve to 1.21.4 modules, then docker-java 3.4.2 ZeroDep transport. |

The first three rows have genuine affected version matches; reachability
depends on the feature conditions in the matrix. The Apache findings are
limited to tests. DOMPurify is an exact production asset match, with a
compensating control (Swagger disabled by default) rather than a fixed
version. No suppressions are justified by this assessment.

## Spring Boot 4 compatibility assessment

### Candidate choice

Maven Central and official Spring release material were checked on
2026-12-19:

| Candidate | Relevant managed versions | Assessment |
|---|---|---|
| Boot 3.5.16 | Framework 6.2.19, Security 6.5.11, Data JPA 3.5.13 | Latest checked Boot 3.x patch; still affected. Compatible patch releases are Enterprise-only, not public Central artifacts. |
| Boot 4.0.11 | Framework 7.0.12, Security 7.0.10, Data JPA 4.0.10 | Beyond Spring OSS CVE boundaries; supported candidate, but not the newest Boot 4 line. |
| Boot 4.1.4 | Framework 7.0.12, Security 7.1.4, Data JPA 4.1.4 | Beyond Spring OSS CVE boundaries; supported candidate, but not the newest Boot 4 line. |
| **Boot 4.2.1** | **Framework 7.1.1, Security 7.2.1, Data JPA 4.2.1** | **Recommended target**: latest checked stable Boot release and all three Spring families are beyond their OSS fixed boundaries. Boot 4.2.1 release notes also include fixes for four Boot CVEs. A complete candidate scan is still required after implementation; this is not a clean-scan guarantee. |

### Breaking changes and migration work

Boot 4 is a major platform migration, not a low-risk dependency bump:

- Java 21 is supported; the project wrapper is Gradle 8.14.3 and the
  container uses Gradle 8.14/JDK 21, meeting the checked Boot 4.2
  prerequisites.
- Servlet baseline moves to Servlet 6.1 / Tomcat 11. Boot 4 modularizes
  starters; replace the deprecated `spring-boot-starter-web` with
  `spring-boot-starter-webmvc`, and adopt the focused test starters and
  Flyway Boot/module integration as required.
- Jackson 3 becomes the default. WorkMark has 58 Jackson 2 references across
  23 Java files, and JJWT's Jackson integration remains Jackson 2-based.
  Migration requires explicit serialization/JWT/API contract regression
  testing; `spring-boot-jackson2` is only a transitional option.
- JPA/Hibernate and Spring Data move to major versions. Verify entity mapping,
  repository queries, migration startup, PostgreSQL compatibility, and
  schema validation; no database migration is proposed by this assessment.
- Security configuration uses Jakarta APIs and a custom JWT filter; no
  `RestTemplate` usages were identified and tests already use `@MockitoBean`.
  This reduces some migration work but does not replace security/filter and
  authorization regression testing.
- Springdoc 3.3.0 supports Boot 4.2.x, but its Swagger UI 5.36.0 asset still
  bundles DOMPurify 3.4.17. Upgrading Springdoc alone is not a DOMPurify fix.
- Boot 4.2's BOM manages Testcontainers 2.0.5, which resolves
  docker-java 3.7.1. A previously tested candidate graph still contained
  flagged shaded HttpComponents and surfaced CVE-2026-71290. A separate
  transport/test-stack decision is required; do not assume the framework
  upgrade cleans the test-only scan.
- Docker/Azure runtime compatibility, actuator/probe behavior, production
  configuration, logging, API response formats, and OpenAPI output need
  verification before any deployment.

Estimated implementation and verification effort is **10–18 engineer-days**,
excluding approval wait, any vendor support purchase, and unplanned
application-level behavior changes. The estimate assumes a focused Boot 4.2.1
migration on a dedicated branch and no domain/API redesign.

### Other remediation options

1. **Boot 4.2.1 migration — recommended, approval required.** Removes the
   affected Spring Framework/Security/Data JPA versions through supported
   public BOMs, but requires the breaking-change work above and does not
   resolve the Swagger or verified test-transport findings.
2. **Spring Enterprise patch bridge — approval and vendor quote required.**
   Framework 6.2.20, Security 6.5.12, and Data JPA 3.5.14 keep the current
   architecture and are compatible patch boundaries, but are not available
   from public Maven Central. Cost and license terms are not public; do not
   acquire or apply commercial artifacts without authorization.
3. **Wait for compatible public patches and fixed UI/transport artifacts.**
   Lowest migration risk, but it does not remediate the current scan now.
   Keep the 7.0 CVSS gate active and block release while unresolved.
4. **Disable or remove Swagger UI.** The current default is disabled and
   public exposure is separately gated. This reduces exposure only; the
   component remains a scan finding unless removed from the packaged graph.
   Removing it changes API documentation functionality and does not fix the
   Spring findings.
5. **Testcontainers transport replacement.** Two candidates were tested and
   rejected: the unshaded transport failed because Testcontainers expects
   the ZeroDep client class; docker-java 3.7.1 passed tests but retained
   vulnerable shaded versions and added CVE-2026-71290. No override was
   retained.

No independent, compatible, low-risk dependency update was available for
the remaining findings. Do not hand-pin Spring module versions, add a
standalone DOMPurify package that leaves the embedded bundle unchanged, or
weaken the scan gate.

## Proposed implementation and rollback controls (for approval only)

If approved, implement the migration as a separate phase and draft PR:

1. Create a dedicated branch from the current verified baseline; preserve
   the Boot 3.5.16 branch as the rollback artifact.
2. Upgrade only the framework/platform and necessary direct dependencies;
   preserve existing leave, ledger, Flyway migration, API and security
   behavior. Do not include the accrual scheduler or automatic allocation.
3. Run unit and PostgreSQL integration suites, migration regression tests,
   Hibernate schema validation, API/JWT/security contract tests, Dependency-
   Check on production and test runtime, and production container build.
4. Keep database changes additive and backward-compatible. Do not deploy
   without a separate approved deployment plan, validated image, and
   rollback rehearsal. If deployment is separately approved, use a reversible
   container revision/traffic shift and roll back to the Boot 3 image only
   while database compatibility is maintained.
5. Require a new scan and review of every residual finding. Keep the existing
   CVSS 7.0 gate and do not use blanket suppressions.

This report does not authorize implementation, deployment, production-data
access, or automatic allocation.

## Verification and changes

| Check | Result |
|---|---|
| Dependency-Check baseline | Final retained report: 273 matches / 28 unique CVEs; expected build gate remains at CVSS 7.0. |
| Full backend suite | 331 passed, 0 failures/errors/skips on the restored dependency graph after the rejected Testcontainers experiments. No source or dependency graph changes were made after that run. |
| Production build (`gradlew.bat build -x test`) | Passed on the retained dependency graph during this assessment. |
| Whitespace validation | `git diff --check` passed for tracked changes; the new report passed an explicit trailing-whitespace check. |
| Dependency changes / suppressions | None. |
| Database, production, scheduler or allocation changes | None. |

The only deliverable from Phase 2.3 is this report. Existing Phase 2.1/2.2
files and their worktree changes were not reverted or altered.

## Decision

- **Boot 4.2.1 implementation:** recommended, but **awaiting explicit
  approval** because it is a major framework/platform upgrade.
- **Phase 3 development:** **NO-GO** until dependency remediation is approved
  and unresolved Phase 2 business rules in
  [PHASE_2_2_DEPENDENCY_REMEDIATION_REPORT.md](./PHASE_2_2_DEPENDENCY_REMEDIATION_REPORT.md)
  are resolved.
- **Production enablement:** **NO-GO**. No scheduler, reconciliation
  authorization, deployment, production data access, or allocation was
  performed.

## Sources

- [Spring Boot supported versions](https://github.com/spring-projects/spring-boot/wiki/Supported-Versions)
- [Spring Boot 4.0 migration guide](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide)
- [Spring Boot 4.2 release notes](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.2-Release-Notes)
- [Spring Boot 4.2.1 release announcement](https://spring.io/blog/2026/12/17/spring-boot-4-2-1-available-now/)
- [Maven Central Spring Boot 3.5.16 BOM](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-dependencies/3.5.16/spring-boot-dependencies-3.5.16.pom)
- [Maven Central Spring Boot 4.0.11 BOM](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-dependencies/4.0.11/spring-boot-dependencies-4.0.11.pom)
- [Maven Central Spring Boot 4.1.4 BOM](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-dependencies/4.1.4/spring-boot-dependencies-4.1.4.pom)
- [Maven Central Spring Boot 4.2.1 BOM](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-dependencies/4.2.1/spring-boot-dependencies-4.2.1.pom)
- [Spring Enterprise](https://enterprise.spring.io/)
- [Springdoc Boot 4 compatibility](https://springdoc.org/)
- [Maven Central Springdoc WebMVC UI 3.3.0](https://repo.maven.apache.org/maven2/org/springdoc/springdoc-openapi-starter-webmvc-ui/3.3.0/springdoc-openapi-starter-webmvc-ui-3.3.0.pom)
- [Maven Central Swagger UI WebJar](https://repo.maven.apache.org/maven2/org/webjars/swagger-ui/)
- [Maven Central Testcontainers 2.0.5](https://repo.maven.apache.org/maven2/org/testcontainers/testcontainers/2.0.5/testcontainers-2.0.5.pom)
- [Maven Central docker-java BOM 3.7.1](https://repo.maven.apache.org/maven2/com/github/docker-java/docker-java-bom/3.7.1/docker-java-bom-3.7.1.pom)
- [OWASP Dependency-Check report](../../build/reports/dependency-check-report.html)
- [Phase 2.1 security report](./PHASE_2_1_IMPLEMENTATION_REPORT.md)
- [Phase 2.2 dependency report](./PHASE_2_2_DEPENDENCY_REMEDIATION_REPORT.md)
