# Bulk Employee Import — Implementation and Verification Report

Branches: `Workmark-Backend-proj` `feature/bulk-employee-import` and
`Workmark-UI-proj` `feature/bulk-employee-import` (coordinated draft PRs; the
frontend requires the backend endpoints below).

## 1. What was delivered

### Backend (`com.workmark.employee.importing`, controller in `employee.controller`)

| Component                     | Responsibility                                                                                           |
| ----------------------------- | -------------------------------------------------------------------------------------------------------- |
| `V21__employee_bulk_import.sql` | Additive `employee_imports` table (staging + audit history), indexes.                                   |
| `EmployeeImportProperties`    | Configurable limits with startup validation; configures POI zip-bomb guards.                             |
| `ImportField`                 | Template columns, header aliases, descriptions and examples (single source of truth for template, parser, validator, UI limits). |
| `EmployeeImportParser` + `RowCollector` | CSV (Commons CSV), XLSX (streaming SAX, formula detection, ISO date conversion, 1904 date system), XLS (HSSF) parsing with magic-byte checks and limits. |
| `EmployeeImportValidator`     | Reuses `EmployeeRequest` Bean Validation; department/manager resolution; in-file + existing duplicates; cycles; cascading; account e-mail checks. |
| `EmployeeImportRepository`    | JDBC persistence (JSONB rows), `FOR UPDATE` lock, history, expiry/purge.                                 |
| `EmployeeImportService`       | Preview, confirm (atomic, per-tenant serialized, idempotent), error report, template, history, limits.   |
| `EmployeeImportFiles`         | CSV/XLSX template generation and CSV error report (formula-injection safe).                              |
| `EmployeeImportMaintenance`   | Scheduled expiry of previews and purge of row payloads.                                                   |
| `EmployeeImportController`    | `/api/v1/employees/imports/**` endpoints (Company Admin/HR), OpenAPI annotations.                        |
| Shared changes                | `ApiFieldException` + handlers (413 multipart, missing part); `SpreadsheetText` extracted from `ExportWriter`; repository look-ups (`findAllByCompanyIdAndEmployeeCodeLowerIn`, `…EmailLowerIn`, `DepartmentRepository.findAllByCompanyId`, `UserAccountRepository.findExistingEmailsLower`); multipart limits and `app.employee-import.*` in `application.yml`. |

### Frontend (`src/features/employees`)

- `employee-imports-api.ts` (typed services, client-side file validation, downloads via shared `lib/file-download.ts`).
- `EmployeeImportPage.tsx` at `/team/import`: step indicator, template downloads with column guide, drag-and-drop upload, preview metrics and filterable row table with inline errors/warnings, import options (all-or-nothing / valid-rows-only, optional account provisioning), confirmation dialog, result summary, error-report download, directory cache invalidation.
- "Import employees" button on the directory (Company Admin/HR only), route guard, types and query keys, styles.

## 2. Requirement traceability

| #  | Requirement                                            | Where                                                                                     |
| -- | ------------------------------------------------------ | ----------------------------------------------------------------------------------------- |
| 1  | Reuse employee creation rules                          | `EmployeeImportValidator` runs `EmployeeRequest` constraints; inserts use the `Employee` constructor; same reference semantics as `EmployeeService.validateReferences`. |
| 2  | Template / preview / confirm APIs                      | `EmployeeImportController`, `docs/employee-import/openapi.yaml`.                           |
| 3  | Field, e-mail, date, department, manager validation    | Validator codes `REQUIRED`, `INVALID_EMAIL`, `INVALID_DATE`, `DEPARTMENT_NOT_FOUND`, `MANAGER_NOT_FOUND`. |
| 4  | Duplicates in file and company                         | `DUPLICATE_IN_FILE`, `DUPLICATE_EXISTING` for code and e-mail.                             |
| 5  | Manager references incl. same-file managers            | Resolution order existing → in-file; topological insert in `createEmployees`.             |
| 6  | Circular reporting                                     | `detectCycles` (`MANAGER_CYCLE`) + `SELF_MANAGER`.                                          |
| 7  | Tenant isolation                                       | Company id from JWT in every query; integration test `importEndpointsAreRestricted…`.       |
| 8  | Company Admin/HR only                                  | `@PreAuthorize` + `requireCompanyStaff`.                                                  |
| 9  | Idempotent repeated submissions                        | Row lock + `COMPLETED` short-circuit; test `concurrentConfirmationsOfTheSameImport…`.      |
| 10 | No silent overwrite                                    | Insert-only; existing matches are `DUPLICATE_EXISTING`.                                    |
| 11 | Re-validate at confirmation                            | `commit()` re-runs the validator; test `stalePreviewIsRevalidated…`.                       |
| 12 | Transaction boundaries, atomic default                 | `TransactionTemplate` commit + separate outcome tx; `ALL_OR_NOTHING` default; test `provisioningFailureRollsBack…`. |
| 13 | Configurable size/row limits                           | `app.employee-import.*`, multipart limits.                                                 |
| 14 | Malformed files, zip bombs, formulas, big cells, DoS   | Parser magic bytes, `ZipSecureFile`, streaming SAX, formula detection, cell truncation, row/column caps. |
| 15 | Never execute formulas/macros                          | Formula cells rejected; `.xlsm` refused; no evaluation API used.                           |
| 16 | Audit history                                          | `employee_imports` rows + `GET /employees/imports`.                                        |
| 17 | No credentials in files/logs                           | Templates/report hold template columns only; dev tokens discarded; logs carry ids/counts.  |
| 18 | Preserve provisioning/activation workflow              | `AuthService.createEmployeeAccount` reused unchanged.                                      |
| 19 | Explicit optional provisioning via outbox              | `ConfirmRequest.provisionAccounts` (default false); outbox enqueue inside the same tx.     |
| 20 | Reuse POI and Commons CSV                              | No new dependencies.                                                                       |

## 3. Verification

### Backend

| Check                                                | Result                                                                                          |
| ---------------------------------------------------- | ----------------------------------------------------------------------------------------------- |
| `gradlew test` (full suite, Testcontainers PostgreSQL 17) | 306 tests, 0 failures (after updating the two migration tests that pin the latest version to V21). |
| `EmployeeImportParserTest` (11)                      | CSV BOM/aliases/blank rows, Windows-1252 fallback, missing columns, empty files, row/size limits, oversized cells, extension/magic mismatch, macro workbooks, corrupt XLSX, XLSX dates/numbers/formulas, XLS formulas, streaming row-limit abort. |
| `EmployeeImportValidatorTest` (8)                    | Reference resolution, `EmployeeRequest` rule reuse, in-file/existing/cross-tenant duplicates, unknown department/manager/self-manager, cycles + cascade, formula-like values/example rows, account-email warning vs error, date formats. |
| `EmployeeImportIntegrationTest` (12, PostgreSQL)     | Full preview→confirm→audit flow with in-file manager chain; invalid/duplicate/cross-tenant preview + atomic rejection + error report; valid-rows-only mode; stale preview re-validation; provisioning failure rollback; provisioning without token exposure; concurrent confirmations of one import; concurrent overlapping imports serialized per tenant; expired preview; malformed/oversized uploads (app limit + multipart limit + missing part); role/tenant restrictions (401/403/404); tenant-scoped templates round-trip. |
| `gradlew bootJar`                                    | `build/libs/workmark-app.jar` produced.                                                          |
| `gradlew dependencyCheckAnalyze`                     | 0 vulnerabilities (run without NVD API key).                                                     |

### Frontend

| Check                       | Result                                                                                     |
| --------------------------- | ------------------------------------------------------------------------------------------ |
| `npm run typecheck`         | clean                                                                                      |
| `npx eslint .`              | clean                                                                                      |
| `npx vitest run`            | 33 files, 247 tests passed (incl. 7 `EmployeeImportPage` tests and 4 `employee-imports-api` tests). |
| `npx playwright test`       | 36 specs; `employee-import.spec.ts` (2) pass. One unrelated `attendance.spec.ts` case failed once under full-suite load and passed on re-run (pre-existing timing flake, not touched by this change). |
| `npm run build` (CI env vars) | production build succeeds; import page is a separate lazy chunk (~16 kB / 5.3 kB gzip). |
| `npm audit --omit=dev`      | 0 vulnerabilities                                                                           |

## 4. Operational notes

- Migration V21 is additive and safe to apply online.
- New environment variables are optional (documented in `01-architecture-and-api-design.md`).
- Multipart uploads are now enabled with a 5 MB transport cap; reverse proxies must allow at least that body size on `/api/v1/employees/imports`.
- `ZipSecureFile` limits are applied process-wide at startup.

## 5. Known limitations / follow-ups

- Imports run synchronously; very large organisations should split files (≤ 1000 rows by default) or raise limits within the validated bounds.
- Only the first worksheet is read.
- Department codes do not exist in WorkMark; departments are matched by name.
- `ACCOUNT_EMAIL_IN_USE` discloses the existence of a login account for an e-mail to Company Admin/HR, consistent with the existing single-account provisioning endpoint.
