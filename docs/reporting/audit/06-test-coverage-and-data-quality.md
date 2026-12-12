# Phase 4A Test Coverage and Data Quality

## Actual regression result

Command:

```powershell
.\gradlew.bat test --no-daemon --rerun-tasks
```

Result: **BUILD SUCCESSFUL; 226 tests, 0 failures, 0 errors, 0 skipped, 32 suites.** The reporting integration suite contained 36 tests and the reporting properties suite one test.

The reporting tests use real PostgreSQL Testcontainers and JWT-authenticated MockMvc. They cover tenant/direct-report/self scope, inactive historical rows, reassignment, company/account/token changes, Super Admin denial, filters, pagination, CSV/XLSX parsing, output caps, audit failures, delivery interruption, POI temporary-file rejection and process-local concurrency.

## Coverage gaps

The suite does not establish:

* production-size memory or latency behavior;
* maximum-size concurrent and mixed-format exports;
* sustained runs, normal API degradation, slow clients or real network disconnects;
* production PostgreSQL skew/plans, pool limits or Azure replica behavior;
* privileged DDL/TRUNCATE audit immutability;
* complete OpenAPI schema/conformance;
* production legacy-data distributions or historical completeness.

Tests should be read as evidence of tested cases, not as proof of all stated requirements.

## Data-quality validation

The implementation correctly preserves documented limitations: current employee/department attribution, stored attendance status, incomplete checkout counts, request counts versus distinct people, inclusive leave overlap and null pending age for missing/ambiguous/future submission history. It does not fabricate attendance percentages, absenteeism, exit trends, payroll-ready time, leave balances/utilization or approval turnaround.

Synthetic legacy fixtures should additionally cover fractional/inconsistent `number_of_days`, duplicate attendance anomalies, missing timestamps, current-status changes, date boundaries/DST, multi-day overlap and empty/large cohorts. Production data quality remains unverified because no production or real employee data was accessed.

## Test-to-requirement conclusion

Security and functional scope assertions are strong for the implemented cases. The release acceptance criteria concerning memory, restarts, performance degradation, production capacity, dependency coverage and migration recovery remain open.
