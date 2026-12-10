# Reporting API: Phases 1 and 2

The nine read-only endpoints below are implemented under `/api/v1/reporting`. See also [OpenAPI](openapi.yaml). Existing APIs are unchanged. Authenticate with Bearer JWT; company ID is derived only from the principal. Company Admin and HR see company data, managers see current direct reports, employees see themselves where permitted, and Super Admin is denied. Historical data of inactive employees is available to authorized reporting users, unlike existing employee-specific attendance reads.

All responses use `ApiResponse` (`success`, `message`, `data`, `timestamp`). `data.metadata` contains `generatedAt`, current `timeZoneId`, `scope` (`COMPANY`, `DIRECT_REPORTS`, `SELF`), `attribution: "CURRENT"`, and `from`/`to` where applicable. Department and employment status are current, not historical; clients must disclose this. Attendance dates are stored business dates, not recomputed in the current timezone.

Common optional filters `departmentId`, `employeeId`, `employmentStatus` narrow the authorized scope. An inaccessible or nonexistent ID yields 404. Date endpoints require inclusive `from` and `to` in ISO format. Default maximum range is 366 days. `page` defaults to 0; `size` defaults to 20 with maximum 100. Limits are configurable through `app.reporting.max-date-range-days`, `app.reporting.default-page-size`, `app.reporting.max-page-size`; invalid configuration fails startup. Unknown, repeated or irrelevant parameters, invalid dates, reversed or oversized ranges, invalid enums, sizes or sorts yield 400. No client-supplied tenant ID is accepted.

`data.page` and `data.departments` use `PageResponse`: `content`, `pageNumber`, `pageSize`, `totalElements`, `totalPages`, `first`, `last`. Page totals are scoped. Group results contain observed groups only; no automatic zero-filled calendar periods. Rows are ordered deterministically; concurrent changes can shift offset pages.

| GET | Parameters beyond common filters and page | Data |
|---|---|---|
| `/workforce/summary` | None; staff and managers only | `total`, `active`, `inactive` counts and `departments` page of `{departmentId,departmentName,count}`. Null department identifies unassigned. Current status filter narrows all three counts. |
| `/workforce/joining-trend` | `from,to`; staff and managers only | `page` of `{month:"YYYY-MM",count}` from the current mutable joining date. |
| `/attendance/summary` | `from,to`, `groupBy=day|month|department`, optional `attendanceStatus` | `page` of `{key,departmentName,recordCount,present,absent,halfDay,late,onLeave,completedMinutes,incompleteCount,missingCheckoutCount}`. `key` is a date, month, or current department UUID string; null key/name means unassigned. Employee role cannot use department grouping. |
| `/attendance/records` | `from,to`, optional `attendanceStatus`, optional `sort` | `page` of `{id,employeeId,employeeCode,attendanceDate,checkInTime,checkOutTime,totalWorkingMinutes,status,employmentStatus}`. Checkout/minutes can be null. |
| `/leave/summary` | `from,to`, `groupBy=status|type|department|employee|startMonth`, optional `leaveType` | `page` of `{key,departmentName,requestCount}`. Status/type/department/employee groups count requests overlapping the range; startMonth counts only starts in the range. Employee role cannot use department grouping; employee grouping is self-scoped. |
| `/leave/requests` | `from,to`, optional `leaveType`, optional `sort` | `page` of `{id,employeeId,employeeCode,leaveType,startDate,endDate,numberOfDays,status,employmentStatus}`. Reasons/comments are excluded. |
| `/leave/upcoming` | `from,to`, optional `leaveType`, `sort` | `{metadata,requestCount,employeeCount,page}`. Current APPROVED requests intersect the inclusive range on or after company-local today. In-progress requests are included. Defaults to current ACTIVE employees; explicit `employmentStatus=INACTIVE` selects only the inactive cohort and must not be presented as workforce availability. Page rows match `/leave/requests`. |
| `/leave/pending` | optional `leaveType`, `sort`; staff/managers only; no date filter | `{metadata,pendingRequestCount,activeEmployeeRequestCount,unknownSubmissionCount,page}`. Current PENDING requests in the caller's approver scope; `activeEmployeeRequestCount` is the current ACTIVE subset, not approval eligibility. Rows: `{id,employeeId,employeeCode,leaveType,startDate,endDate,numberOfDays,employmentStatus,submittedAt,ageMinutes,activeEmployee}`. `submittedAt`/`ageMinutes` are null when unavailable; normal approval authorization, balance, policy and current-state checks still apply. |
| `/leave/pending/summary` | `groupBy=department|type`, optional `leaveType`; staff/managers only; no date filter | Standard page of `{key,departmentName,requestCount}` over the same filtered pending cohort. Null department identifies unassigned. |

Attendance status values are `PRESENT`, `ABSENT`, `HALF_DAY`, `LATE`, `ON_LEAVE`; leave type values are `CASUAL`, `SICK`, `EARNED`, `UNPAID`; current employment statuses are `ACTIVE`, `INACTIVE`. Details accept one `sort=field,asc|desc`: attendance allows `attendanceDate`, `employeeId`, `status`, `id`; leave allows `startDate`, `endDate`, `employeeId`, `status`, `id`. Default sort is ascending date; `id` is appended ascending when not explicitly chosen. Group pages have fixed order; department distribution orders current department name then ID, unassigned last.

Upcoming sorts allow `startDate`, `endDate`, `employeeId`, `id` (default `startDate,asc`). Pending sorts allow `submittedAt`, `startDate`, `employeeId`, `id` (default `submittedAt,asc`, i.e. oldest known first). Unknown submission timestamps sort last in both directions. Each new detail endpoint uses one captured instant and database snapshot per response. `unknownSubmissionCount` counts requests without exactly one valid, nonfuture SUBMITTED event. The age is whole elapsed minutes floored from that event to `metadata.generatedAt`, independent of company timezone. Existing V8 did not backfill old history.

Example:

```json
{"success":true,"message":"Attendance summary","data":{"metadata":{"generatedAt":"2026-04-02T00:00:00Z","timeZoneId":"UTC","scope":"DIRECT_REPORTS","attribution":"CURRENT","from":"2026-04-01","to":"2026-04-01"},"page":{"content":[{"key":"2026-04-01","departmentName":null,"recordCount":1,"present":1,"absent":0,"halfDay":0,"late":0,"onLeave":0,"completedMinutes":480,"incompleteCount":0,"missingCheckoutCount":0}],"pageNumber":0,"pageSize":20,"totalElements":1,"totalPages":1,"first":true,"last":true}},"timestamp":"2026-04-02T00:00:00Z"}
```

Attendance counts are stored statuses, not inferred absences. Minutes are elapsed completed time, not payroll time. Leave status is current. Joining dates, employee status and department/manager assignments can change. See [metric definitions](07-metric-definitions.md) for boundaries and omissions.

### Frontend examples and handoff

`GET /api/v1/reporting/leave/upcoming?from=2026-01-02&to=2026-01-31&size=20` returns, for example:

```json
{"success":true,"message":"Upcoming leave","data":{"metadata":{"generatedAt":"2026-01-03T00:30:00Z","timeZoneId":"America/Los_Angeles","scope":"DIRECT_REPORTS","attribution":"CURRENT","from":"2026-01-02","to":"2026-01-31"},"requestCount":1,"employeeCount":1,"page":{"content":[{"id":"00000000-0000-0000-0000-000000000001","employeeId":"00000000-0000-0000-0000-000000000002","employeeCode":"E1","leaveType":"SICK","startDate":"2026-01-02","endDate":"2026-01-03","numberOfDays":2.00,"status":"APPROVED","employmentStatus":"ACTIVE"}],"pageNumber":0,"pageSize":20,"totalElements":1,"totalPages":1,"first":true,"last":true}},"timestamp":"2026-01-03T00:30:00Z"}
```

`GET /api/v1/reporting/leave/pending?size=20` returns, for example:

```json
{"success":true,"message":"Pending leave","data":{"metadata":{"generatedAt":"2026-01-03T00:30:00Z","timeZoneId":"UTC","scope":"COMPANY","attribution":"CURRENT","from":null,"to":null},"pendingRequestCount":1,"activeEmployeeRequestCount":1,"unknownSubmissionCount":1,"page":{"content":[{"id":"00000000-0000-0000-0000-000000000001","employeeId":"00000000-0000-0000-0000-000000000002","employeeCode":"E1","leaveType":"SICK","startDate":"2026-01-10","endDate":"2026-01-10","numberOfDays":1.00,"employmentStatus":"ACTIVE","submittedAt":null,"ageMinutes":null,"activeEmployee":true}],"pageNumber":0,"pageSize":20,"totalElements":1,"totalPages":1,"first":true,"last":true}},"timestamp":"2026-01-03T00:30:00Z"}
```

Show request and unique-employee counts as separate dashboard values. Display unknown age as unavailable, never zero; show an empty state for an empty page and handle 400 validation, 401 authentication, 403 role denial and 404 inaccessible filters. Hide the pending queue from employees and all reporting from Super Admin. Display current department attribution and current employment status as such, including for historical data. Date-only leave periods use inclusive business dates; only today's boundary uses current company timezone. Do not claim approval is possible until the operational action succeeds. Pagination totals can change between requests.

New balance/utilization/turnaround reports, CSV/XLSX exports, export audit and payroll/schedule-based metrics are **not implemented**. Existing operational balance endpoints remain. Proposed later export defaults are 50,000 CSV rows, 25,000 XLSX rows, and 365-day audit retention, subject to performance validation and further approval. Oversized exports must be rejected with guidance to narrow filters; automatic destructive audit cleanup requires review.
