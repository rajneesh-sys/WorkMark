# WorkMark GAP 4 — Phase 2.1 Security Hardening and Business Rule Closure

## Status and scope

Phase 2.1 audited the dependency graph and Phase 2 entitlement/ledger code,
applied compatible dependency updates already available on the current
framework line, fixed two confirmed ledger/security gaps, and made the
dependency scan an effective CI gate. No scheduler, frontend, production
reconciliation, production access, or automatic allocation was added or
enabled. No Flyway migration was changed.

**Recommendation:** NO-GO for Phase 3 development until the blocking business
rules below are approved. NO-GO for production enablement: high-severity
runtime dependencies remain unresolved, CI now correctly fails on them, and
the production expiry worker/reconciliation controls do not yet exist.

## Dependency security audit

### Scan configuration, discrepancy, and counts

The current Dependency-Check 12.2.2 configuration scans
`productionRuntimeClasspath` and `testRuntimeClasspath`. The test configuration
was listed in Gradle, but the plugin's default `skipTestGroups = true` meant
the earlier run analyzed production only. Setting `skipTestGroups = false`
made the test analysis explicit; the log now reports both configurations.
CI uploads both HTML and JSON reports.

The historical successful CI run (workflow run `50378743046`, job
`155425079491`) used `runtimeClasspath` and logged “Found 0 vulnerabilities,”
but did not record resolved dependency counts or NVD feed timestamps. The
configuration was not empty: `runtimeClasspath` resolved the application's
production runtime graph. Consequently, the exact cause of that zero result
cannot be proven from the retained log. It is not evidence that the graph was
clean. The old report and current scan do not establish whether the old result
was caused by feed state, analyzer behavior, or another environmental factor.
The discovered `skipTestGroups` setting explains the missing test findings in
the recent run, but does **not** explain the historical production zero.

The final JSON report contains **273 dependency/CVE matches and 28 unique
CVEs**: 246 matches/25 CVEs in production runtime and 27 matches/3 additional
CVEs in test-only dependencies. There are 25 flagged component records: 20
production-runtime records and 5 test-only records. Severity totals across
both scopes are:

| Severity | Unique CVEs | Production | Test-only additions |
|---|---:|---:|---:|
| CRITICAL | 7 | 7 | 0 |
| HIGH | 11 | 9 | 2 |
| MEDIUM | 9 | 8 | 1 |
| LOW | 1 | 1 | 0 |

The earlier Phase 2 baseline report recorded 835 vulnerability records, 42
flagged dependencies, and 125 distinct CVEs on a production-runtime scan.
After compatible updates, the comparable production scan is down to 246
matches and 25 unique CVEs. The final expanded scan adds the test-only scope;
its total is therefore not directly comparable to the old production-only
report. The intermediate scan before the Swagger UI update contained 287
matches and 46 unique CVEs.

NVD data in the final report was checked at `2026-12-19T16:31:45+0530` and
last modified at `2026-12-19T08:38:36Z`. No local `NVD_API_KEY` was configured;
the NVD scan completed. OSS Index was disabled because its required
credentials were unavailable. No suppression file or blanket CVE suppression
was found or added. The report's product/version matches are genuine for the
identified artifacts. A match does not, by itself, prove that WorkMark exposes
the affected feature; applicability is assessed below.

### Flagged dependency inventory and paths

| Dependency/version | Scope and path | Findings |
|---|---|---|
| Spring Framework modules `6.2.19` (`spring-aop`, `spring-aspects`, `spring-beans`, `spring-context`, `spring-context-support`, `spring-core`, `spring-expression`, `spring-jcl`, `spring-jdbc`, `spring-orm`, `spring-tx`, `spring-web`, `spring-webmvc`) | Production runtime, transitive from Spring Boot starters/BOM (`build.gradle.kts:12,28-33`); also present in test runtime | 17 Spring Framework CVEs listed in the CVE table below |
| `spring-test:6.2.19` | Test-only, transitive from `spring-boot-starter-test` (`build.gradle.kts:46`) | Same 17 Spring Framework CVEs; adds no unique CVEs |
| Spring Security modules `6.5.11` (`config`, `core`, `crypto`, `web`) | Production runtime, transitive from `spring-boot-starter-security` (`build.gradle.kts:30`); also present in tests | Five Spring Security CVEs listed below |
| `spring-security-test:6.5.11` | Test-only, direct (`build.gradle.kts:47`) | Same five Spring Security CVEs; adds no unique CVEs |
| `spring-data-jpa:3.5.13` | Production runtime, transitive from `spring-boot-starter-data-jpa` (`build.gradle.kts:29`) | CVE-2026-47834 |
| `swagger-ui:5.36.0` with bundled DOMPurify `3.4.17` in `swagger-ui-bundle.js` and `swagger-ui-es-bundle.js` | Production runtime, direct WebJar (`build.gradle.kts:40-41`) | CVE-2026-144292 and CVE-2026-140391 in each bundle |
| Shaded Apache HttpComponents: HttpClient `5.0.3`, HttpCore `5.0.2`, HttpCore H2 `5.0.2`, inside `docker-java-transport-zerodep:3.4.2` | Test-only transitive path: `testcontainers:junit-jupiter:1.21.3` / `testcontainers:postgresql:1.21.3` → Testcontainers modules resolved at `1.21.4` → docker-java `3.4.2` (`build.gradle.kts:48-49`) | CVE-2026-64607, CVE-2026-54399, CVE-2026-54428 |

The Spring, Spring Security, and Spring Data libraries are transitive managed
versions; the WebJar and testcontainers declarations are direct. The
Testcontainers findings are restricted to test execution and arrive embedded
in the docker-java transport jar. They are not on the deployed application
runtime classpath.

### Deduplicated CVE details

Fixed versions below are the release boundaries identified by the final scan
or the referenced upstream advisories. Where the public compatible release
was not available from Maven Central when checked, the fixed boundary is not
represented as an available upgrade.

| CVE | Severity / CVSS 3.x | Affected resolved version(s) | Fixed release boundary |
|---|---|---|---|
| CVE-2026-47884 | CRITICAL / 9.8 | Spring Framework `6.2.19` | `6.2.20`; other branches include `6.1.29`, `6.0.31`, `5.3.50`, `5.2.26`, `7.0.8.1` |
| CVE-2026-47890 | CRITICAL / 9.8 | Spring Framework `6.2.19` | `6.2.20` or `7.0.8.1` |
| CVE-2026-47891 | CRITICAL / 9.8 | Spring Framework `6.2.19` | `6.2.20`; other branches include `6.1.29`, `6.0.31`, `5.3.50`, `5.2.26`, `7.0.8.1` |
| CVE-2026-47892 | CRITICAL / 9.8 | Spring Framework `6.2.19` | `6.2.20`; other branches include `6.1.29`, `6.0.31`, `5.3.50`, `5.2.26`, `7.0.8.1` |
| CVE-2026-59270 | CRITICAL / 9.1 | Spring Security `6.5.11` | `6.5.12` on the compatible line; other branches include `6.4.19`, `5.8.28`, `5.7.26`, `7.0.6.1`, `7.1.0.1` |
| CVE-2026-59283 | CRITICAL / 9.1 | Spring Framework `6.2.19` | `6.2.20`; other branches include `6.1.29`, `6.0.31`, `5.3.50`, `5.2.26`, `7.0.8.1` |
| CVE-2026-59313 | CRITICAL / 9.8 | Spring Framework `6.2.19` | No upstream fixed version was encoded in the final scan data |
| CVE-2026-41707 | HIGH / 7.4 | Spring Security `6.5.11` | `6.5.12` |
| CVE-2026-47841 | HIGH / 7.4 | Spring Security `6.5.11` | `6.5.12` |
| CVE-2026-47885 | HIGH / 7.5 | Spring Framework `6.2.19` | `6.2.20` or `7.0.8.1` |
| CVE-2026-47886 | HIGH / 7.5 | Spring Framework `6.2.19` | `6.2.20`; other branches include `6.1.29`, `6.0.31`, `5.3.50`, `5.2.26`, `7.0.8.1` |
| CVE-2026-47888 | HIGH / 7.5 | Spring Framework `6.2.19` | `6.2.20`; other branches include `6.1.29`, `6.0.31`, `5.3.50`, `5.2.26`, `7.0.8.1` |
| CVE-2026-47889 | HIGH / 7.5 | Spring Framework `6.2.19` | `6.2.20` or `7.0.8.1` |
| CVE-2026-47893 | HIGH / 7.5 | Spring Framework `6.2.19` | `6.2.20`; other branches include `6.1.29`, `6.0.31`, `5.3.50`, `5.2.26`, `7.0.8.1` |
| CVE-2026-59282 | HIGH / 7.5 | Spring Framework `6.2.19` | `6.2.20`; other branches include `6.1.29`, `6.0.31`, `5.3.50`, `5.2.26`, `7.0.8.1` |
| CVE-2026-54399 | HIGH / 7.5 | Test-only shaded HttpCore `5.0.2` | Apache HttpComponents Core `5.4.3` or `5.5.0-beta2` and later |
| CVE-2026-54428 | HIGH / 7.5 | Test-only shaded HttpCore H2 `5.0.2` | Apache HttpComponents Core `5.4.3` or `5.5.0-beta2` and later |
| CVE-2026-59276 | MEDIUM / 5.9 | Spring Security `6.5.11` | `6.5.12` |
| CVE-2026-47834 | MEDIUM / 6.5 | Spring Data JPA `3.5.13` | `3.5.14`; other branches include `3.4.16`, `4.0.6.1`, `4.1.0.1` |
| CVE-2026-47842 | MEDIUM / 6.5 | Spring Security `6.5.11` | `6.5.12` |
| CVE-2026-47883 | MEDIUM / 6.1 | Spring Framework `6.2.19` | `6.2.20` or `7.0.8.1` |
| CVE-2026-47887 | MEDIUM / 6.1 | Spring Framework `6.2.19` | `6.2.20`; other branches include `6.1.29`, `6.0.31`, `5.3.50`, `5.2.26`, `7.0.8.1` |
| CVE-2026-59280 | MEDIUM / 4.3 | Spring Framework `6.2.19` | `6.2.20`; other branches include `6.1.29`, `6.0.31`, `5.3.50`, `5.2.26`, `7.0.8.1` |
| CVE-2026-59281 | MEDIUM / 6.1 | Spring Framework `6.2.19` | `6.2.20`; other branches include `6.1.29`, `6.0.31`, `5.3.50`, `5.2.26`, `7.0.8.1` |
| CVE-2026-140391 | MEDIUM | DOMPurify `3.4.17` bundled by Swagger UI | DOMPurify `3.4.18` or later |
| CVE-2026-64607 | MEDIUM / 5.3 | Test-only shaded HttpClient `5.0.3` | HttpClient `5.6.3` or later |
| CVE-2026-59314 | LOW / 3.7 | Spring Framework `6.2.19` | No upstream fixed version was encoded in the final scan data |
| CVE-2026-144292 | HIGH | DOMPurify `3.4.17` bundled by Swagger UI | DOMPurify `3.5.0` or later |

### Applicability and remediation assessment

- **Spring Framework:** scanner matches are valid at the library/version
  level, but several advisories require feature-specific conditions. Examples
  include `XsltView` use for CVE-2026-47884, attacker-controlled SpEL with an
  enabled compiler and `SimpleEvaluationContext` for CVE-2026-59283, and
  Spring's functional web stack for CVE-2026-59313. WorkMark is a Spring MVC
  application; the reviewed code did not show these feature paths. This
  reduces demonstrated exploitability, but is not a substitute for vendor
  fixes.
- **Spring Data JPA:** CVE-2026-47834 requires an unsanitized user-controlled
  sort passed to a native query. The independent review found no repository
  method that combines a native pageable/sort query with user-controlled sort
  input. Existing sort fields are bounded/validated. The affected version
  still requires upgrade when a compatible fixed release is available.
- **Spring Security:** the findings are library-level matches; features such
  as LDAP/WebAuthn-specific paths were not identified in WorkMark. No
  suppressions were added.
- **Swagger UI / DOMPurify:** the component match is exact; exploitation
  depends on vulnerable sanitizer options/reparse behavior. WorkMark has not
  demonstrated that chain, but Swagger UI remains a production-served asset.
  Version `5.36.0` still bundles DOMPurify `3.4.17`; no newer compatible
  WebJar containing the required fixes was available during this audit.
- **Testcontainers / Apache HttpComponents:** findings are test-only and
  embedded in docker-java's zero-dependency transport. The relevant input
  would be controlled by the test Docker endpoint, not an application
  network listener. Upgrading to Testcontainers 2.x is a major test-infra
  change and its published docker-java line still embeds older HttpComponents
  than the fixes identified here. Do not blanket-suppress these findings;
  revisit when upstream publishes a fixed transport.

Compatible updates already applied in `build.gradle.kts` include Spring Boot
`3.5.16`, Springdoc `2.8.17`, Commons Lang `3.22.0`, Jackson BOM `2.21.10`,
Log4j `2.25.6`, PostgreSQL JDBC `42.7.15`, Tomcat `10.1.63`, and Swagger UI
WebJar `5.36.0`. Lombok was moved from runtime implementation to
compile-only/test-compile-only. The updates were compatible with Java 21,
Gradle 8.14.3, the current Spring Boot 3.5 line, PostgreSQL, Flyway, and Apache
POI under the tests/build. Jackson, Log4j, PostgreSQL JDBC, and Tomcat findings
from the earlier scan no longer appear. Spring Framework `6.2.20`, Spring
Security `6.5.12`, and Spring Data JPA `3.5.14` were not available from public
Maven Central metadata at the time checked; using enterprise-only patch
artifacts or moving to a major Boot/Spring line requires approval. No major
framework upgrade or broad suppression was made.

## Independent Phase 2 correctness/security audit

### Confirmed findings and fixes

1. **Stale/out-of-order accrual calculations could mis-credit concurrent
   periods.** The posting service now locks the employee and reconciles from
   persisted earned entitlement to the cumulative rounded target. A
   PostgreSQL regression test covers concurrent, out-of-order calculations.
2. **Restoration after source expiry could make expired leave spendable.**
   Restoration now traces source lots and writes an auditable expiry against
   restored amounts when a prior expiry exists.
3. **Expired carry-forward could still be spent before its expiry transaction
   ran.** The balance query now subtracts the unconsumed remainder of an
   expired tracked carry-forward lot when no effective expiry operation is
   present. It preserves amounts already consumed, does not mutate ledger
   rows, and stops restored amounts from becoming spendable after expiry. The
   later expiry operation remains necessary for the immutable audit ledger.
   PostgreSQL regression coverage checks balance immediately after expiry
   but before ledger expiry posting, and restoration after an unprocessed
   expiry.
4. **Dependency-Check findings did not fail CI.** Gradle now uses
   `failBuildOnCVSS = 7.0F`. CI's required dependency-scan job fails when a
   finding at or above this configured threshold remains, preventing the
   publish job from proceeding. The analyzer is not disabled and findings are
   not suppressed.

The independent review found no issue in tenant-scoped lookups/composite
tenant constraints, ledger idempotency and employee-row locking, transaction
rollback, `UNPAID` exclusion, existing-employee automatic-credit gating,
policy-year transition reconciliation, or read-only previews. Leave
consumption does not increment earned entitlement. Existing employees with
legacy/untracked history remain excluded from automatic credits until
explicit reconciliation.

The Phase 1 worker shutdown errors were reproduced as test-context/container
lifecycle errors: scheduled workers outlived class-scoped Testcontainers
instances while Spring contexts remained cached. The test-only
`CloseTestContextAfterClass` lifecycle fix closes those contexts after each
class. The full suite now passes without the prior connection-refused worker
traces; no database errors were suppressed in application code.

### Remaining limitations

- `expireCarryForward` is ledger-backed but no production caller/scheduler
  exists. The balance query now prevents spending after expiry even during
  downtime, but Phase 3 must post auditable expiry transactions and reconcile
  missed expiries before enabling production allocation.
- Reversals of restoration credits remain unsupported because a restored
  amount cannot yet be represented as a new independent source lot.
- Legacy untracked ledger rows cannot safely be assigned source-lot
  provenance. Their current net balance can be assessed read-only but not
  automatically carried, expired, reversed, or reconciled.
- No authorized policy-adjustment/reversal/reconciliation HTTP workflow is
  implemented in Phase 2.
- Department-based eligibility exists; location/job classification
  eligibility is not supported by the current employee model.
- The test-only Apache findings and runtime Spring/Swagger findings remain;
  the scan gate now blocks CI at CVSS 7.0 or above.

## Outstanding business decisions and rollout blockers

| Decision / safeguard | Impact | Options and trade-offs | Recommendation | Explicit approval? | Phase 3 impact |
|---|---|---|---|---|---|
| Maximum-balance clipping | Current code clips and does not queue earned entitlement above the cap. Deferring it can create later large credits; forfeiting it can reduce entitlement. | Forfeit capped amount (simple/reconciles to current cap); defer it (preserves entitlement but needs a queue and expiry rule). | Retain forfeiture only if policy explicitly states cap is a hard forfeiture; otherwise defer with a tracked entitlement backlog. | Yes | Blocks accrual semantics until selected; production is blocked either way until tested. |
| Carry-forward consumption order | Determines which lot is consumed first and which entitlement expires. The query currently uses earliest expiry, then oldest effective date/ID. | FEFO/FIFO; newest-first; proportional depletion. FEFO preserves later-expiring leave but differs from other choices. | Approve FEFO (earliest expiry, then oldest source) as the deterministic rule. | Yes | Blocks production; worker/ledger development can implement behind disabled flag. |
| Carry-forward expiry rule | Current implementation treats zero months as no expiry; otherwise expiry is company-local at the same calendar day/month offset from carry-on. | No expiry; fixed number of months; fixed date; employee-specific expiry. Complexity and employee expectations differ. | Keep the current policy-configured month rule, and document whether the expiry date itself is eligible (current comparison treats it as expired at start of that date). | Yes | Blocks expiry-worker acceptance and production enablement. |
| Policy changes and entitlement decreases | Current rule splits eligible days at effective boundaries; past credited leave is not clawed back. Decreases that require a negative adjustment need authorization. | Prospective-only change; retroactive recalculation with adjustment; preserve accrued balance and adjust only future periods. | Use prospective effective-date treatment; never automatically claw back; route negative adjustments through authorized reconciliation. | Yes, for business semantics | Blocks policy-transition production cases; development may proceed with explicit rule. |
| Probation, waiting period, reactivation | Current implementation uses the later completion date (max, not sum), and reactivation resumes at the new effective date without reapplying initial waiting/probation. | Add durations; use max; reapply waiting after each reactivation; treat only first hire. | Keep max-duration and no re-waiting on reactivation unless policy explicitly says otherwise. | Yes | Blocks eligibility acceptance; production blocked for affected policies. |
| Negative balances | Policy flag controls whether transactions can leave a negative balance. The permitted roles, limits, and reporting consequences need business agreement. | Never negative; allow only with explicit policy and ceiling; allow authorized exceptions. | Default to disallow; allow only by policy, with an explicit cap and auditable approval path. | Yes | Blocks production if any tenant enables it without finalized limits/authorization. |
| Legacy manual credits and historical balances | Existing entries have no V23 source provenance and may include consumed or ambiguous credits. Automatic accrual must not double-credit them. | Import only verified history; seed a reviewed opening balance; leave unresolved balances untouched. Each has data-preparation cost. | Keep all historical rows unchanged; use a read-only report, classify known balances, and apply only explicitly approved adjustment operations. | Yes, explicit reconciliation approval | Blocks automatic allocation for existing employees; does not block isolated scheduler development. |
| Historical consumption and carry-forward provenance | Consumption of tracked lots is recorded; legacy consumption cannot be reconstructed reliably from net balance alone. | Infer from requests/history (risk of wrong attribution); use net opening balance without lot expiry; manual source mapping. | Do not infer. Require audited source mapping or exclude ambiguous legacy amounts from lot-based carry-forward/expiry pending review. | Yes | Blocks legacy employee activation and production reconciliation. |
| Employment-history gaps and joining-date corrections | Missing intervals are not inferred. Corrections are event-audited and do not rewrite old ledger rows; historical entitlement impact remains a controlled adjustment. | Reconstruct from HR records; start eligibility at a verified date; leave employee blocked until approved. | Require verified HR evidence and an authorized correction event; reconcile deltas separately. | Yes for each retrospective correction/process | Blocks affected employees, not all Phase 3 development. |
| Policy-version overlap/idempotency | Idempotency keys include policy version/year/period; same-operation retries are protected. Overlapping effective versions or policy-year boundary changes can still need reconciliation instead of silent recalculation. | Reject overlaps; define precedence; split by effective dates and require explicit adjustment for ambiguous overlap. | Reject ambiguous overlaps and require explicit effective intervals; use adjustment transactions for historical corrections. | Yes | Blocks allocation for overlapping/ambiguous policy history; scheduler can be developed without enabling it. |
| Restoration reversal provenance | Reversing a restoration credit cannot safely identify a new source lot in the current model. | Add child-lot provenance; disallow reversal and require a compensating authorized adjustment. | Keep direct reversal blocked; use a reasoned compensating adjustment until source-lot semantics are added. | Yes | Blocks only use of this operation; not scheduler development. |
| Authorization and reconciliation workflow | Phase 2 has service-level actor/reason metadata but no authorized HTTP reconciliation/adjustment interface. | Add Company Admin/HR role-checked APIs with preview/approval; perform controlled out-of-band adjustments. | Require role checks, two-person approval for bulk reconciliation, and immutable actor/reason before production. | Yes | Blocks production reconciliation and enablement; API design can be Phase 3/rollout work. |
| Eligibility dimensions beyond department | Location/job criteria are absent from the model and cannot be inferred. | Restrict policies to supported attributes; extend employee data model; manual group assignment. | Restrict automatic eligibility to supported criteria until the company supplies verified attributes. | Yes if such policies are required | Blocks policies using unsupported dimensions, not general scheduler work. |
| Due expiry during downtime | Balances now exclude expired unconsumed carry-forward immediately; audit expiry entries still require a reliable process. | Run a bounded scheduled expiry processor before consumption/accrual; block leave approval when expiry reconciliation fails. | Phase 3 should process due expiry before balance mutation and reconcile missed dates idempotently; keep transactions atomic and tenant-isolated. | No policy decision; operational design approval required | Blocks production enablement; not calculation-service development. |

## Migration and GAP compatibility

V22 and V23 were reviewed and remain additive. They were not changed during
Phase 2.1. Existing ledger rows, leave requests, balances, and policy history
are not deleted or rewritten. The Phase 2 migrations add policy/employment
history, operation idempotency, and source-lot provenance. Existing rows
remain untracked and are explicitly gated from automatic allocation.

The existing GAP 2/GAP 3 APIs continue to use the original ledger and
balance-query contract; the expiry fix changes only how an already-expired
tracked carry-forward lot contributes to the as-of available balance. Full
PostgreSQL-backed tests run Flyway and Hibernate schema validation
(`ddl-auto: validate`). Production schema/data was not accessed, so rollout
compatibility with the actual production dataset remains unverified and must
be established by a read-only deployment rehearsal.

## Modified files

- `build.gradle.kts` — compatible dependency pins, test-scope scan inclusion,
  and CVSS 7.0 CI failure threshold.
- `.github/workflows/ci.yml` — production/test scan naming and HTML/JSON
  report artifacts.
- `src/main/java/com/workmark/leave/service/LeaveAccrualLedgerService.java` —
  cumulative accrual reconciliation and restoration expiry handling.
- `src/main/java/com/workmark/leave/repository/LeaveBalanceEntryRepository.java`
  — exclude expired, unconsumed tracked carry-forward entitlement from
  available balance before the explicit expiry transaction is posted.
- `src/test/java/com/workmark/leave/service/LeaveLedgerConcurrencyIntegrationTest.java`
  — concurrent stale accrual, unprocessed expiry, and restoration regressions.
- `docs/leave/PHASE_2_1_IMPLEMENTATION_REPORT.md` — this report.

V22/V23 migration files were not modified.

## Verification

| Check | Result |
|---|---|
| Targeted PostgreSQL ledger integration suite | Passed |
| Full backend suite | Passed: 331 tests, 0 failures, 0 errors, 0 skipped |
| Flyway migration regression and Hibernate schema validation | Passed as part of PostgreSQL-backed suite |
| Production build (`gradlew.bat build -x test`) | Passed |
| OWASP Dependency-Check, forced full run | Analysis/report generation completed; 273 matches / 28 unique CVEs reported |
| CVSS gate | Expected failure: vulnerabilities at/above 7.0 remain; CI publishing is therefore blocked |
| `git diff --check` | Passed after final report and code edits |
| Dependency scan/test scope | Verified log analyzes both production and test runtime |

The scan gate failure is an expected security result, not a scanner execution
failure. Local OSS Index analysis was unavailable without its separate
credentials.

## GO / NO-GO

- **Phase 3 development: NO-GO pending explicit approval** of cap handling,
  lot consumption order, expiry date semantics, probation/reactivation
  treatment, and negative-balance rules. Once those are decided, isolated
  scheduler/recovery development can proceed with allocations disabled.
- **Production enablement: NO-GO.** Runtime CRITICAL/HIGH findings remain;
  the dependency gate fails; expiry transaction processing and authorized
  historical reconciliation are not deployed; production data/schema
  rehearsal has not occurred. Do not enable automatic allocation until all
  production dependencies are patched or explicitly risk-accepted, unresolved
  policies are approved, reconciliation is authorized, and expiry/recovery
  controls pass tenant-isolation and concurrency testing.

### References

- [NVD: CVE-2026-144292](https://nvd.nist.gov/vuln/detail/CVE-2026-144292)
- [Red Hat: CVE-2026-47834](https://access.redhat.com/security/cve/cve-2026-47834)
- [Spring Expression advisory: CVE-2026-59283](https://advisories.gitlab.com/maven/org.springframework/spring-expression/CVE-2026-59283/)
- [Apache HttpClient advisory: CVE-2026-64607](https://advisories.gitlab.com/maven/org.apache.httpcomponents.client5/httpclient5/CVE-2026-64607/)
- [Apache HttpCore advisory: CVE-2026-54399](https://advisories.gitlab.com/maven/org.apache.httpcomponents.core5/httpcore5/CVE-2026-54399/)
- [Testcontainers issue: shaded HttpComponents applicability](https://github.com/testcontainers/testcontainers-java/issues/11973)
