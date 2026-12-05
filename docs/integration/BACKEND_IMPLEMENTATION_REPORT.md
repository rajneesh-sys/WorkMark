# WorkMark backend implementation report

**Source commit:** `37b87392f5fe86deeebe195491aed9f1f29fec27`
**Scope:** Implemented backend behavior in this commit for auth/account tokens and company operations. This is not a proposal for missing functionality.

## Executive summary

The backend implements company onboarding by a Super Admin, the current tenant's company profile read/update, and a Super Admin company status change. Account activation and password-reset request/confirmation are implemented as public token-based API operations. Production/staging token delivery uses an encrypted PostgreSQL outbox and SMTP; development/test profiles expose development tokens in API response data.

There is no resend-activation endpoint, company collection/list/search endpoint, company lookup-by-ID endpoint, dedicated company-admin activation-status endpoint, archive/restore operation, permanent company deletion operation, or frontend application in this repository. Do not have a client depend on any of those capabilities.

## Implemented API inventory

All paths below are complete paths, including `/api/v1`. Success and failure bodies use the common envelope:

```json
{
  "success": true,
  "message": "Sanitized message",
  "data": {},
  "timestamp": "2026-12-06T00:00:00Z"
}
```

Error responses use `success: false`, a message, nullable `data` (validation failures contain a field-to-message map), and an ISO-8601 timestamp.

| Method and path | Access | Implemented behavior |
|---|---|---|
| `POST /api/v1/auth/activate` | Public; bearer token not required | Consumes an unexpired, one-time setup token and activates its assigned account after password policy validation. |
| `POST /api/v1/auth/password-reset/request` | Public; bearer token not required | Requests a reset for an eligible active account; account existence is not disclosed. Returns `202` for eligible, ineligible, cooldown, and rate-limited requests. |
| `POST /api/v1/auth/password-reset/confirm` | Public; bearer token not required | Consumes an unexpired, one-time reset token, changes the password, and invalidates prior access tokens. |
| `POST /api/v1/companies` | Authenticated `SUPER_ADMIN` | Creates an `ACTIVE` company and an inactive `COMPANY_ADMIN` account in one transaction; issues password-setup token. |
| `GET /api/v1/companies/me` | Authenticated `COMPANY_ADMIN`, `HR`, `MANAGER`, or `EMPLOYEE` | Returns the company selected from the authenticated principal's tenant. |
| `PUT /api/v1/companies/me` | Authenticated `COMPANY_ADMIN` | Updates the current tenant's company profile. |
| `PATCH /api/v1/companies/{id}/status?status=ACTIVE\|INACTIVE` | Authenticated `SUPER_ADMIN` | Sets company status; changes are recorded in immutable status history. This same operation supports deactivation and reactivation. |

No endpoint in this scope accepts pagination or sorting parameters. Company list/search and company details by arbitrary ID are not implemented. `GET /companies/me` is the only implemented company-details read.

Authorization is role-based through Spring Security (`ROLE_*` authorities and controller/service checks); no separate permission scopes or per-resource permission model is implemented for these operations. There are no company/onboarding route rate limits or cooldowns in the inspected services; reset-request throttles and cooldowns are described below.

## State and business rules

### Account activation

- Onboarding creates a `COMPANY_ADMIN` with no password, `active=false`, and an activation-token hash/expiry; it does not accept a client-selected role or password.
- Activation accepts `token` and `password`. A valid token is single-use, cannot change the assigned role, and expires after `ACCOUNT_ACTIVATION_TTL` (default `PT24H`).
- The raw token is not stored in the account token columns; the account stores its SHA-256 hash and expiry. In production/staging, the encrypted outbox temporarily stores the delivery payload for SMTP and clears it after delivery/expiry/exhaustion. Employee/manager account activation additionally requires an active employee in the same company.
- Passwords must be at least 12 characters, no more than 72 UTF-8 bytes, and must not match the implemented common-password/predictability checks (including repeated patterns and six-character ascending/descending sequences).
- Successful activation returns HTTP `200` with `data: null`; invalid/expired/replayed token or validation failure returns HTTP `400`; an inactive linked employee returns HTTP `409`.
- Activation email delivery is not an API resend feature. The production SMTP message instructs the recipient to submit the token to `POST /api/v1/auth/activate`.

### Password reset

- Request accepts `{ "email": ... }`; the response is HTTP `202` with a generic message, regardless of account eligibility, cooldown, or rate-limit state.
- Only an existing active account with no still-valid reset token and outside its cooldown receives a new token. Default reset-token TTL is `PASSWORD_RESET_TTL=PT30M`; per-account request cooldown is `PASSWORD_RESET_COOLDOWN=PT60S`.
- Additional request throttles use both normalized account email and resolved client IP: defaults are 3 requests per account and 10 per IP per 5-minute window. Blocks are progressive from 30 seconds up to 15 minutes. A throttled request still returns the same `202` response with no token. Development/test uses an in-memory limiter; production/staging uses PostgreSQL buckets.
- `TRUSTED_PROXY_CIDRS` controls whether forwarded client IP headers are trusted. Configure it only for actual trusted proxies.
- Confirmation accepts `{ "token": ..., "newPassword": ... }`. Success returns HTTP `200` with `data: null`, clears the one-time token, and invalidates existing access tokens. Invalid/expired/replayed token or an invalid password returns HTTP `400`.

### Company lifecycle and tenant boundaries

- New companies start `ACTIVE` with `timeZoneId="UTC"`; the new administrator starts inactive pending token activation. Company status and administrator activation are separate state.
- Company status has only `ACTIVE` and `INACTIVE`. The Super Admin status endpoint can set either value; repeating the current value succeeds but does not append another history row. A real change is recorded with actor and timestamps in immutable `company_status_history`.
- An inactive company is blocked at login and JWT authentication. Returning it to `ACTIVE` allows still-unexpired, non-revoked account tokens again; company status changes do not themselves increment account token versions.
- Tenant-scoped company read/update obtains the company ID from the authenticated principal. Clients cannot select another tenant with a query/body field. Company status changes are a platform-level Super Admin operation.
- No list/search/pagination, arbitrary-ID detail lookup, `SUSPENDED` state, archive/restore, or deletion behavior is implemented. No permanent-delete API or approval flow is present.

## Validation and error behavior

Request DTOs and schemas are detailed in [FRONTEND_API_CONTRACT.md](./FRONTEND_API_CONTRACT.md) and [openapi.yaml](./openapi.yaml).

- DTO validation errors and malformed JSON return HTTP `400`.
- Authentication required returns HTTP `401`; role/tenant authorization denied returns HTTP `403`.
- Duplicate company/admin email returns HTTP `409`; profile email conflict returns `409`.
- Missing company returns HTTP `404`; invalid IANA timezone returns HTTP `400`.
- Unhandled server errors return HTTP `500` with a generic message.
- Reset throttling is deliberately not exposed as HTTP `429`; requests retain the generic `202` response.

## Frontend route handoff

This backend repository contains no frontend router or page implementation, and the SMTP email contains a one-time token plus the backend API path—not a browser URL. Consequently, exact browser routes for activation and password reset cannot be verified or stated from this source. The backend API paths are:

- Account setup/activation: `POST /api/v1/auth/activate`
- Reset request: `POST /api/v1/auth/password-reset/request`
- Reset submission: `POST /api/v1/auth/password-reset/confirm`

No browser paths such as `/activate`, `/activate-account`, `/forgot-password`, or `/reset-password` are part of this backend contract. The frontend repository must define and document its own routes; do not treat an assumed route as implemented here.

## Flyway and database requirements

Flyway is enabled and the application validates the JPA schema. A supported deployment must apply the ordered migration chain through the current highest migration, **V14**, rather than cherry-picking only feature migrations:

1. `V1__initial_schema.sql`
2. `V2__super_admin_bootstrap_and_account_activation.sql`
3. `V3__employee_account_lookup_index.sql`
4. `V4__password_reset_tokens.sql`
5. `V5__distributed_login_rate_limits.sql`
6. `V6__company_timezones.sql`
7. `V7__attendance_correction_audit.sql`
8. `V8__leave_ledger_and_status_history.sql`
9. `V9__tenant_query_indexes.sql`
10. `V10__password_reset_protection.sql`
11. `V11__tenant_integral_leave_approver.sql`
12. `V12__transactional_account_token_outbox.sql`
13. `V13__audited_company_lifecycle.sql`
14. `V14__password_reset_bucket_cleanup_index.sql`

Auth/company-relevant schema changes include activation data (`V2`), reset-token data (`V4`, `V10`), request throttling (`V5`, `V10`, `V14`), outbox (`V12`), and immutable company status history (`V13`). `V1` is the schema baseline; all migrations are part of the application chain. PostgreSQL must have the `btree_gist` extension installed before `V8` (the migration checks this). Never edit already-applied migration files.

## Runtime configuration for Azure

Supply settings through Azure App Service Configuration and Key Vault references or the deployment's equivalent secret store. The following are names used by the application; angle-bracket values are placeholders, not actual secrets:

```text
SPRING_PROFILES_ACTIVE=prod
DB_URL=jdbc:postgresql://<postgres-host>:5432/<database>
DB_USERNAME=<least-privilege-database-user>
DB_PASSWORD=<Key-Vault-reference>
DB_SSL_MODE=verify-full
JWT_SECRET=<Key-Vault-reference; at least 32 UTF-8 bytes>
ACCOUNT_TOKEN_OUTBOX_KEY=<Key-Vault-reference; Base64-encoded 32-byte key>
SMTP_HOST=<verified-smtp-host>
SMTP_PORT=587
SMTP_USERNAME=<Key-Vault-reference>
SMTP_PASSWORD=<Key-Vault-reference>
SMTP_FROM=<verified-sender-address>
SMTP_AUTH=true
SMTP_STARTTLS=true
SMTP_STARTTLS_REQUIRED=true
CORS_ALLOWED_ORIGINS=https://<frontend-origin>
TRUSTED_PROXY_CIDRS=<actual-trusted-proxy-CIDRs>
SWAGGER_ENABLED=false
SWAGGER_PUBLIC=false
```

Relevant optional controls (defaults shown in source): `JWT_EXPIRATION_SECONDS=3600` (maximum 86400), `JWT_ISSUER=workmark`, `JWT_AUDIENCE=workmark-api`, `ACCOUNT_ACTIVATION_TTL=PT24H`, `PASSWORD_RESET_TTL=PT30M`, `PASSWORD_RESET_COOLDOWN=PT60S`, and the `ACCOUNT_TOKEN_OUTBOX_*` retry/poll/lease/retention settings. Do not put secret values in frontend configuration.

The exact optional outbox environment names/defaults are `ACCOUNT_TOKEN_OUTBOX_POLL_INTERVAL_MS=10000`, `ACCOUNT_TOKEN_OUTBOX_BATCH_SIZE=20`, `ACCOUNT_TOKEN_OUTBOX_MAX_ATTEMPTS=8`, `ACCOUNT_TOKEN_OUTBOX_BASE_RETRY_DELAY=PT5S`, `ACCOUNT_TOKEN_OUTBOX_MAX_RETRY_DELAY=PT1H`, `ACCOUNT_TOKEN_OUTBOX_PROCESSING_LEASE=PT2M`, and `ACCOUNT_TOKEN_OUTBOX_RETENTION=PT720H`. Reset-throttle controls are `PASSWORD_RESET_MAX_FAILURES=3`, `PASSWORD_RESET_IP_MAX_FAILURES=10`, `PASSWORD_RESET_MAX_TRACKED_KEYS=100000`, `LOGIN_RATE_LIMIT_WINDOW=PT5M`, `LOGIN_RATE_LIMIT_BASE_BLOCK=PT30S`, and `LOGIN_RATE_LIMIT_MAX_BLOCK=PT15M`. `SUPER_ADMIN_BOOTSTRAP_ENABLED`, `SUPER_ADMIN_NAME`, `SUPER_ADMIN_EMAIL`, and `SUPER_ADMIN_PASSWORD` are only for a controlled bootstrap; disable and remove the bootstrap password after the initial account is created.

## Test execution evidence

Commands were run on the documented commit:

- `.\gradlew.bat test --tests com.workmark.auth.service.AuthServiceTest --tests com.workmark.auth.service.PasswordPolicyTest --tests com.workmark.auth.service.ActivationTokenServiceTest --tests com.workmark.company.service.CompanyServiceTest --tests com.workmark.security.SecurityConfigurationTest --tests com.workmark.common.exception.GlobalExceptionHandlerTest` — **BUILD SUCCESSFUL; 22 tests passed, 0 failed**.
- `.\gradlew.bat test` — **BUILD SUCCESSFUL; 105 tests passed, 0 failed, 0 errors, 0 skipped**, including the Docker-backed Testcontainers suites. An earlier run before Docker was available failed during Testcontainers initialization; the full run was repeated after Docker was initialized and completed successfully.

The successful full run includes PostgreSQL integration tests for company onboarding/lifecycle, password-reset rate limiting, account-token outbox, tenant migration integrity, and leave-ledger concurrency.

## Remaining security and deployment gates

- **Frontend routes:** confirm browser paths in the frontend repository and ensure tokens are never put in logs, analytics, referrers, or long-lived browser storage.
- **Database:** verify PostgreSQL TLS chain and hostname (`verify-full`), least-privilege role, `btree_gist`, migration history through V14, backup/restore, and migration rehearsal on a sanitized production-like database.
- **Token mail:** verify SMTP STARTTLS, certificate hostname checking, sender authorization, and actual delivery/retry/expiry in staging. Keep the 32-byte outbox key in a secret manager and retain it with protected backups; queued encrypted messages cannot be decrypted without it.
- **Network/security:** set explicit CORS origins, accurate trusted proxy CIDRs, TLS ingress, restricted database/SMTP connectivity, and secret rotation/monitoring. Do not trust arbitrary forwarded IP headers.
- **Swagger/OpenAPI:** production defaults are `SWAGGER_ENABLED=false` and `SWAGGER_PUBLIC=false`. Do not enable public Swagger to produce this static specification. If documentation endpoints are enabled privately, retain authentication and network restrictions.
- **Dependency scan:** the repository's CI dependency scan reports findings but currently has no CVSS failure threshold; review current findings and establish a remediation/release policy before deployment.
- **Bootstrap:** if initial Super Admin bootstrap is needed, inject bootstrap settings securely for one startup, then disable bootstrap and remove its password setting.
- **Verification:** authorized staging email/API checks remain required before deployment. This report does not claim those external deployment checks have run.

