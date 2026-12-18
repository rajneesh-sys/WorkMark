# Bulk Employee Import — Security and Performance Assessment

## 1. Threat model and controls

| Threat                                          | Control                                                                                                                                                                                                      |
| ----------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Unauthorized use (Manager/Employee/anonymous)   | `@PreAuthorize('COMPANY_ADMIN','HR')` on the controller and `EmployeeAccessPolicy.requireCompanyStaff` in the service; verified by integration tests (401/403).                                             |
| Cross-tenant data access                        | Tenant id always comes from the JWT. Every repository query, import lookup, department/manager resolution and the actor FK are scoped by `company_id`. Foreign import ids return 404; foreign managers/departments are "not found". |
| Oversized uploads / resource exhaustion         | `spring.servlet.multipart.max-file-size` (5 MB hard cap, 413) → `max-file-bytes` (2 MiB, 413 with explanation) → `max-rows` (1000) → `max-columns` (64) → `max-cell-length` (1000, truncate + row error). Parsing aborts as soon as a limit is crossed. |
| ZIP bombs in XLSX                               | `ZipSecureFile.setMinInflateRatio(0.01)`, `setMaxEntrySize(max-expanded-spreadsheet-bytes)`, `setMaxTextSize`, `setMaxFileCount(1000)` configured at startup. Sheet XML is streamed with the SAX event API so sheet dimensions cannot drive heap usage. |
| XXE / XML attacks                               | Sheet and workbook XML are parsed with POI's hardened `XMLHelper.newXMLReader()` (external entities and DTDs disabled).                                                                                          |
| Formula / macro execution                       | Formulas are never evaluated: XLSX `<f>` elements and XLS `FORMULA` cells are reported as `FORMULA_NOT_ALLOWED` and their value discarded. `.xlsm/.xlsb` are refused. VBA streams in `.xls` are ignored by HSSF; nothing is executed.  |
| CSV/formula injection into downstream exports   | Imported text values starting with `= + - @` are rejected (`UNSAFE_VALUE`; `+` allowed for phone). Error-report and template CSV/XLSX cells pass through `SpreadsheetText.safe` (shared with reporting exports). |
| Spoofed file types                              | Extension *and* magic bytes must agree (`PK\x03\x04` for XLSX, OLE2 signature for XLS, no ZIP/OLE2 signature and no NUL bytes for CSV); mismatches are 400.                                                    |
| Malformed documents                             | Any parser exception is mapped to a generic 400 ("not a readable XLSX document") — internal details are logged at WARN without the payload and never returned.                                                   |
| Control characters / path tricks in values      | Cell values are stripped of ISO control characters; file names are sanitized to `[A-Za-z0-9 ._-]` (≤120 chars) before persistence; only the sanitized name is echoed.                                          |
| Duplicate records / TOCTOU                      | Validation re-runs at confirmation; confirmations are serialized per tenant via `pg_advisory_xact_lock`; the database's case-insensitive unique indexes remain the final guard and a violation yields `REJECTED` with rollback. |
| Double submission                               | `SELECT … FOR UPDATE` on the import row; `COMPLETED` imports return the stored result, so repeated clicks or retries cannot create duplicates.                                                                   |
| Partial writes                                  | Employees and optional accounts are written in a single transaction (`TransactionTemplate`, 300 s timeout). Verified by a test that forces provisioning to fail on the second employee and asserts zero rows.   |
| Credential leakage                              | No passwords are generated. Account provisioning reuses `AuthService.createEmployeeAccount`; the development-only token in its response is discarded, and the integration test asserts the confirm response contains no `token`. Templates/error reports contain only template columns. Logs record ids and counts only. |
| Stale staged data                               | Staged rows expire after 24 h (409 on confirm, `EXPIRED` status); payloads are purged by `EmployeeImportMaintenance` after expiry and after the 90-day retention. Audit summary rows are retained.               |
| Information disclosure to HR                    | `ACCOUNT_EMAIL_IN_USE` reveals that a login account exists for an e-mail (any tenant). This mirrors the existing `POST /auth/employee-account` 409 behaviour and is limited to Company Admin/HR; documented as accepted. |

### Dependency scan

`gradle dependencyCheckAnalyze` (OWASP Dependency-Check 12.2.2) is part of the
verification run (see the implementation report). No new runtime dependencies were
introduced; the feature reuses `commons-csv 1.14.1` and `poi-ooxml 6.0.0`.

## 2. Performance

Workload per import (defaults: ≤ 2 MiB, ≤ 1000 rows):

| Phase               | Cost                                                                                                                                                       |
| ------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Parse               | CSV: single pass over ≤ 2 MiB. XLSX: streaming SAX; memory ≈ shared-strings table (bounded by zip limits) + one row. XLS: HSSF DOM bounded by the 2 MiB file. |
| Validate            | O(rows) with three batched look-ups (`lower(code) IN (…)`, `lower(email) IN (…)`, account e-mails) in chunks of 500 using the existing unique indexes; one department list query. No per-row queries. Cycle detection is linear. |
| Stage               | One `INSERT` with a JSONB payload (~0.4 KB/row ⇒ ≈ 400 KB for 1000 rows).                                                                                  |
| Confirm             | Row lock + advisory lock, re-validation (same cost), batched `INSERT`s via `saveAllAndFlush`, optional provisioning (one account insert + outbox row per employee), one `UPDATE`. Typical 1000-row import completes in a few seconds on PostgreSQL 17. |
| Preview payload     | ≤ ~500 KB JSON for 1000 rows; the frontend paginates the table client side (50 rows/page). History listing omits `rows`.                                   |

Hard caps are enforced by `EmployeeImportProperties.validate` (≤ 32 MiB file,
≤ 10 000 rows, ≤ 256 columns) so operators cannot misconfigure the service into an
unbounded workload. The per-tenant advisory lock keeps confirmations sequential
without blocking other tenants or other endpoints; the staging transaction never
holds the lock.

Indexes added: `idx_employee_imports_company_created` (history listing) and a
partial `idx_employee_imports_pending_expiry` (maintenance sweep).

## 3. Residual risks and recommendations

- Imports are processed synchronously on the request thread (bounded by the
  limits above). For much larger batches a queued/async worker would be the next
  step; the staged-import model already supports that evolution.
- The in-memory `ZipSecureFile` settings are process-wide; they only tighten
  defaults and do not affect report generation (write path).
- Row payloads (PII already present in `employees`) live in `employee_imports.rows`
  until purge; retention is configurable and should align with the tenant's data
  retention policy.
