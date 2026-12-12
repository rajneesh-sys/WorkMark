# Phase 4A Dependency and Supply-Chain Audit

## Configuration reviewed

Direct runtime dependencies include Spring Boot web/data/security/validation/actuator/mail, Flyway PostgreSQL, PostgreSQL JDBC, JJWT 0.12.6, springdoc 2.8.13, Commons CSV 1.14.1 and Apache POI OOXML 6.0.0 ([build.gradle.kts](../../build.gradle.kts)). OWASP Dependency-Check scans `runtimeClasspath` only ([build.gradle.kts:54](../../build.gradle.kts#L54)).

The local command:

```powershell
.\gradlew.bat dependencyCheckAnalyze --no-daemon
```

completed successfully and reported **0 vulnerabilities**. Its output also stated that no NVD API key was supplied and the Sonatype OSS Index Analyzer was disabled because credentials were missing. The generated report is [dependency-check-report.html](../../build/reports/dependency-check-report.html).

## Assessment

Zero reported findings is not proof of no vulnerabilities. The unavailable OSS Index analyzer, absent NVD key/data freshness assurance and lack of a configured CVSS failure threshold leave coverage and enforcement incomplete. No dependency was changed and no analyzer was disabled to force success.

Apache POI is relevant to the memory-only export claim. The code calls `writeAvoidingTempFiles`, and the integration test rejects POI temp-file creation for the tested path, but library release/advisory review and broad filesystem behavior remain release gates. Commons CSV is used for escaping; its formula safety still depends on the application’s `safe` transformation.

## Finding

**F4A-003 — MEDIUM:** incomplete vulnerability analyzer coverage and policy enforcement. Resolve with current NVD data, approved OSS Index/Guide credentials where required, review of direct/transitive licenses and advisories, and an explicit severity threshold in CI. Preserve report upload on failure and do not expose credentials.

## CI observations

CI runs the scan and uploads the report, but the reviewed workflow does not establish a severity failure threshold. The production image is rebuilt during deployment rather than promoted as an immutable tested digest; this is a separate supply-chain/reproducibility risk to address before production.
