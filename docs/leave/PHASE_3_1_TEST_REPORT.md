# WorkMark GAP 4 - Phase 3.1 Test Report

**Verification date:** 2026-12-25

## PostgreSQL and build results

| Verification | Result |
|---|---|
| PostgreSQL 17 full suite | PASS - 361 tests, 46 suites, zero failures/errors/skips |
| PostgreSQL 15 full suite | PASS - 361 tests, 46 suites, zero failures/errors/skips |
| Flyway clean upgrade through V27 | PASS |
| Hibernate schema validation | PASS |
| `bootJar` | PASS |
| Docker image `workmark:phase3.1` | PASS |
| `git diff --check` | PASS |
| OWASP Dependency-Check | PASS - 176 dependencies, zero vulnerabilities |
| OSS Index | UNAVAILABLE - missing credentials |

## Added lifecycle coverage

- FEFO equal-expiry tie-break is exercised by the real PostgreSQL ledger integration suite.
- Due carry-forward expiry is reconciled before consumption during delayed scheduler processing.
- Existing carry-forward, expiry, cancellation, restoration, reversal and stale accrual tests pass.

## Safety

The disabled/dry-run boundary is unchanged. No Phase 3.1 path mutates balances in dry-run mode.
The V25 global rollout remains false and no production database/Azure resource was accessed.
