# WorkMark backend implementation report

**Base Git revision:** `cfa337f0234c67a8a7819e1a905bc80bf833dcdc`. The implementation described here is in the **uncommitted working tree on top of that revision**; the base SHA alone does not identify these changes.

## Root cause and existing capabilities

The previous backend exposed onboarding, tenant-scoped `GET/PUT /api/v1/companies/me`, and a Super Admin status endpoint, but no Super Admin directory, details, history, activation resend, archive, restore, or summary API. A company could be found in PostgreSQL but not rediscovered through a platform API.

The implementation reuses the company table, Super Admin authorization, activation token hashing, account token-version checks, transactional encrypted outbox, immutable lifecycle history, and tenant-bound authentication. Existing company records require no re-onboarding.

## Implemented APIs

All platform operations require an authenticated `SUPER_ADMIN`. They are described with schemas and examples in [FRONTEND_API_CONTRACT.md](./FRONTEND_API_CONTRACT.md) and [openapi.yaml](./openapi.yaml).

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/v1/companies` | Search/filter/paginate the platform directory. |
| GET | `/api/v1/companies/summary` | Database-derived company counts. |
| GET | `/api/v1/companies/{id}` | Company details, administrator and employee count. |
| GET | `/api/v1/companies/{id}/history` | Immutable lifecycle history. |
| POST | `/api/v1/companies/{id}/suspend` | ACTIVE to SUSPENDED. |
| POST | `/api/v1/companies/{id}/reactivate` | SUSPENDED to ACTIVE. |
| POST | `/api/v1/companies/{id}/archive` | ACTIVE or SUSPENDED to ARCHIVED. |
| POST | `/api/v1/companies/{id}/restore` | ARCHIVED to SUSPENDED. |
| POST | `/api/v1/companies/{id}/admin/activation/resend` | Queue a fresh setup token for an eligible pending administrator. |
| PATCH | `/api/v1/companies/{id}/status` | Existing status API, now requiring a reason and enforcing the same transitions/invalidation. |

The existing onboarding, current-tenant profile, public activation, reset request and reset confirmation endpoints remain available. No permanent deletion or purge is implemented. No company code exists; the UUID is authoritative. History is unpaginated.

## Lifecycle and isolation

The persistent enum remains `ACTIVE`, `INACTIVE`, `ARCHIVED`; `INACTIVE` represents the conceptual **SUSPENDED** state. Directory/details/history return `SUSPENDED`; existing `CompanyView` responses, including lifecycle mutation responses, retain `INACTIVE` for compatibility. Filtering the directory uses `ACTIVE`, `SUSPENDED`, or `ARCHIVED`. Without a filter, archived records are excluded; active and suspended records are included.

Every new transition requires a nonblank reason (maximum 1000 characters) and writes an immutable history record with company, previous/new state, actor, timestamp, and reason. Older history entries predate reason capture and have a null reason. Repeated/no-op or invalid transitions return `409`. Restoring always leads to SUSPENDED; a separate reactivation is necessary. A transition and its audit write occur in one transaction while holding a company row lock.

Suspension and archival atomically increment token versions for the company's accounts. Account optimistic row versions prevent stale writes from restoring old token versions. JWT validation checks account version and company ACTIVE status together in a database query, and login rejects inactive companies. Existing JWTs stay invalid after reactivation; individual disabled accounts stay disabled. Platform Super Admin and other tenant sessions are not modified. Requests already authorized before a transition commits are not retroactively cancelled.

Setup/resend and password-reset mail is encrypted in the outbox. Before SMTP delivery, the worker verifies the current token hash, account state, expiry, and company ACTIVE status while holding locks; superseded or ineligible queued messages are discarded. SMTP delivery that has already started can finish before a concurrent transition commits, because the transition waits for the company lock.

## Database migration

Apply the normal Flyway chain through **V15**. `V15__platform_company_management.sql` extends status constraints, adds nullable history reasons, administrator resend cooldown and account optimistic row version columns, indexes, and immutable resend-audit history. Existing rows are preserved; historic audit reasons remain null. The PostgreSQL `btree_gist` extension is required before V8. Rehearse on an isolated, sanitized restored copy; back up and validate restoration before deployment. No historical migration is modified and no data purge is performed.

## Frontend routes and delivery

The agreed public frontend routes are `/activate?token=...` and `/reset-password?token=...`. The frontend must capture the token in transient memory, immediately remove it from the browser URL, never store it in local/session storage, and submit it to `POST /api/v1/auth/activate` or `POST /api/v1/auth/password-reset/confirm`, respectively. The backend does not implement the frontend pages.

Set `WORKMARK_FRONTEND_BASE_URL` to `https://workmark.in` in production and to the appropriate HTTPS origin in staging. Development/test may use `http://localhost:5173`; HTTP is accepted only for loopback in those profiles. Do not include a path, query, credentials, or fragment in the base URL. Configure application, ingress, reverse proxy, CDN, hosting, analytics, and error tracking to exclude callback URLs/query strings from logs; this repository cannot enforce external logging configuration.

Production/staging require SMTP STARTTLS and hostname verification, a verified sender, and the separately managed Base64-encoded 32-byte `ACCOUNT_TOKEN_OUTBOX_KEY`. Resend never returns a raw token. In default development mode token delivery does not send SMTP; resend explicitly returns `503` rather than claiming delivery. To exercise SMTP locally use the dev profile with `SMTP_ENABLED=true`, `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD`, `SMTP_FROM`, a valid outbox key, and a STARTTLS-capable server. Normal dev/test onboarding and reset requests can still expose development tokens as before; never use those profiles in production.

## Azure and release gates

- Supply `SPRING_PROFILES_ACTIVE=prod`, `WORKMARK_FRONTEND_BASE_URL=https://workmark.in`, `CORS_ALLOWED_ORIGINS=https://workmark.in`, `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `DB_SSL_MODE=verify-full`, `JWT_SECRET`, `ACCOUNT_TOKEN_OUTBOX_KEY`, `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_FROM`, and accurate `TRUSTED_PROXY_CIDRS` through Azure configuration/Key Vault as appropriate. Do not place secret values in frontend settings.
- Optional `ACCOUNT_ACTIVATION_RESEND_COOLDOWN` defaults to `PT60S`; activation TTL defaults to `PT24H`. Reset request cooldown defaults to `PT60S`; reset TTL defaults to `PT30M`.
- **Password-reset security release gate remains open:** verify real staging SMTP STARTTLS/hostname validation, token delivery, reset/replay, account enumeration behavior, throttling, and callback URL log redaction before release. Mocked mail tests do not prove staging delivery.
- Validate the frontend routes and token sanitization with the frontend team; verify network isolation, TLS trust, outbox monitoring/retries, proxy trust, secret rotation, backup/restore and V15 migration rehearsal. Do not expose Swagger publicly.
- The legacy `PATCH /api/v1/companies/{id}/status` now requires `reason`; update any existing callers before deployment.

## Test evidence

`.\gradlew.bat test bootJar` completed successfully against the working tree: **117 tests, 0 failures, 0 errors, 0 skipped**, across 22 suites, including Docker-backed PostgreSQL integration tests. Tests cover directory/details, role denial, status transitions, JWT invalidation after reactivation, a login paused across suspension/reactivation, concurrent transitions and stale account writes, audit rollback, resend token supersession, and archived outbox suppression. This does not constitute a real Azure, SMTP-provider, or frontend deployment test.

The OpenAPI document was compared with the relevant controllers, DTOs and security configuration; YAML parsing with duplicate-key rejection and local reference resolution succeeded. A separate full OpenAPI schema-validator run was not performed.

## Changed files

- Platform companies: `PlatformCompanyController.java`, `PlatformCompanyDtos.java`, `PlatformCompanyDirectory.java`, `CompanyActivationService.java`, `CompanyController.java`, `CompanyService.java`, `CompanyStatus.java`, `CompanyStatusHistoryWriter.java`.
- Authentication and security: `UserAccount.java`, `UserAccountRepository.java`, `AuthService.java`, `FrontendLinks.java`, `DevelopmentAccountTokenDelivery.java`, `PostgresAccountTokenOutbox.java`, `SmtpAccountTokenDelivery.java`, `JwtAuthenticationFilter.java`, `GlobalExceptionHandler.java`.
- Configuration and schema: `application.yml`, `application-dev.yml`, `application-staging.yml`, `application-prod.yml`, `V15__platform_company_management.sql`.
- Tests: `AuthServiceTest.java`, `PostgresAccountTokenOutboxIntegrationTest.java`, `SmtpAccountTokenDeliveryTest.java`, `CompanyOnboardingIntegrationTest.java`, `CompanyServiceTest.java`.
- Documentation: `README.md`, [BACKEND_IMPLEMENTATION_REPORT.md](./BACKEND_IMPLEMENTATION_REPORT.md), [FRONTEND_API_CONTRACT.md](./FRONTEND_API_CONTRACT.md), [openapi.yaml](./openapi.yaml).

