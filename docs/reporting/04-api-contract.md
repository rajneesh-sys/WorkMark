# Phase 1 reporting API

The six read-only endpoints below are implemented under `/api/v1/reporting`. See also [OpenAPI](openapi.yaml). Existing APIs are unchanged. Authenticate with Bearer JWT; company ID is derived only from the principal. Company Admin and HR see company data, managers see current direct reports, employees see themselves where permitted, and Super Admin is denied. Historical data of inactive employees is available to authorized reporting users, unlike existing employee-specific attendance reads.

All responses use `ApiResponse` (`success`, `message`, `data`, `timestamp`). `data.metadata` contains `generatedAt`, current `timeZoneId`, `scope` (`COMPANY`, `DIRECT_REPORTS`, `SELF`), `attribution: "CURRENT"`, and `from`/`to` where applicable. Department and employment status are current, not historical; clients must disclose this. Attendance dates are stored business dates, not recomputed in the current timezone.

Common optional filters `departmentId`, `employeeId`, `employmentStatus` narrow the authorized scope. An inaccessible or nonexistent ID yields 404. Date endpoints require inclusive `from` and `to` in ISO format. Default maximum range is 366 days. `page` defaults to 0; `size` defaults to 20 with maximum 100. Limits are configurable through `app.reporting.max-date-range-days`, `app.reporting.default-page-size`, `app.reporting.max-page-size`; invalid configuration fails startup. Unknown, repeated or irrelevant parameters, invalid dates, reversed or oversized ranges, invalid enums, sizes or sorts yield 400. No client-supplied tenant ID is accepted.

`data.page` and `data.departments` use `PageResponse`: `content`, `pageNumber`, `pageSize`, `totalElements`, `totalPages`, `first`, `last`. Page totals are scoped. Group results contain observed groups only; no automatic zero-filled calendar periods. Rows are ordered deterministically; concurrent changes can shift offset pages.

| GET | Parameters beyond common filters and page | Data |
|---|---|---|
| `/workforce/summary` | None; staff and managers only | `total`, `active`, `inactive` counts and `departments` page of `{departmentId,departmentName,count}`. Null department identifies unassigned. Current status filter narrows all three counts. |
| `/workforce/joining-trend` | `from,to`; staff and managers only | `page` of `{month:"YYYY-MM",count}` from the current mutable joining date. |
| `/attendance/summary` | `from,to`, `groupBy=day|month|department`, optional `attendanceStatus` | `page` of `{key,departmentName,recordCount,present,absent,halfDay,late,onLeave,completedMinutes,incompleteCount,missingCheckoutCount}`. `key` is a date, month, or current department UUID string; null key/name means unassigned. Employee role cannot use department grouping. |
| `/attendance/records` | `from,to`, optional `attendanceStatus`, optional `sort` | `page` of `{id,employeeId,employeeCode,attendanceDate,checkInTime,checkOutTime,totalWorkingMinutes,status,employmentStatus}`. Checkout/minutes can be null. |
| `/leave/summary` | `from,to`, `groupBy=status|type|department|startMonth`, optional `leaveType` | `page` of `{key,departmentName,requestCount}`. Status/type/department groups count requests overlapping the range; startMonth counts only starts in the range. Employee role cannot use department grouping. |
| `/leave/requests` | `from,to`, optional `leaveType`, optional `sort` | `page` of `{id,employeeId,employeeCode,leaveType,startDate,endDate,numberOfDays,status,employmentStatus}`. Reasons/comments are excluded. |

Attendance status values are `PRESENT`, `ABSENT`, `HALF_DAY`, `LATE`, `ON_LEAVE`; leave type values are `CASUAL`, `SICK`, `EARNED`, `UNPAID`; current employment statuses are `ACTIVE`, `INACTIVE`. Details accept one `sort=field,asc|desc`: attendance allows `attendanceDate`, `employeeId`, `status`, `id`; leave allows `startDate`, `endDate`, `employeeId`, `status`, `id`. Default sort is ascending date; `id` is appended ascending when not explicitly chosen. Group pages have fixed order; department distribution orders current department name then ID, unassigned last.

Example:

```json
{"success":true,"message":"Attendance summary","data":{"metadata":{"generatedAt":"2026-04-02T00:00:00Z","timeZoneId":"UTC","scope":"DIRECT_REPORTS","attribution":"CURRENT","from":"2026-04-01","to":"2026-04-01"},"page":{"content":[{"key":"2026-04-01","departmentName":null,"recordCount":1,"present":1,"absent":0,"halfDay":0,"late":0,"onLeave":0,"completedMinutes":480,"incompleteCount":0,"missingCheckoutCount":0}],"pageNumber":0,"pageSize":20,"totalElements":1,"totalPages":1,"first":true,"last":true}},"timestamp":"2026-04-02T00:00:00Z"}
```

Attendance counts are stored statuses, not inferred absences. Minutes are elapsed completed time, not payroll time. Leave status is current. Joining dates, employee status and department/manager assignments can change. See [metric definitions](07-metric-definitions.md) for boundaries and omissions.

Upcoming leave, balances, turnaround, pending/on-leave counts, CSV/XLSX exports, audit records, and any payroll/schedule-based metric are **not implemented in Phase 1**. The approved later export defaults are 50,000 CSV rows, 25,000 XLSX rows, and 365-day audit retention, subject to performance validation and further phase approval. Oversized exports must be rejected with guidance to narrow filters; automatic destructive audit cleanup requires review.
