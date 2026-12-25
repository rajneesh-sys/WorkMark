# WorkMark GAP 4 - Phase 3 Test and Verification Report

**Verification date:** 2026-12-25

## Test results

| Verification | Result |
|---|---|
| Full PostgreSQL 17 suite | PASS - 359 tests, 46 suites, 0 failures/errors/skips |
| Full PostgreSQL 15 suite | PASS - 359 tests, 46 suites, 0 failures/errors/skips |
| Hibernate schema validation | PASS |
| Flyway migrations V1-V26 | PASS |
| `bootJar` | PASS |
| Docker production image build | PASS - `workmark:phase3` |
| `git diff --check` | PASS |
| OWASP Dependency-Check | PASS - 176 dependencies, 0 vulnerabilities |
| OSS Index | UNAVAILABLE - missing Sonatype credentials |

## Added scheduler coverage

- Monthly, quarterly, annual/upfront discovery.
- Leap-year policy-year actual day count.
- Lookback overflow fails closed.
- Disabled mode no run or mutation.
- Dry-run no ledger mutation or completion mutation.
- `EXECUTE` blocked by the global and tenant controls.

Existing real-PostgreSQL coverage continues to verify ledger idempotency, concurrency,
migration safety, tenant isolation and FEFO/expiry behavior.

## Performance evidence

The implementation uses tenant claim keyset paging and employee keyset paging; neither loads
all companies or all employees. The run is bounded by tenant batch, employee batch and
maximum employees/postings per tenant. Synthetic tenant-scale evidence and a large-backlog
run are remaining work.

## Security gate

NVD coverage was used locally without an NVD API key and OSS Index was unavailable. The
CVSS 7.0 gate remained enforced. This is not a claim of complete vulnerability-source
coverage.
