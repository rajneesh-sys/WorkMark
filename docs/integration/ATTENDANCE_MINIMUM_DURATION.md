# Attendance duration and historical records

New check-ins are `IN_PROGRESS`. On checkout, the backend compares the elapsed
time between the two instants with three hours: only a strictly greater
duration is `PRESENT`; three hours or less is `ABSENT`. Working minutes remain
the whole elapsed minutes, so a `PRESENT` record can show 180 minutes when the
actual duration is 3 hours and 1 second. Attendance dates use the company
timezone; elapsed duration uses instants and works across midnight and clock
changes. Check-in and checkout instants are truncated to microseconds before
validation, duration calculation, persistence and correction auditing, matching
PostgreSQL timestamp precision. The strict comparison applies to these
normalized instants; sub-microsecond differences do not affect the result.

Company Admin and HR corrections require a reason and immutable audit entry.
Without checkout, only `IN_PROGRESS` is accepted. With checkout, `PRESENT`
requires more than three hours; `ABSENT`, `HALF_DAY`, `LATE`, and `ON_LEAVE`
remain explicit authorized exceptions. No holiday status or automatic leave
classification is introduced. Existing tenant and role restrictions apply.

The monthly attendance summary includes `inProgressDays`; attendance report
groups and monthly CSV/XLSX exports include `inProgress`. Record exports include
the stored status. These counts reflect stored corrected statuses, not inferred
attendance for dates without records.

## Historical-data strategy

The migration only extends allowed values; it does not rewrite records or
immutable audit history. Existing open or completed records can therefore
retain their previous status until an authorized correction or checkout.
The tenant- and role-scoped open-session endpoint finds open records regardless
of date or stored status; checkout recalculates their status from their
original check-in. The migration does not rewrite these records.
Before any historical remediation, obtain an approved policy and scope, back up
the database, and produce a tenant-scoped, read-only review of affected rows,
including open records, timestamp precision, existing corrections, and special
statuses. Have each tenant's authorized HR/Admin approve individual changes and
apply them through the correction API with reasons, preserving audit history;
do not bulk-update attendance or correction history directly. Reconcile report
totals and audit entries after a staged rollout. Plan rollback of application
versions and database compatibility before deployment; do not remove the new
enum value or constraints while records or audit entries reference it.
