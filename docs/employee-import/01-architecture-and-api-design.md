# Bulk Employee Import — Architecture and API Design

Status: implemented on `feature/bulk-employee-import` (backend) and the matching
frontend branch in `Workmark-UI-proj`. Companion documents:

- [`openapi.yaml`](./openapi.yaml) — OpenAPI 3.0 contract for the new endpoints.
- [`02-security-and-performance-assessment.md`](./02-security-and-performance-assessment.md)
- [`03-implementation-and-verification-report.md`](./03-implementation-and-verification-report.md)

## 1. Goals

Company Admin and HR users can create many employees at once by uploading a CSV,
XLSX or legacy XLS file instead of calling `POST /employees` per record, while
preserving every existing employee rule (tenant scoping, unique code/e-mail per
company, department/manager references, field constraints) and the secure
account-provisioning workflow.

Non-goals: updating or deactivating existing employees from a file, importing
departments, importing into other tenants, scheduling/async batch processing.

## 2. Workflow

```
 HR/Admin                      API                                   PostgreSQL
 ───────                       ───                                   ──────────
 GET  /employees/imports/template?format=xlsx|csv ──► tenant-scoped template (departments sheet)
 POST /employees/imports (multipart file)         ──► parse → validate → stage   employee_imports (PENDING_CONFIRMATION, rows JSONB)
 GET  /employees/imports/{id}                     ──► staged preview
 POST /employees/imports/{id}/confirm {mode, provisionAccounts}
        lock import row FOR UPDATE ──► pg_advisory_xact_lock(tenant) ──► RE-VALIDATE staged rows
        ──► insert employees (topological order) [──► create accounts via AuthService] ──► COMPLETED
        ──► or REJECTED (nothing written) when re-validation fails
 GET  /employees/imports/{id}/error-report        ──► CSV of rows that were not imported
 GET  /employees/imports                          ──► audit history (actor, counts, status)
```

Two-phase design (stage → confirm) gives users a faithful preview, makes the
confirmation idempotent, and produces the audit record "for free": the staged
record *is* the audit row.

## 3. Template

Audited against `EmployeeRequest` and the `employees` table. Users never supply
internal UUIDs; departments and managers are referenced by name/code and resolved
server side within the caller's company.

| Column                | Required | Rule (mirrors `EmployeeRequest`)                                        |
| --------------------- | -------- | ------------------------------------------------------------------------ |
| Employee Code         | yes      | ≤ 60 chars, unique per company (case-insensitive)                        |
| First Name            | yes      | ≤ 100 chars                                                              |
| Last Name             | yes      | ≤ 100 chars                                                              |
| Email                 | yes      | valid e-mail, ≤ 254 chars, unique per company (case-insensitive)         |
| Phone                 | no       | ≤ 40 chars                                                               |
| Department            | no       | must match an existing department **name** in the company (no codes exist) |
| Designation           | no       | ≤ 120 chars                                                              |
| Manager Employee Code | no       | existing employee in the company **or** another row of the same file     |
| Joining Date          | yes      | `YYYY-MM-DD` (also `YYYY/MM/DD`, `15-Jan-2025`, Excel date cells); ambiguous `DD/MM/YYYY` is rejected |

Header matching is tolerant (case, punctuation, aliases such as `employee_code`,
`Surname`, `E-Mail`, `Reports To`, `DOJ`). Unknown columns are ignored and
reported as `ignoredColumns`. The XLSX template contains an `Employees` sheet
(text-formatted columns), an `Instructions` sheet and a tenant-specific
`Departments` sheet. The CSV template contains one example row whose code starts
with `EXAMPLE-`; such rows are rejected so a forgotten example cannot be imported.

## 4. Validation rules

Executed identically at preview and at confirmation (`EmployeeImportValidator`):

1. Parser-level: formula cells (`FORMULA_NOT_ALLOWED`), error cells, cells longer
   than `max-cell-length` (`VALUE_TOO_LONG`).
2. Field-level: the real `EmployeeRequest` Bean Validation constraints are
   executed per row (`REQUIRED`, `TOO_LONG`, `INVALID_EMAIL`), plus date parsing
   (`INVALID_DATE`) and formula-injection guard for values starting with
   `= + - @` (`UNSAFE_VALUE`; `+` is allowed for phone numbers).
3. References (tenant-scoped): `DEPARTMENT_NOT_FOUND`, `MANAGER_NOT_FOUND`,
   `SELF_MANAGER`.
4. Duplicates: within the file (`DUPLICATE_IN_FILE`, both rows flagged) and against
   existing company records (`DUPLICATE_EXISTING`) for code and e-mail.
5. Graph rules: `MANAGER_CYCLE` (every member of the cycle is flagged with the
   chain), `MANAGER_ROW_INVALID` (a row whose in-file manager cannot be imported is
   blocked, cascaded to a fixpoint).
6. Account provisioning: `ACCOUNT_EMAIL_IN_USE` is a *warning* at preview and an
   *error* when `provisionAccounts=true` at confirmation.

Row status: `DUPLICATE` if any duplicate code, else `INVALID` if any error, else
`VALID`. After confirmation rows become `CREATED` or `SKIPPED`.

## 5. Confirmation semantics

| Mode (`mode`)               | Behaviour                                                                                   |
| --------------------------- | ------------------------------------------------------------------------------------------- |
| `ALL_OR_NOTHING` (default)  | Any invalid/duplicate row at confirmation time → `REJECTED`, nothing written.               |
| `VALID_ROWS_ONLY`           | Rows valid at confirmation time are inserted in one transaction; the rest are `SKIPPED`.    |

Transaction boundaries (`EmployeeImportService`):

- Preview: one transaction (reference reads + staged insert). Parsing happens
  outside the transaction.
- Confirm: one transaction containing `SELECT … FOR UPDATE` on the import row,
  `pg_advisory_xact_lock(namespace, company)` to serialize confirmations per
  tenant, re-validation, `saveAllAndFlush` of all employees, optional
  `AuthService.createEmployeeAccount` per employee (same transaction; activation
  token goes through the existing transactional outbox), and the status update.
  Any exception rolls everything back; the terminal status (`REJECTED`/`FAILED`/
  `EXPIRED`) is then written in a second, independent transaction.
- Unique-index violations caused by writers outside the advisory lock (the
  single-employee endpoint) surface as `REJECTED` with a "created concurrently"
  reason — never as duplicates or partial data.

Idempotency: confirming a `COMPLETED` import returns the stored result; concurrent
confirmations of the same import are serialized by the row lock and the second one
observes `COMPLETED`. Staged previews expire after `staging-ttl` (24 h); expired
previews return `409` on confirmation and are marked `EXPIRED`.

Existing records are never overwritten: the import only ever inserts.

## 6. Persistence (`V21__employee_bulk_import.sql`)

`employee_imports` — one row per upload: tenant, actor (FK to
`user_accounts(id, company_id)`), file name/format/SHA-256, status, mode,
provisioning flag, counts, `ignored_columns` and `rows` (JSONB with per-row values,
errors, warnings, status, created employee id), timestamps. The row payload is
nulled by `EmployeeImportMaintenance` when a preview expires or after
`retention` (90 d); the summary row is kept as audit history. Additive migration;
no existing tables change.

## 7. Configuration (`app.employee-import.*`)

| Property                          | Default | Env var                                  |
| --------------------------------- | ------- | ---------------------------------------- |
| `max-file-bytes`                  | 2 MiB   | `EMPLOYEE_IMPORT_MAX_FILE_BYTES`         |
| `max-rows`                        | 1000    | `EMPLOYEE_IMPORT_MAX_ROWS`               |
| `max-columns`                     | 64      | `EMPLOYEE_IMPORT_MAX_COLUMNS`            |
| `max-cell-length`                 | 1000    | `EMPLOYEE_IMPORT_MAX_CELL_LENGTH`        |
| `max-expanded-spreadsheet-bytes`  | 64 MiB  | `EMPLOYEE_IMPORT_MAX_EXPANDED_BYTES`     |
| `staging-ttl`                     | PT24H   | `EMPLOYEE_IMPORT_STAGING_TTL`            |
| `retention`                       | P90D    | `EMPLOYEE_IMPORT_RETENTION`              |
| `history-page-size`               | 20      | `EMPLOYEE_IMPORT_HISTORY_PAGE_SIZE`      |
| `spring.servlet.multipart.max-file-size` | 5 MB | `EMPLOYEE_IMPORT_MAX_UPLOAD`          |

Bounds are validated at startup (`EmployeeImportProperties.validate`).
`GET /limits` advertises the effective file maximum: the minimum of the parser
limit and multipart file/request limits (with a multipart-envelope allowance).
The frontend does not substitute a local limit when this endpoint is unavailable.
The deployed Azure ingress/reverse proxy must accept at least the advertised
file size plus its multipart envelope; this repository does not change or attest
the production ingress configuration.

## 8. Authorization

All endpoints: `@PreAuthorize("hasAnyRole('COMPANY_ADMIN','HR')")` plus
`EmployeeAccessPolicy.requireCompanyStaff` in the service. The tenant is always
taken from the JWT (`CurrentTenant`); import ids from other tenants resolve to
`404`. Managers and employees receive `403`; anonymous callers `401`.

## 9. Error contract

File-level problems return `400`/`413` with `data.file` describing the issue
(`ApiFieldException`), e.g. `{"success":false,"message":"The import file could not
be processed","data":{"file":"Missing required columns: Email, Joining Date"}}`.
Row-level problems are never HTTP errors: they are part of the `rows[].errors`
payload so the UI can render them inline. Confirmation outcomes (`COMPLETED`,
`REJECTED`) are returned with `200`; state conflicts (expired, already rejected)
return `409`.
