# WorkMark frontend API contract

**Base Git revision:** `cfa337f0234c67a8a7819e1a905bc80bf833dcdc`; this contract describes uncommitted changes on top of that revision. See [openapi.yaml](./openapi.yaml) for request/response schemas and [BACKEND_IMPLEMENTATION_REPORT.md](./BACKEND_IMPLEMENTATION_REPORT.md) for deployment gates.

All responses use `{"success":true,"message":"...","data":...,"timestamp":"2026-12-06T00:00:00Z"}`. Errors use `success:false`, a message and either null `data` or a map of validation errors. The sample values below are placeholders, not actual credentials.

## Authentication and account setup

| Method and complete path | Authorization | Request | Success |
|---|---|---|---|
| POST `/api/v1/auth/activate` | Public | `{"token":"<setup token>","password":"<new password>"}` | `200`, null data |
| POST `/api/v1/auth/password-reset/request` | Public | `{"email":"admin@example.invalid"}` | `202`, generic message and normally `{}` data |
| POST `/api/v1/auth/password-reset/confirm` | Public | `{"token":"<reset token>","newPassword":"<new password>"}` | `200`, null data |

Reset tokens use `PASSWORD_RESET_TTL` (default `PT30M`), are single-use, and require an active account and company. A successful reset invalidates existing JWTs; a password change, account deactivation, and company suspension or archival revoke outstanding reset tokens.

When asynchronous request intake is enabled, `202` means the encrypted request was durably accepted or IP-throttled, not that an email was sent. Account limits are applied by the worker; account-throttled requests consume queue capacity but do not issue tokens. In staging/production, valid requests return `503` when asynchronous intake is disabled or the queue is full; clients may retry later without interpreting the response as evidence of account existence. Both reset endpoints return `413` for bodies over 4 KiB, including bodies without a declared length. Confirmation returns `429` when its separate per-IP attempt limit or shared bucket capacity is exhausted; malformed confirmation requests also count. The default is 10 attempts per five-minute window, with progressive blocks from 30 seconds up to 15 minutes. Proxy forwarding is trusted only for configured proxy addresses.

Token fields are nonblank and 40–64 characters. Password fields are nonblank, 12–72 Java characters, at most 72 UTF-8 bytes, and must pass the common/repetitive/sequential password policy. Email is nonblank, valid and at most 254 characters. Invalid bodies/tokens return `400`; employee activation can return `409`. Setup tokens are single-use, with default 24-hour expiry. Reset tokens are single-use, default 30-minute expiry, and invalidate previous JWTs.

When intake is available, reset requests return the same `202` for unknown/inactive accounts, cooldown, or throttling. The default cooldown is 60 seconds; per-account/IP request thresholds default to 3/10 per 5-minute window, with progressive blocks from 30 seconds up to 15 minutes. A valid existing reset token is not replaced. In prod/staging `developmentToken` is omitted; dev/test can return it. Requests for inactive/archived companies do not queue reset mail.

**Frontend browser contract:** public `/activate?token=<setup token>` and `/reset-password?token=<reset token>`. Capture token in transient memory, immediately sanitize the URL, never store it in browser storage, logs, analytics or referrers. These pages are not implemented in this backend. Confirm frontend implementation and redaction before release.

## Company onboarding and current tenant

`POST /api/v1/companies` requires `SUPER_ADMIN`. Request:

```json
{
  "companyName": "Example Company",
  "companyEmail": "office@example.invalid",
  "phone": null,
  "address": null,
  "adminName": "First Admin",
  "adminEmail": "admin@example.invalid"
}
```

Name fields are nonblank, maximum 160; email fields are nonblank valid emails, maximum 254; optional phone/address maximum 40/500. `201` data contains `companyId`, `companyName`, `companyAdminId`, and `companyAdminEmail`; `passwordSetupToken` and `passwordSetupExpiresAt` are returned only in dev/test. Duplicate email returns `409`. The company starts ACTIVE/UTC and its admin is pending activation.

`GET /api/v1/companies/me` requires a company `COMPANY_ADMIN`, `HR`, `MANAGER`, or `EMPLOYEE`; `PUT` requires `COMPANY_ADMIN`. The tenant comes from the authenticated principal, never from a client-supplied tenant ID. The PUT DTO has required nonblank `companyName` (max 160) and `email` (valid, max 254), optional `phone` (max 40), `address` (max 500), and `timeZoneId` (valid IANA zone, max 100; null preserves existing). Both return `CompanyView`; duplicate email `409`, invalid timezone `400`, missing company `404`.

## Super Admin directory

All operations in this section require a valid bearer JWT for a platform `SUPER_ADMIN`; no other roles or OAuth permission scopes grant platform access. `401` means unauthenticated, `403` forbidden, `500` unexpected server failure.

### `GET /api/v1/companies`

Optional query parameters:

- `search`: case-insensitive substring of company name or selected administrator email, or an exact company UUID; max 254 characters. Name/email matching uses PostgreSQL `LIKE`: `%` and `_` act as wildcards and `\` is the escape character.
- `status`: `ACTIVE`, `SUSPENDED`, or `ARCHIVED`. Without a filter, archived companies are excluded.
- `page`: zero-based (default 0); `size`: default 20, capped at 100.
- `sort`: repeatable Spring `field,asc|desc`; allowlisted fields are `id`, `companyName`, `createdAt`, `status`, `timeZoneId`. Default is `createdAt,desc`; `id,asc` is appended as a deterministic tie-breaker unless ID is already sorted. Invalid sort/status returns `400`. There is no company-code search.

Example request: `GET /api/v1/companies?search=Example&page=0&size=20&sort=companyName,asc`.

```json
{
  "success": true,
  "message": "Companies",
  "data": {
    "content": [{
      "id": "00000000-0000-0000-0000-000000000001",
      "companyName": "Example Company",
      "email": "office@example.invalid",
      "phone": null,
      "address": null,
      "timeZoneId": "UTC",
      "status": "ACTIVE",
      "createdAt": "2026-12-06T00:00:00Z",
      "updatedAt": "2026-12-06T00:00:00Z",
      "companyAdmin": {
        "id": "00000000-0000-0000-0000-000000000002",
        "name": "First Admin",
        "email": "admin@example.invalid",
        "activationStatus": "PENDING"
      },
      "employeeCount": 0
    }],
    "pageNumber": 0,
    "pageSize": 20,
    "totalElements": 1,
    "totalPages": 1,
    "first": true,
    "last": true
  },
  "timestamp": "2026-12-06T00:00:00Z"
}
```

`companyAdmin` is null if no admin exists. If historical data has multiple admins, the earliest by creation time then UUID is shown; resend rejects ambiguous cases. `name` can be null for historical accounts. Activation status is `ACTIVE`, `PENDING` (setup token unexpired), `EXPIRED` (setup token expired), or `INACTIVE` (not active and no setup token). Employee count includes all employee statuses.

### `GET /api/v1/companies/{id}`

UUID path parameter; no request body. Returns `200` with the same company object shown above, or `404`. The ID is a platform lookup, not a tenant selector available to company users.

### `GET /api/v1/companies/summary`

Returns `200` data:

```json
{
  "totalCompanies": 10,
  "activeCompanies": 7,
  "suspendedCompanies": 2,
  "archivedCompanies": 1,
  "pendingAdminActivationCompanies": 3
}
```

Counts are over all companies, including archived. Pending means at least one inactive `COMPANY_ADMIN` has a setup-token hash, including expired setup tokens; it is not limited to the primary admin shown by the directory.

### `GET /api/v1/companies/{id}/history`

Returns `200` with an unpaginated array of `{id,companyId,previousStatus,newStatus,actorId,changedAt,reason}` ordered newest first, then ID descending. `reason` is null for historical pre-V15 records. Missing company returns `404`.

## Lifecycle operations

Each operation requires `SUPER_ADMIN`, a UUID `{id}`, JSON body `{"reason":"Approved operational review"}`, and no query parameters. Reason is nonblank, max 1000 characters.

| Method and path | Allowed transition |
|---|---|
| POST `/api/v1/companies/{id}/suspend` | ACTIVE → SUSPENDED |
| POST `/api/v1/companies/{id}/reactivate` | SUSPENDED → ACTIVE |
| POST `/api/v1/companies/{id}/archive` | ACTIVE or SUSPENDED → ARCHIVED |
| POST `/api/v1/companies/{id}/restore` | ARCHIVED → SUSPENDED |

`200` returns the existing `CompanyView`: its `status` uses backend values `ACTIVE`, `INACTIVE` (SUSPENDED), or `ARCHIVED`. Invalid/no-op transition is `409`, invalid body `400`, missing company `404`. Every transition records an immutable audit event. Suspension and archival invalidate all company account JWTs; old tokens remain invalid after restoration/reactivation. Disabled users remain disabled.

Legacy `PATCH /api/v1/companies/{id}/status?status=INACTIVE&reason=...` remains supported for Super Admin and applies the same state machine; accepted status values are `ACTIVE`, `INACTIVE`, `ARCHIVED`. The reason query parameter is now required. Use the explicit action APIs for new clients.

### Resend setup — `POST /api/v1/companies/{id}/admin/activation/resend`

`SUPER_ADMIN` only; no body. An ACTIVE company must have exactly one inactive, passwordless administrator with a pending/expired setup-token hash. A new token atomically supersedes the old one and is queued in the encrypted outbox. The response is `200` with `data:null` and **never contains a raw token**. `404`: company missing; `409`: ineligible state/ambiguous admins; `429`: per-account cooldown (default 60 seconds); `503`: development token-only delivery is in use rather than SMTP; `500`: unexpected failure. No separate frontend resend endpoint or public resend is provided.

## Configuration and unsupported operations

For Azure production set `WORKMARK_FRONTEND_BASE_URL=https://workmark.in` and `CORS_ALLOWED_ORIGINS=https://workmark.in` alongside database, JWT, SMTP, outbox-key and proxy settings described in the report. The separately hosted frontend must configure its API base as `https://api.workmark.in` (including `/api/v1` only if expected by its client). Dev loopback can use `http://localhost:5173`; enable a real STARTTLS SMTP service for resend. Callback URL/query redaction must also be configured in hosting and proxy infrastructure.

Company codes, company permanent deletion/purge, and a frontend implementation are not supported. No company-specific list/lifecycle rate limiter is implemented; resend has the cooldown above. Historical data, migration V15, full test results and outstanding password-reset security gates are covered in the report.

