# Reporting RBAC and tenant security

Approved role boundaries apply. Existing authority is `CurrentUser`, `CurrentTenant` and `EmployeeAccessPolicy`, not client-provided IDs. Role checks and row scoping are separate mandatory controls.

Exports capture the initially filtered authorized employee scope in a repeatable-read snapshot and revalidate it, the JWT, account, company, role and filters before delivery. A reduced or unverifiable scope rejects the whole file; newly authorized employees are not added. The captured scope is conservative: it can include employees without matching fact rows, so unrelated scope loss or more than the configured scope cap can reject an otherwise small report. Checks are set-based. Changes after the final check cannot recall delivered bytes; changes reversed between checks may not be detected.

## Approved decision: inactive attendance records

The approved requirement includes relevant historical attendance for inactive employees, including currently authorized direct reports. Existing [AttendanceService](../../src/main/java/com/workmark/attendance/service/AttendanceService.java) calls `activeEmployee(..., false)` for employee-specific attendance and monthly summary reads and rejects INACTIVE employees with 409. It is an additional service-level read restriction beyond [EmployeeAccessPolicy](../../src/main/java/com/workmark/employee/service/EmployeeAccessPolicy.java); daily attendance listings have different behavior. A new endpoint that returns those rows could therefore disclose data that the existing employee-specific read path rejects, even if tenant and current-manager predicates remain intact.

The user explicitly authorizes new read-only reporting endpoints to expose relevant historical records of inactive employees to otherwise authorized users. Tenant isolation and current direct-report scope remain mandatory, including for aggregates. Former reports remain inaccessible; existing operational endpoints, employee activation checks, JWT validation, company suspension and account revocation must not change. This is a reporting-specific authorization decision, not a bypass of operational methods.

| Operation | Company admin / HR | Manager | Employee | Super Admin |
|---|---|---|---|---|
| Workforce summary, distribution, joining, pending | Company | Current direct reports | Deny; no approver queue | Deny |
| Upcoming approved leave | Company | Current direct reports | Self only | Deny |
| Attendance/leave records and summaries | Company | Current direct reports | Self only | Deny |
| Department grouping | Company | Current direct reports only | Deny | Deny |
| Employee leave grouping | Company | Current direct reports only | Self only | Deny |
| Balances | Company | Current direct reports, pending business approval | Self, pending business approval | Deny |
| Turnaround | Company | Current direct reports | Deny | Deny |
| Attendance/leave export | Same rows as corresponding listing | Same | Self | Deny |
| Directory export | Company | Current direct reports | Deny | Deny |

No automatic manager self inclusion: current shared policy tests direct-report relation, not the manager's own employee ID. Employee self-service for managers would require an explicit separate authorization decision. Current-manager membership controls access to historical rows, so reassignment immediately changes future access; no recursive subordinate access. Unlinked employee/manager principals fail closed. For an explicit ID, apply the same scoped lookup and generic not-found behavior for inaccessible and nonexistent records. Do not echo filter IDs in errors. Super Admin has platform-level company administration but no default sensitive reporting role, even if a future principal were erroneously tenant-linked.

Pending reports are available only to Company Admin, HR and managers and include only their existing operational approver scope. `pendingRequestCount` counts that scoped team queue; `activeEmployeeRequestCount` is its subset for currently active employees, a necessary condition for approval, not a promise of eligibility. Rejection, balances, policies and concurrent state are governed by the unchanged operational workflow. Employee self-service never grants access to the pending approval queue. Upcoming defaults to active employees; an explicit inactive filter is a current-status cohort, not a historical status reconstruction or availability claim.

## Defense in depth

* Authenticate with existing version/company-state checks. Check company and role again at the service boundary and derive a non-null scope; restrict the actual SQL on every path including existence checks, joins, aggregate/count queries, sort, exports and audit lookups.
* A department filter must only narrow authorized employees. Empty or unauthorized departments must not reveal other employees via metadata, counts, errors or timing-dependent existence probes. Never resolve a supplied employee or department globally then use it as authorization.
* All joins include both tenant and entity identity, even where UUIDs are globally unique. DB composite FKs reinforce data integrity but do not authorize a query; no PostgreSQL row-level-security assumption.
* Apply the reporting-specific inactive-record decision above; do not claim operational-read equivalence. Archived/suspended company requests must be rejected by the existing active-company authentication check.
* Aggregate results are sensitive: enforce scope before group and count, including zero/total metadata and pagination. Avoid department-name leakage from joins to unauthorized departments. Limit repeated and overlapping queries; whether stronger inference protection (minimum cohorts/suppression/rate limits) is required is an explicit product/security decision, not a substitute for scope.
* Match export and listing field/row authorization. Minimize fields and audit initiation and outcome durably. Review temporary files, logs, database audit access, error handling, retention and deletion policies. Escaping CSV syntax does not prevent spreadsheet formulas; XLSX text must never become formulas.
* For multi-batch or asynchronous delivery, authorize and define revalidation/transaction snapshots explicitly. Revocation and reassignment during delivery cannot be made retroactive for bytes already sent. No long-lived unscoped jobs, tokens in URLs or plaintext report persistence.

Security tests must exercise the real HTTP principal and PostgreSQL queries with two tenants, two managers, their reports, self, inactive/unlinked users, and Super Admin. Test every endpoint family, grouped totals/count queries, explicit IDs, filters, pagination, formats and exports. Mock-only policy tests are insufficient.
