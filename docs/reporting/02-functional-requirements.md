# Functional requirements and feasibility

The business decisions supplied on 2026-12-10 conditionally approve Phase 0 and authorize Phase 1 only, subject to resolving significant security conflicts. Scope is the authenticated tenant and authorized employees; filters only narrow that scope. See [metrics](07-metric-definitions.md) for precise semantics.

Phase 2 subsequently authorized upcoming leave, pending leave, and supported distributions. Upcoming defaults to currently active employees; an explicit `employmentStatus=INACTIVE` requests the inactive cohort and must not be presented as workforce availability. Pending reports are restricted to current approver scopes; visibility and active status do not guarantee approval. Balances, utilization and turnaround are deferred because legacy coverage and business semantics are unverified.

## Approved decisions

* Current active workforce counts exclude INACTIVE employees; total, active and inactive are reported separately. Historical attendance and leave reports include relevant records for inactive employees, without inferring their historical status or exit date. This is a distinct reporting policy; operational attendance reads remain unchanged, as described in [RBAC](05-rbac-and-tenant-security.md).
* Managers see only currently authorized direct reports, never former or indirect reports; filters cannot expand scope. Employees are limited to self; Super Admin receives no unrestricted sensitive reporting access. Existing company/account restrictions remain in force.
* Use current department attribution when reliable historical data is unavailable and disclose it in API metadata and frontend integration guidance; true historical attribution is deferred.
* Validated configurable defaults: 366 inclusive days, default page 20, maximum page 100, maximum synchronous CSV 50,000 rows, maximum synchronous XLSX 25,000 rows and export audit retention 365 days. Performance validation is a release gate; no automatic destructive retention cleanup without review.
* Phase 3 authorizes the audited CSV/XLSX exports described in the [contract](04-api-contract.md). Limits are configurable but require production-like capacity validation. Audit retention is a policy setting, not automatic cleanup.

| Capability | Proposal | Availability and caveat |
|---|---|---|
| Workforce current total/active/inactive, department distribution | Current employee rows, current department including unassigned | Feasible, not historical headcount; future joining dates included and disclosed. |
| Joining trend | Bucket current employee `joining_date` within requested range | Feasible as a mutable-date listing, not a historical snapshot; exit trend deferred. |
| People on approved leave | Distinct visible employees whose currently APPROVED requests include the supplied date | Feasible, not an as-of-status reconstruction; no half-day breakdown. |
| Pending approvals | Current PENDING leave request count in approver scope | Feasible; not all possible business approvals. Employees do not get an approver queue. |
| Attendance daily/monthly, employee, department, trend | Group stored attendance by business date/month/status and current department | Feasible as recorded-status counts, including incomplete rows and inactive employees within the approved reporting scope. |
| Working time | Sum completed stored whole minutes and count incomplete rows | Feasible as elapsed, not payable, hours; all duration assigned to stored attendance date. |
| Missing punches | Existing open rows as missing checkout | Feasible, but an open row is not automatically overdue; an overdue cutoff and missing check-in require an agreed schedule. |
| Attendance %, absenteeism, inferred missing check-in | Defer | Requires effective schedules, holidays, leave, eligibility and agreed denominator/policy. Never infer unexcused absence from no row. |
| Leave status/type/trend, employee/department | Current requests overlapping range, grouped by current status/type/current department; counts are request counts | Feasible; status reflects query time, not historical status. Trend buckets by start date, with an explicit range mode. |
| Upcoming approved leave | Currently approved requests overlapping today onward in requested bounded range | Feasible; includes already-started leave still in range if explicitly stated. |
| Balance | Reuse existing operational ledger endpoint | New reports deferred: completeness is unverified. |
| Utilization | Defer percentage | No agreed denominator, allocation/expiration history completeness or payroll policy; avoid interpreting current balance as accrued entitlement. |
| Turnaround | Decision-event duration | Deferred until historical event coverage and event-selection policy are validated. |
| CSV/XLSX exports | Daily/monthly/employee attendance, leave and minimal employee directory | Proposed after shared authorization and durable audit. No payroll-ready label; no raw reasons, comments, email, phone or actor identities by default. |

## Common requirements

1. Use inclusive ISO local dates; `from <= to`, explicit bounded maximum range and format-specific export row/byte/runtime ceilings (proposed values in [API](04-api-contract.md)). Invalid input is rejected, not silently widened.
2. Date, department, employee, attendance status, leave type and employment status apply only where defined by a specific endpoint. Reject irrelevant or unknown filters. Status of an employee and department/manager assignment is **current**, even on old records.
3. Pagination and deterministic allowlisted sorting apply to row listings and large grouped result sets; totals are scoped identically to rows. Do not fetch a whole tenant into memory. Exports must use the exact same scope/filter semantics as the corresponding listing.
4. Report rows and aggregates must include enough metadata to distinguish missing, zero, unsupported and incomplete. Zero is returned only for a valid empty count/sum, not unavailable metrics. Null is allowed only as defined in the contract.
5. Minimize personally identifying fields; immutable export audit contains metadata, not report content. Identical authorization applies to CSV and XLSX. Tenant identity never comes from client input.
6. No writes except auditable export metadata; no payment/subscription implementation. Preserve existing operational APIs and make API/README updates only in approved implementation phases.

## Unresolved decisions

* Confirm manager/employee access to aggregate reports, balances and directory exports; proposal in [security](05-rbac-and-tenant-security.md) is deliberately least-privilege.
* Confirm timeout and byte ceilings; approve the XLSX library after dependency/security review.
* Confirm timestamp-bucket behavior when the company's current timezone has changed; historical timezone semantics cannot be promised without new source data.
* Confirm turnaround event selection and exclusions, export audit visibility, reliable delivery semantics and failure response.
* Decide whether to build effective-dated employment, schedule, holiday, half-day and payroll models in a separate approved project; they are not silently included in reporting.
