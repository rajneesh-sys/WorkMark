# WorkMark frontend API contract

**Backend commit:** `37b87392f5fe86deeebe195491aed9f1f29fec27`
**Base path:** `/api/v1`
**Contract source:** implemented Spring controllers, DTOs, security configuration, services, and focused tests at that commit.

Only the operations below are in scope and implemented. The machine-readable specification is [openapi.yaml](./openapi.yaml). Every response is an `ApiResponse<T>`:

```json
{
  "success": true,
  "message": "Sanitized message",
  "data": {},
  "timestamp": "2026-12-06T00:00:00Z"
}
```

Error envelopes have `success:false`; `data` is null except validation errors, where it is a field-to-message object. Never log or persist the activation/reset token or password supplied by a user.

Authorization is role-based; no separate OAuth scopes or granular permission claims are defined. No company/onboarding endpoint-specific rate limiter or cooldown is implemented; reset-request throttles are listed on that operation. Examples containing angle-bracket text are sanitized placeholders and are not submit-ready credentials or tokens.

## Auth operations

### Activate account — `POST /api/v1/auth/activate`

- **Authentication/roles:** Public; no bearer required. The token grants one-time setup for its existing account and cannot assign a different role.
- **Request DTO:** `ActivateAccountRequest`

```json
{
  "token": "<one-time setup token; placeholder only>",
  "password": "<new password; placeholder only>"
}
```

`token`: nonblank, 40–64 characters. `password`: nonblank, DTO length 12–72 characters; service policy additionally limits UTF-8 encoded size to 72 bytes and rejects common, repetitive, and sequential passwords.
- **Success:** `200`; `ApiResponse<Void>`, `data:null`.
- **Errors:** `400` invalid/expired/replayed token, password policy or DTO failure; `409` linked employee account is inactive; `500` unexpected server failure.
- **State/rate limits:** One-time token, default expiry 24 hours (`ACCOUNT_ACTIVATION_TTL=PT24H`). No activation-attempt rate limiter or resend cooldown is implemented in this controller/service.
- **Tenant behavior:** Token identifies the account; there is no client-supplied tenant ID. Employee/manager activation checks the linked employee in that account's company.

Sanitized success:

```json
{
  "success": true,
  "message": "Account activated; sign in to continue",
  "data": null,
  "timestamp": "2026-12-06T00:00:00Z"
}
```

### Request password reset — `POST /api/v1/auth/password-reset/request`

- **Authentication/roles:** Public; no bearer required.
- **Request DTO:** `PasswordResetRequest`

```json
{ "email": "admin@example.invalid" }
```

`email`: nonblank, valid email, maximum 254 characters.
- **Success:** `202 Accepted`; `ApiResponse<PasswordResetRequestResponse>`.
- **Errors:** `400` malformed/invalid email; `500` unexpected failure. Throttling does not produce `429`.
- **Response data:** In development/test, an eligible account may receive `{"developmentToken":"<omitted>"}`. In production/staging, the token is queued for SMTP and the null property is omitted, so `data` serializes as `{}`. Unknown/inactive account, request cooldown, an existing valid reset token, or rate-limiter block also returns the same generic `202` with no token.
- **Privacy/business rules:** Response does not disclose account existence or whether email was sent. Only active accounts are eligible. Default token TTL is 30 minutes (`PASSWORD_RESET_TTL=PT30M`); per-account cooldown is 60 seconds (`PASSWORD_RESET_COOLDOWN=PT60S`). An existing valid token is not replaced.
- **Throttles:** Both normalized account email and resolved IP are tracked. Defaults are 3 account requests and 10 IP requests per 5-minute window, with progressive blocks from 30 seconds to 15 minutes. Production/staging uses PostgreSQL; dev/test uses in-memory storage. `TRUSTED_PROXY_CIDRS` determines trusted forwarded IP sources.
- **Tenant behavior:** Email lookup is global by account; no tenant selector is accepted. Delivery is only to the account's stored email.

Sanitized production-shaped success:

```json
{
  "success": true,
  "message": "If the account is eligible, password-reset instructions will be sent",
  "data": {},
  "timestamp": "2026-12-06T00:00:00Z"
}
```

### Confirm password reset — `POST /api/v1/auth/password-reset/confirm`

- **Authentication/roles:** Public; no bearer required.
- **Request DTO:** `PasswordResetConfirmation`

```json
{
  "token": "<one-time reset token; placeholder only>",
  "newPassword": "<new password; placeholder only>"
}
```

`token`: nonblank, 40–64 characters. `newPassword`: nonblank, DTO length 12–72 characters; the service applies the same 72 UTF-8-byte and predictability policy as activation.
- **Success:** `200`; `ApiResponse<Void>`, `data:null`.
- **Errors:** `400` invalid/expired/replayed token or password-policy/DTO failure; `500` unexpected failure.
- **State/rate limits:** Reset token default TTL is 30 minutes. Successful confirmation consumes it and increments the account's token version, invalidating prior JWTs. No confirmation-attempt rate limiter or cooldown is implemented; no request-body tenant selector exists.

Sanitized success:

```json
{
  "success": true,
  "message": "Password reset; sign in again",
  "data": null,
  "timestamp": "2026-12-06T00:00:00Z"
}
```

## Company operations

### Onboard company — `POST /api/v1/companies`

- **Authentication/roles:** Bearer JWT required; `SUPER_ADMIN` only. The service also requires a platform account with no company tenant.
- **Request DTO:** `CompanyRegistrationRequest`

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

Required: `companyName` and `adminName` nonblank, maximum 160; `companyEmail` and `adminEmail` nonblank valid email, maximum 254. Optional: `phone` maximum 40; `address` maximum 500. No role, password, status, or timezone is accepted. No onboarding rate limiter or cooldown is implemented.
- **Success:** `201 Created`; `ApiResponse<CompanyOnboardingResponse>`.
- **Errors:** `400` validation/malformed body; `401` no valid authentication; `403` wrong role or tenant; `409` company email or user email already registered; `500` unexpected failure.
- **Response DTO:** `companyId`, `companyName`, `companyAdminId`, and `companyAdminEmail`; optionally `passwordSetupToken` and `passwordSetupExpiresAt`. In dev/test the returned token is for local testing. In prod/staging it is omitted because delivery uses the encrypted outbox. Do not log or persist token fields.
- **Business/state:** Company and inactive `COMPANY_ADMIN` are created in one transaction. Company status starts `ACTIVE`, timezone starts `UTC`; administrator has no password and must activate with the one-time token. Token expiry defaults to 24 hours.
- **Tenant behavior:** Platform-level operation, not scoped to the caller's company; only a true platform Super Admin may use it.
- **Rate limits/cooldowns:** No route-specific limiter or cooldown is implemented.

Sanitized production-shaped success (token fields omitted):

```json
{
  "success": true,
  "message": "Company registered; securely deliver the setup token to its administrator",
  "data": {
    "companyId": "00000000-0000-0000-0000-000000000001",
    "companyName": "Example Company",
    "companyAdminId": "00000000-0000-0000-0000-000000000002",
    "companyAdminEmail": "admin@example.invalid"
  },
  "timestamp": "2026-12-06T00:00:00Z"
}
```

### Get current company — `GET /api/v1/companies/me`

- **Authentication/roles:** Bearer JWT required; `COMPANY_ADMIN`, `HR`, `MANAGER`, or `EMPLOYEE`.
- **Path/query/body:** None.
- **Success:** `200`; `ApiResponse<CompanyView>`.
- **Errors:** `401` unauthenticated/invalid tenant token; `403` unsupported role/no company tenant; `404` company record missing; `500` unexpected failure.
- **Tenant behavior:** Uses `companyId` in the authenticated principal; clients cannot select another tenant.
- **Pagination/sorting:** Not applicable.
- **Rate limits/cooldowns:** No route-specific limiter or cooldown is implemented.

`CompanyView` fields: `id` UUID, `companyName`, `email`, nullable `phone`, nullable `address`, `timeZoneId`, `status` (`ACTIVE|INACTIVE`), `createdAt`, and `updatedAt`.

### Update current company — `PUT /api/v1/companies/me`

- **Authentication/roles:** Bearer JWT required; `COMPANY_ADMIN` only.
- **Request DTO:** `CompanyRequest`

```json
{
  "companyName": "Example Company",
  "email": "office@example.invalid",
  "phone": null,
  "address": null,
  "timeZoneId": "UTC"
}
```

`companyName`: nonblank, maximum 160. `email`: nonblank valid email, maximum 254. `phone`: optional, maximum 40. `address`: optional, maximum 500. `timeZoneId`: optional, maximum 100; if provided it must be a valid IANA timezone. Null timezone preserves the current value. This is a `PUT`; optional phone/address values are applied, including clearing them with null.
- **Success:** `200`; `ApiResponse<CompanyView>`.
- **Errors:** `400` invalid request/timezone; `401` unauthenticated; `403` wrong role or missing tenant; `404` company missing; `409` email belongs to another company; `500` unexpected failure.
- **Tenant behavior:** Company ID comes only from the principal.
- **Pagination/sorting:** Not applicable.
- **Rate limits/cooldowns:** No route-specific limiter or cooldown is implemented.

### Set company status — `PATCH /api/v1/companies/{id}/status?status=ACTIVE|INACTIVE`

- **Authentication/roles:** Bearer JWT required; `SUPER_ADMIN` only.
- **Path parameter:** `id`, UUID company ID.
- **Required query parameter:** `status`, enum `ACTIVE` or `INACTIVE`. No body.
- **Success:** `200`; `ApiResponse<CompanyView>`.
- **Errors:** `401` unauthenticated; `403` non-Super Admin; `404` company not found; `500` unexpected failure. The controller has no dedicated path/query conversion error handler, so clients must not assume malformed UUID/status conversion returns a `400` envelope.
- **Business/state:** The operation sets either enum value, not an explicit suspend/reactivate/archive workflow. A real transition is written to immutable status history; setting the existing value is a successful no-op. Status changes block company users at login and JWT authentication while inactive. Status change does not itself revoke account token versions.
- **Tenant behavior:** Global platform operation; the Super Admin selects the company by UUID. Tenant users cannot invoke it.
- **Pagination/sorting:** Not applicable.
- **Rate limits/cooldowns:** No route-specific limiter or cooldown is implemented.

Sanitized status response shape:

```json
{
  "success": true,
  "message": "Company status updated",
  "data": {
    "id": "00000000-0000-0000-0000-000000000001",
    "companyName": "Example Company",
    "email": "office@example.invalid",
    "phone": null,
    "address": null,
    "timeZoneId": "UTC",
    "status": "INACTIVE",
    "createdAt": "2026-12-06T00:00:00Z",
    "updatedAt": "2026-12-06T00:00:00Z"
  },
  "timestamp": "2026-12-06T00:00:00Z"
}
```

## Explicitly unsupported or outside this repository

- Resend activation email endpoint (no `POST /auth/activation/resend` or equivalent).
- Company listing, search, pagination, sorting, and company detail lookup by arbitrary company ID.
- A dedicated API to read/manage a company administrator's activation status. The onboarding response does not return an `active` field; activation itself is performed through the public token endpoint.
- A dedicated suspension state/endpoint. `INACTIVE` is the implemented company status; the status endpoint can set it.
- Company archive, restoration, permanent deletion, or any approval workflow for permanent deletion.
- Browser/frontend routes. No frontend code is present. The backend does not define browser paths; see [BACKEND_IMPLEMENTATION_REPORT.md](./BACKEND_IMPLEMENTATION_REPORT.md) for deployment/test notes.

## Deployment and configuration handoff

For Azure App Service, provide settings through configuration/Key Vault references. Minimum production shape:

```text
SPRING_PROFILES_ACTIVE=prod
DB_URL=jdbc:postgresql://<postgres-host>:5432/<database>
DB_USERNAME=<least-privilege-database-user>
DB_PASSWORD=<Key-Vault-reference>
DB_SSL_MODE=verify-full
JWT_SECRET=<Key-Vault-reference>
ACCOUNT_TOKEN_OUTBOX_KEY=<Base64-encoded-32-byte-Key-Vault-reference>
SMTP_HOST=<smtp-host>
SMTP_PORT=587
SMTP_USERNAME=<Key-Vault-reference>
SMTP_PASSWORD=<Key-Vault-reference>
SMTP_FROM=<verified-sender>
SMTP_AUTH=true
SMTP_STARTTLS=true
SMTP_STARTTLS_REQUIRED=true
CORS_ALLOWED_ORIGINS=https://<frontend-origin>
TRUSTED_PROXY_CIDRS=<trusted-proxy-CIDRs>
SWAGGER_ENABLED=false
SWAGGER_PUBLIC=false
```

See the report for the full migration chain, environment defaults, security/deployment gates, and test execution result. The static OpenAPI file is supplied here; no production Swagger exposure is needed.

