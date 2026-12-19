# WorkMark GAP 4 — Phase 2.2 Dependency Remediation Report

## Status and recommendation

The dependency audit and compatibility investigation are complete. No
dependency upgrades or suppressions were made in this phase: the compatible
Spring Framework, Spring Security, and Spring Data patch releases identified
by the advisories are not available from public Maven Central, and the
remaining alternatives require either a major framework change, a separately
supported/commercial artifact, or a test-infrastructure major upgrade that
does not yet resolve the vulnerable shaded transport.

The scan gate remains enabled at CVSS 7.0. The uncached scan completed report
generation and failed the build as intended because findings at or above the
gate remain. No production code, policy, ledger, or migration was changed.
Automatic allocation remains disabled.

**Recommendation: NO-GO for Phase 3 implementation pending approval of the
remaining business rules and a dependency risk/remediation path. NO-GO for
production enablement.** Do not raise the scan threshold or suppress genuine
version matches to obtain a passing scan.

## Findings and scope

The final OWASP Dependency-Check report contains **273 artifact/CVE matches,
28 unique CVEs, and 25 flagged component records**. Deduplicated counts:

| Severity | Unique CVEs | Production runtime | Test-only additions |
|---|---:|---:|---:|
| CRITICAL | 7 | 7 | 0 |
| HIGH | 11 | 9 | 2 |
| MEDIUM | 9 | 8 | 1 |
| LOW | 1 | 1 | 0 |
| **Total** | **28** | **25** | **3** |

Production findings account for 246 matches/25 CVEs. Test-only findings add
27 matches/3 CVEs. Test-only unique CVEs are CVE-2026-54399, CVE-2026-54428,
and CVE-2026-64607. Spring test artifacts repeat findings already present in
production and do not add unique CVEs.

The Phase 2 baseline was 835 records/125 unique CVEs across 42 flagged
dependencies on its production-only scan. Compatible upgrades already made
before Phase 2.2 reduced the comparable production scan to 246 matches/25
CVEs. Phase 2.2 made no dependency changes, so the final total remains
273/28. The scan output's 273 is a count of artifact/CVE matches, not unique
vulnerabilities.

### Deduplicated CVEs and fixed-version status

| Severity | CVEs (deduplicated) | Affected resolved component | Upstream fixed boundary / Phase 2.2 status |
|---|---|---|---|
| CRITICAL | CVE-2026-47884, CVE-2026-47890, CVE-2026-47891, CVE-2026-47892, CVE-2026-59283, CVE-2026-59313 | Spring Framework 6.2.19 | 6.2.20 is the compatible fix boundary for the listed advisories where specified; 6.2.20 Spring Framework BOM returned HTTP 404 from Maven Central. CVE-2026-59313 had no fixed version encoded in the scan data. |
| CRITICAL | CVE-2026-59270 | Spring Security 6.5.11 | 6.5.12; Spring Security BOM 6.5.12 returned HTTP 404 from Maven Central. |
| HIGH | CVE-2026-47885, CVE-2026-47886, CVE-2026-47888, CVE-2026-47889, CVE-2026-47893, CVE-2026-59282 | Spring Framework 6.2.19 | 6.2.20; not available from public Maven Central at verification. |
| HIGH | CVE-2026-41707, CVE-2026-47841 | Spring Security 6.5.11 | 6.5.12; not available from public Maven Central at verification. |
| HIGH | CVE-2026-144292 | DOMPurify 3.4.17 bundled in Swagger UI 5.36.0 | DOMPurify 3.5.0 or later. A separately added DOMPurify package would not replace the vulnerable code embedded in the Swagger UI bundles; no compatible fixed WebJar was identified. |
| HIGH | CVE-2026-54399, CVE-2026-54428 | Test-only shaded Apache HttpCore/HttpCore H2 5.0.2 | Apache HttpComponents Core 5.4.3 or later (5.5.0-beta2 was also identified as a boundary); current Testcontainers/docker-java shaded path remains below the fix. |
| MEDIUM | CVE-2026-47834 | Spring Data JPA 3.5.13 | 3.5.14; artifact returned HTTP 404 from Maven Central at verification. |
| MEDIUM | CVE-2026-47842, CVE-2026-59276 | Spring Security 6.5.11 | 6.5.12; not available from public Maven Central at verification. |
| MEDIUM | CVE-2026-47883, CVE-2026-47887, CVE-2026-59280, CVE-2026-59281 | Spring Framework 6.2.19 | 6.2.20; not available from public Maven Central at verification. |
| MEDIUM | CVE-2026-140391 | DOMPurify 3.4.17 bundled in Swagger UI 5.36.0 | DOMPurify 3.4.18 or later; no fixed compatible WebJar identified. |
| MEDIUM | CVE-2026-64607 | Test-only shaded Apache HttpClient 5.0.3 | HttpClient 5.6.3 or later; current Testcontainers/docker-java shaded path remains below the fix. |
| LOW | CVE-2026-59314 | Spring Framework 6.2.19 | No fixed version encoded in the scan data. |

The full per-CVE CVSS, version, advisory, and feature-condition inventory is
in [PHASE_2_1_IMPLEMENTATION_REPORT.md](./PHASE_2_1_IMPLEMENTATION_REPORT.md).
The scan's dependency paths are: Spring Framework/Security/Data JPA transitively
through Spring Boot starters; Swagger UI 5.36.0 as a direct production WebJar;
and shaded HttpComponents through Testcontainers 1.21.3 declarations,
resolved Testcontainers 1.21.4 modules, and docker-java 3.4.2 on the test
runtime path.

### Applicability and scan discrepancy

No incorrect product/version identity or CPE false positive was confirmed.
Several findings are valid vulnerable-library/version matches whose exploit
conditions are not demonstrated in the reviewed WorkMark paths. This is not
equivalent to a false positive, and no suppressions were added.

The reviewed application uses Spring MVC, not the affected Spring WebFlux,
RSocket, functional-web, or WebFlux Jetty/SSE/WebSocket features. No affected
XSLT view, attacker-controlled SpEL compilation path, LDAP test server,
WebAuthn, or DPoP integration was identified. The Spring Data JPA advisory
requires user-controlled sort input combined with a native pageable query;
no such combined repository path was identified. The validation-error handler
returns API data rather than rendering a server-side HTML template.
More specifically, the seven CRITICAL findings are not demonstrated reachable
through WorkMark's configured features. The Spring Data JPA sort input is
allow-listed. No vulnerable `AesBytesEncryptor` configuration or
feature-specific insecure sensitive comparison was identified. Swagger UI
assets are disabled by default in both application configurations, and public
exposure is separately gated; its DOMPurify version match is exact, but the
review did not demonstrate the vulnerable sanitizer option/reparse chain.
If Swagger is enabled, those two DOMPurify findings remain uncertain and
should be treated as residual risk. The Apache findings are restricted to
test dependencies and the shaded Docker Java transport, not the application
runtime. Export filenames are fixed or UUID-derived; no attacker-controlled
filename path was identified for the LOW finding.

The independent security review confirmed **no currently exploitable
WorkMark code path** among the 28 scanned CVEs. This is an applicability
assessment, not a claim that the vulnerable component versions are fixed or
that scanner findings can be suppressed. The full feature-by-feature evidence
and affected report entries are recorded in
[PHASE_2_1_IMPLEMENTATION_REPORT.md](./PHASE_2_1_IMPLEMENTATION_REPORT.md)
and `build/reports/dependency-check-report.json`.

The previous successful scan's “0 vulnerabilities” result cannot be
definitively explained from its retained CI log: it contains neither resolved
dependency counts nor NVD feed timestamps. The old scan used `runtimeClasspath`;
the current configuration explicitly scans `productionRuntimeClasspath` and
`testRuntimeClasspath`, with `skipTestGroups = false`. The scope correction
explains the newly included test-only findings, but does **not** explain the
historical zero production result. It must not be treated as evidence that the
prior graph was clean.

The final scan used Dependency-Check 12.2.2 and completed with NVD API last
checked at `2026-12-19T16:31:45+0530`, last modified
`2026-12-19T08:38:36Z`. OSS Index analysis was unavailable locally because it
requires separate credentials; NVD analysis and report generation completed.
No suppression file was found or introduced.

## Remediation decisions

- **Spring Framework/Security/Data JPA:** no compatible public patch artifact
  was available at the checked coordinates. The current compatible Boot
  3.5/Spring 6.2/Security 6.5/JPA 3.5 line is retained. A major Spring
  framework upgrade or commercial/otherwise separately supported patch
  requires explicit approval.
- **Swagger UI/DOMPurify:** the latest reviewed WebJar still embeds vulnerable
  DOMPurify code. Adding standalone DOMPurify would not patch the embedded
  bundle and was not used as a cosmetic override.
- **Testcontainers/Apache HttpComponents:** the findings are test-only. Moving
  to Testcontainers 2.x is a major test-infrastructure change and the reviewed
  docker-java path still does not provide the required HttpComponents fixes.
  No dependency override was made without a compatible, test-verified path.
- **CI:** `failBuildOnCVSS = 7.0F`, both production and test runtime scopes,
  report artifacts, and the CI dependency-scan requirement remain unchanged.
  No analyzers or gates were disabled or weakened.
- **Suppressions:** none. Applicability limitations are documented as
  residual risk, not represented as scanner false positives.

No current repository dependency upgrade resolves the runtime CRITICAL/HIGH
findings on the approved framework line. Until patched artifacts become
available or an authorized owner explicitly accepts a documented residual
risk, the CI gate is expected to fail and publishing remains blocked.

## Outstanding Phase 2 business decisions and safeguards

The following items remain unresolved from Phase 2.1. Recommendations below
do not silently change behavior; approval is required where stated.

| Item | Impact / options | Recommendation | Approval required | Phase 3 effect |
|---|---|---|---|---|
| Maximum-balance clipping | Current cap clips entitlement without deferral; deferral needs a tracked backlog and expiry semantics. | Treat the cap as forfeiture only when policy explicitly says so; otherwise defer. | Yes | Blocks accrual semantics. |
| Carry-forward consumption order | FEFO, FIFO, newest-first, or proportional depletion changes which lots expire. | Approve FEFO (earliest expiry, then oldest source). | Yes | Blocks production; worker can be built disabled. |
| Carry-forward expiry date | Policy months, no expiry, fixed date, and whether expiry day is eligible. | Confirm policy-month rule and that the expiry date itself is ineligible under current comparison. | Yes | Blocks expiry acceptance/production. |
| Policy changes and decreases | Retroactive changes can imply negative adjustments; old credits must not be silently clawed back. | Prospective effective-date treatment; negative adjustments only through authorized reconciliation. | Yes | Blocks ambiguous transition cases. |
| Probation/waiting/reactivation | Current rule uses the longer of probation/waiting and does not restart waiting on reactivation. | Approve max-duration and no re-waiting unless a policy explicitly overrides it. | Yes | Blocks affected eligibility cases. |
| Negative balances | Policy permits negative balance but ceiling, roles, and approval are unsettled. | Default to disallow; allow only with explicit policy limit and audit/authorization. | Yes | Blocks production use where enabled. |
| Legacy manual credits and historical balances | Existing entries lack V23 provenance; automatic credit could duplicate balances. | Preserve all rows; read-only classify; apply only explicitly approved adjustment operations. | Yes, explicit reconciliation approval | Blocks existing-employee allocation. |
| Historical consumption / carry-forward provenance | Legacy net balances cannot reconstruct which source lots were consumed. | Do not infer; map with evidence or exclude ambiguous legacy amounts from lot operations. | Yes | Blocks legacy carry-forward/expiry activation. |
| Employment-history gaps and joining-date corrections | Missing intervals cannot be inferred; corrections affect prior entitlement. | Require verified HR evidence, an authorized correction event, and separate delta reconciliation. | Yes | Blocks affected employees. |
| Policy overlap and version idempotency | Overlapping effective versions or changed year boundaries can make period allocation ambiguous. | Reject ambiguous overlaps; use explicit effective intervals and audited adjustments for history. | Yes | Blocks affected policy allocations. |
| Restoration reversal provenance | Current source-lot model cannot safely reverse a restoration credit. | Keep direct reversal blocked; use an authorized compensating adjustment until child-lot provenance exists. | Yes | Blocks this operation only. |
| Reconciliation authorization | No role-checked HTTP reconciliation/adjustment workflow exists. | Require Company Admin/HR checks, immutable actor/reason, preview, and two-person bulk approval. | Yes | Blocks production reconciliation/enablement. |
| Unsupported eligibility dimensions | Location/job criteria are absent and cannot be inferred. | Restrict policies to supported verified employee attributes. | Yes if required | Blocks policies using unsupported dimensions. |
| Expiry downtime recovery | Available balance excludes expired tracked amounts, but auditable expiry posting is unscheduled. | Process due expiries idempotently before balance mutations and reconcile missed dates. | Operational design approval | Blocks production enablement. |

## Verification

| Check | Result |
|---|---|
| Full backend suite, forced rerun | Passed: 331 tests, 0 failures, 0 errors, 0 skipped |
| PostgreSQL integration tests | Passed: 113 tests across the ten configured integration suites |
| Flyway migration regression / Hibernate schema validation | Passed as part of the PostgreSQL-backed suite |
| Production build (`gradlew.bat build -x test`) | Passed |
| OWASP Dependency-Check, forced uncached analysis | Report generated: 273 matches/28 unique CVEs; expected task failure at CVSS 7.0 |
| `git diff --check` | Passed |
| Maven Central patch availability | HTTP 404 for Spring Framework BOM 6.2.20, Spring Security BOM 6.5.12, and Spring Data JPA 3.5.14 |

No V22/V23 migration, application code, or dependency declaration was changed
in Phase 2.2. Existing balances and ledger entries were not accessed or
modified. No production data was accessed, no scheduler or frontend was
implemented, and no allocation was enabled.

## GO / NO-GO

- **Phase 3 development: NO-GO pending explicit decisions** on cap handling,
  carry-forward order/expiry, probation/reactivation, negative balances,
  version overlaps, and reconciliation authorization, plus approval of a
  dependency remediation or residual-risk path. No scheduler or frontend
  changes were made in this phase.
- **Production enablement: NO-GO.** The dependency gate fails on unresolved
  runtime CRITICAL/HIGH findings; expiry/recovery processing, authorized
  reconciliation, and a production-compatible data rehearsal are also
  outstanding. Automatic allocation remains disabled.
