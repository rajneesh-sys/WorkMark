# WorkMark

WorkMark is a Java 21 / Spring Boot 4.2.1 modular monolith for company leave and attendance management. It uses a shared PostgreSQL schema with company-scoped rows, Flyway migrations, stateless JWT access tokens, and role-based authorization.

## Requirements

- Java 21
- Gradle 8.14 or newer
- PostgreSQL 15 or newer (or Docker Compose)

## Run locally

1. Create a PostgreSQL database and user.
2. Set the required environment variables in the shell that will run the app:

   ```powershell
   $env:SPRING_PROFILES_ACTIVE = "dev"
   $env:DB_URL = "jdbc:postgresql://localhost:5432/workmark"
   $env:DB_USERNAME = "your-database-user"
   $env:DB_PASSWORD = "your-database-password"
   $env:DB_SSL_MODE = "disable"
   $env:JWT_SECRET = "use-a-private-random-secret-with-at-least-32-bytes"
   $env:JWT_EXPIRATION_SECONDS = "3600"
   gradle bootRun
   ```

   Hibernate validates the schema; Flyway applies migrations on startup. Do not configure Hibernate schema update in production.

## Run with Docker Compose

For local development, copy `.env.example` to `.env`, replace all sample passwords and the JWT secret with private values, and run:

```powershell
docker compose -f docker-compose.yml -f docker-compose.dev.yml up --build
```

The development override publishes PostgreSQL only on loopback at `127.0.0.1:5432` and enables the public OpenAPI JSON document. The base Compose file does not publish the database port; PostgreSQL is reachable only by the application on the internal Compose network. It creates a separate, least-privilege application role for the app. Persistent data is stored in the `workmark-data` volume. The sample `.env` values are for local development only and must be replaced.

For production Compose deployments, do not use the development override. Configure production secrets through the deployment platform, provide a trusted PostgreSQL server certificate/key using `POSTGRES_TLS_CERT_PATH` and `POSTGRES_TLS_KEY_PATH`, and run:

```powershell
docker compose -f docker-compose.yml -f docker-compose.prod.yml up --build
```

The production override enables PostgreSQL TLS and requires JDBC `sslmode=verify-full`; the certificate must be valid for the `postgres` service name and trusted by the application's JVM. Keep the database host port unpublished. The application uses a separate database superuser only to initialize the least-privilege app role. For an externally managed database, deploy the application container without the local PostgreSQL service and provide `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, and `DB_SSL_MODE=verify-full` through the deployment platform.

The host-run development profile supports `DB_SSL_MODE=disable` for local PostgreSQL. Production defaults to `verify-full`. Production SMTP is configured with `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, and `SMTP_FROM`. Invitation, activation/setup, and password-reset messages are stored in the same transaction as their token changes, encrypted with AES-256-GCM, then delivered by a background worker after commit. Retries reuse the same expiring token with capped exponential backoff; successful, expired, and exhausted messages have their encrypted payload removed. Set `ACCOUNT_TOKEN_OUTBOX_KEY` to a separately managed Base64-encoded 32-byte key (for example, generate one with `openssl rand -base64 32`); do not reuse `JWT_SECRET` or commit the key. `ACCOUNT_TOKEN_OUTBOX_MAX_ATTEMPTS`, `ACCOUNT_TOKEN_OUTBOX_BASE_RETRY_DELAY`, `ACCOUNT_TOKEN_OUTBOX_MAX_RETRY_DELAY`, and `ACCOUNT_TOKEN_OUTBOX_POLL_INTERVAL_MS` control worker retry behavior. The worker logs message IDs and failure categories only, never email addresses or tokens. The Docker image runs as a non-root user; Compose makes the app filesystem read-only, enables a readiness health check, and drops Linux capabilities. `.env` files and local build artifacts are excluded from the Docker context, and `.env.*` is ignored by Git except for `.env.example`. Never copy development TLS settings into production.

## Azure production domains

The backend runs in Azure Container Apps; the frontend is a separate Azure Static Web App and is not included in this repository. Configure these **runtime** environment variables on the backend container:

| Variable | Production value / action |
|---|---|
| `SPRING_PROFILES_ACTIVE` | `prod` (required; the application otherwise defaults to `dev`) |
| `PASSWORD_RESET_ASYNC_ENABLED` | `false` during migration and validation; `true` only after the reset rollout gates are met |
| `WORKMARK_FRONTEND_BASE_URL` | `https://workmark.in` (canonical activation and reset email origin) |
| `CORS_ALLOWED_ORIGINS` | `https://workmark.in` (exact origin, no trailing slash) |
| `SMTP_FROM` | `info@workmark.in`, only after the existing SMTP provider verifies/authorizes that sender |
| `DB_SSL_MODE` | `verify-full` |
| `SWAGGER_ENABLED`, `SWAGGER_PUBLIC` | `false`, `false` unless authenticated documentation is deliberately enabled |
| `TRUSTED_PROXY_CIDRS` | Set only to verified immediate ingress proxy CIDRs for the actual Azure topology; otherwise leave empty |

`WORKMARK_FRONTEND_BASE_URL` and a nonempty `CORS_ALLOWED_ORIGINS` are required in production and staging; startup fails if either is missing. To support the optional alias without redirecting it first, set `CORS_ALLOWED_ORIGINS=https://workmark.in,https://www.workmark.in` and bind a valid certificate for the alias. This does not change email links. Production/staging reject wildcard, non-HTTPS and loopback CORS origins; development defaults to `http://localhost:5173`, and can override it with `CORS_ALLOWED_ORIGINS`. Never use the local values from `.env.example` in production.

Keep the existing `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `JWT_SECRET`, `JWT_ISSUER`, `JWT_AUDIENCE`, `ACCOUNT_TOKEN_OUTBOX_KEY`, `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_AUTH`, `SMTP_STARTTLS`, and `SMTP_STARTTLS_REQUIRED` settings and secret references unchanged unless a separately reviewed change is necessary. Store passwords, keys and credentials in Azure secrets or Key Vault, not Git or build arguments. Preserve the outbox key across revisions. SMTP requires STARTTLS and hostname verification; changing the sender does not require changing SMTP credentials, but must be authorized by the provider.

Required existing settings include `DB_URL` (without embedded credentials), `DB_USERNAME`, `SMTP_HOST` and the verified `SMTP_FROM`. The default SMTP port is 587 with authentication and STARTTLS required; retain the provider's `SMTP_PORT` and `SMTP_USERNAME` as applicable. Treat `DB_PASSWORD`, `JWT_SECRET`, `ACCOUNT_TOKEN_OUTBOX_KEY`, and `SMTP_PASSWORD` as secrets and retain their existing Azure secret references; `SMTP_USERNAME` and `DB_USERNAME` can also be stored as secrets. `JWT_ISSUER` and `JWT_AUDIENCE` are non-secret and must remain consistent with existing deployments. Bootstrap credentials are needed only when explicitly enabling initial Super Admin bootstrap.

The frontend's existing API base URL setting must resolve to `https://api.workmark.in` (or `https://api.workmark.in/api/v1` if that frontend expects the API prefix). Its variable name and build-time/runtime injection mechanism belong to the separate frontend repository; do not put backend secrets in the frontend. Its CSP must allow `https://api.workmark.in` in `connect-src` without weakening other directives. Its hosting must serve `/activate` and `/reset-password`, immediately remove token query strings, and exclude those query strings from all access, analytics and error logs.

Bind the frontend and API domains to their respective Azure services with valid certificates and DNS ownership verification; enable HTTPS and HTTP-to-HTTPS redirects at the edge. Bind or redirect `www` only if desired. Verify HSTS on the public HTTPS response at the edge: Spring writes HSTS only when it sees a secure request, and TLS may terminate before the container. The backend CSP applies to backend responses, not the Static Web App. The API uses bearer JWTs, no authentication cookies and no credentialed CORS; do not set a shared cookie domain. The static OpenAPI contract uses a relative `/api/v1` server; the generated document derives its server from the request and is disabled by default in production. Check any enabled documentation through the public host before relying on its generated server URL. Do not blindly enable forwarded-header processing: first establish trusted-proxy boundaries and test spoofed headers; client-IP forwarding is separately restricted by `TRUSTED_PROXY_CIDRS`.

### Deployment and rollback

1. Record the current image digest, revision/traffic allocation and non-secret settings; securely retain references to current secrets. Verify DNS, certificates, frontend configuration, sender authorization and the staging release gates below. Configure the CI and production-environment protections described below before enabling Azure deployment. Do not put domain settings or secrets in image build arguments.
2. Before deploying a revision containing V17, follow [the reset migration and rollout procedure](docs/integration/PASSWORD_RESET_SECURITY_ACCEPTANCE.md#migration-and-azure-container-apps-rollout). Block both reset endpoints at every ingress, drain V16 requests, revoke potentially stale reset tokens as documented, and stop old workers before V17. The migration rejects active queue records; old workers must never process V17 jobs. Set runtime variables externally, preserve secret references, and deploy only the reviewed compatible image with intake disabled until validation.
3. From an authorized test environment, verify HTTPS and redirects on both public hosts, CORS preflight for `Authorization` and `Content-Type` from the allowed origin, denial of unlisted origins, an authenticated API request, and no public Swagger. Verify actual activation and reset delivery, single use and expiry with an authorized mailbox, without logging tokens. Repeat browser flows against the separate frontend and validate its CSP, URL cleanup and log redaction.
4. If checks fail, block both reset endpoints and follow the reset-specific rollback procedure in the acceptance report. An older image alone is not a safe rollback after V17. Retain the outbox key and other existing secrets; restore only an approved compatible image/database combination, accounting for lost writes.

## Staging deployment

1. Provision a persistent PostgreSQL 15 or newer database, a least-privilege application role able to create and migrate objects in its application schema, private network access, and TLS. Before starting the application, have a database administrator connect to **that database** and run `CREATE EXTENSION IF NOT EXISTS btree_gist;`. Do not grant the application role superuser privileges. Use a DNS name matching the server certificate in `DB_URL` (for example `jdbc:postgresql://db.example.internal:5432/workmark`) and set `DB_SSL_MODE=verify-full`. Provide the issuing CA to the PostgreSQL JDBC driver, for example as a read-only mount at `/home/appuser/.postgresql/root.crt`, readable by container UID 10001, or use the JDBC `sslrootcert` URL parameter. Do not disable certificate or hostname checks.
2. Set `SPRING_PROFILES_ACTIVE=staging` and supply `WORKMARK_FRONTEND_BASE_URL`, `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `JWT_SECRET`, `ACCOUNT_TOKEN_OUTBOX_KEY`, `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, and a provider-verified `SMTP_FROM` using the deployment platform's configuration and secret manager. Set non-secret routing settings such as `CORS_ALLOWED_ORIGINS` and `TRUSTED_PROXY_CIDRS` for the actual staging topology. Keep secrets out of Git, image layers, build arguments, logs, and shell history; restrict access and rotate them independently. Generate the outbox key with `openssl rand -base64 32` and a separate JWT secret with `openssl rand -base64 48` in a secure environment. Store the outputs directly in the secret manager. Preserve the outbox key for queued messages and corresponding database backups; changing it makes existing encrypted messages unreadable.
3. Configure an SMTP provider supporting authenticated STARTTLS (normally port 587), with `SMTP_AUTH=true`, `SMTP_STARTTLS=true`, and `SMTP_STARTTLS_REQUIRED=true`. The application requires STARTTLS and hostname verification; trust the provider's CA in the JVM truststore, and never configure trust-all. From the same network and with equivalent CA trust, check the actual endpoint without sending credentials:

   ```sh
   openssl s_client -starttls smtp -connect smtp.example.com:587 \
     -servername smtp.example.com -verify_hostname smtp.example.com \
     -verify_return_error -CAfile /path/to/trusted-ca.pem </dev/null
   ```

   Confirm verification succeeds, then use an authorized staging mailbox to exercise both account activation and password reset through the application. Check the outbox reaches `DELIVERED`, and test retries and expiry with an isolated unavailable SMTP endpoint. In an isolated test, verify a wrong hostname, untrusted certificate, and a server without STARTTLS fail closed. Do not print mailbox contents, SMTP credentials, activation tokens, or reset tokens in CI, tickets, or logs. These checks require the real staging server and are not covered by mocked CI tests.
4. Deploy the reviewed image by immutable digest, for example `ghcr.io/rajneesh-sys/workmark@sha256:<digest>`, through the platform's container deployment mechanism. Inject secrets at runtime rather than baking them into the image; use TLS at the ingress and restrict database and SMTP network access. The production Compose example builds locally and uses a local PostgreSQL service; for managed staging PostgreSQL deploy the app container separately with the staging settings above.
5. After migrations and startup, check `/actuator/health` and `/actuator/health/readiness` from an authorized network location and confirm HTTP 200 / `UP`. Readiness alone does not guarantee SMTP delivery or a working database query; check Flyway history and perform an authenticated database-backed API request as well. Monitor outbox delivery, retry, expiry and exhaustion metrics and alert on persistent failures.

### Backup and migration rehearsal

Before deploying, take an encrypted PostgreSQL backup and retain it with access controls and an independently tested recovery procedure. For example, with `PGHOST`, `PGPORT`, `PGDATABASE`, `PGUSER`, `PGSSLMODE=verify-full`, and `PGSSLROOTCERT` set securely, use `pg_dump -Fc -f workmark.backup` and securely transfer the backup. Supply database authentication through a protected password file or secret manager, not command-line arguments. Restore with `pg_restore --exit-on-error --no-owner -d <isolated-empty-database> workmark.backup` to a separately provisioned database with `btree_gist`, and validate the data, Flyway history, and application access.

Rehearse the target image's migrations on a restored, sanitized production-like copy, including existing V11 data where applicable; check `flyway_schema_history` and representative tenant data. Plan a maintenance window, stop writers, take and verify a fresh backup, and define recovery owners and restore time objectives. Flyway forward migrations do not provide an automatic rollback: if rollback is required, restore the compatible database backup and previous image together, accounting for writes lost since the backup. Never change historical migration files or rehearse against the live target database.

V17 request snapshots depend on PostgreSQL transaction history. Drain active reset requests before a logical backup; if a restore contains active requests, keep intake and workers stopped until an approved reconciliation plan is established. See the acceptance report's restore precautions.

### GitHub Actions and image publishing

CI checks the push or pull request diff, runs the complete Java 21 test suite against PostgreSQL 15 and 17 service containers, builds the application and image, and scans production and test runtime dependencies with OWASP Dependency-Check. The unchanged CVSS 7.0 gate fails the dependency-scan job when a finding at or above that score remains; test and scan reports are uploaded even on failure when available. NVD availability or rate limiting can fail or delay a scan.

Azure deployment is disabled unless the repository variable `ENABLE_AZURE_DEPLOY=true` is set. Before enabling it, require the `build-test` and `dependency-scan` checks in `main` branch protection and configure the GitHub `production` environment with required reviewers and deployment-branch restrictions. The CI deploy job runs only for a `main` push after both jobs succeed, checks out that tested commit, and rejects it if `main` has moved. Manual CI runs and pull requests cannot deploy. It preserves the existing Azure login and registry secret references and does not set Container Apps environment variables. The source commit is tested, but the deploy action rebuilds its image; mutable base images can differ from the image tested in CI. Protect approval and registry access, and review immutable image promotion before production use.

No manually created GitHub secret is required for basic CI. The optional `NVD_API_KEY` repository secret speeds vulnerability data updates; it is not supplied to forked pull requests. Optional GHCR publishing requires the repository variable `ENABLE_GHCR_PUBLISH=true`, Actions package-write permission, and the built-in `GITHUB_TOKEN` (no personal access token). Only successful pushes to `main` publish, tagged `sha-<full commit SHA>`. Release tags matching `v1.2.3` or `v1.2.3-rc.1` already pointing at that commit are also published: push the Git tag before pushing that commit to `main`. A tag push alone never publishes. Pull requests and other branches build without publishing. Package visibility and deployment pull authorization must be configured separately.

## API and initial Super Admin

- API prefix: `/api/v1`
- OpenAPI document: `http://localhost:8080/v3/api-docs`
- Health: `http://localhost:8080/actuator/health`

The application exposes the OpenAPI JSON document but does not package an interactive Swagger UI. In development, the document is enabled and public by the `dev` profile. It is disabled and non-public by default in production. To enable authenticated production access, set `SWAGGER_ENABLED=true` while leaving `SWAGGER_PUBLIC=false`; `/v3/api-docs` then requires a valid bearer token. Do not set `SWAGGER_PUBLIC=true` in production.

For API exploration, import `http://localhost:8080/v3/api-docs` into Postman or another OpenAPI-compatible client. IntelliJ HTTP Client and other request tools can also exercise the documented `/api/v1` endpoints with a locally issued bearer token. Do not place real credentials or tokens in checked-in request files.

Interactive Swagger UI may be reconsidered only after a maintained Springdoc/WebJar release bundles a verified DOMPurify version at or above 3.5.0, the packaged runtime is confirmed free of the flagged assets, and the dependency scan and security review pass.

Super Admin bootstrap is disabled by default. To create the initial platform administrator, set these environment variables before starting the application:

```powershell
$env:SUPER_ADMIN_BOOTSTRAP_ENABLED = "true"
$env:SUPER_ADMIN_NAME = "Platform Owner"
$env:SUPER_ADMIN_EMAIL = "platform-owner@example.com"
$env:SUPER_ADMIN_PASSWORD = "use-a-private-password-of-at-least-12-characters"
.\gradlew.bat bootRun
```

Run bootstrap against the persistent target database, **not** a temporary GitHub Actions database. Inject these values securely into the target deployment for one startup. When enabled, all four properties are required; the password must be at least 12 characters and no more than 72 UTF-8 bytes. Startup creates one active `SUPER_ADMIN` with a null `company_id`, BCrypt-hashed password, and configured display name. A PostgreSQL transaction advisory lock serializes concurrent application startups, and database unique indexes/check constraints independently enforce one Super Admin, unique case-insensitive email, and the Super Admin tenant rule. Existing Super Admin accounts are not modified. After successful creation, set `SUPER_ADMIN_BOOTSTRAP_ENABLED=false`, remove `SUPER_ADMIN_PASSWORD` from the deployment environment and secret injection, and redeploy. Verify login with `POST /api/v1/auth/login`, then call `GET /api/v1/auth/me` with the returned bearer token and verify its role is `SUPER_ADMIN`. Handle the password and token securely and do not log them.

Login is `POST /api/v1/auth/login`. Send the returned token as `Authorization: Bearer <accessToken>`. `GET /api/v1/auth/me` returns the authenticated user. Logout is `POST /api/v1/auth/logout`; it invalidates all existing JWTs for that account.

## Company onboarding

Only a logged-in `SUPER_ADMIN` can register a company using `POST /api/v1/companies`. The request contains company details and the first admin's name/email; it does not accept a role or password. The company and inactive `COMPANY_ADMIN` account are committed in one transaction. A random, one-time password-setup token is generated; only its SHA-256 hash and expiration are stored. In `dev` and `test`, the token is returned for local use; in `prod` and `staging`, it is queued for encrypted SMTP delivery and omitted from the API response. The durable queue is claimed using PostgreSQL row locking and recovers pending messages after restarts. The token expires after `ACCOUNT_ACTIVATION_TTL` (default 24 hours).

The admin sets a password at `POST /api/v1/auth/activate`, then signs in through `/api/v1/auth/login`. Passwords must be at least 12 characters, fit within BCrypt's 72 UTF-8-byte limit, and not be common, repetitive, or sequential. Activation is one-time and cannot change the assigned role. In `dev` and `test`, the one-time token is returned for local testing; `prod` and `staging` queue it for SMTP and never return it in the API response. Password reset uses `POST /api/v1/auth/password-reset/request` and `/api/v1/auth/password-reset/confirm`; production reset requests have a generic response and use the same encrypted outbox delivery flow. There is no public company or Super Admin registration endpoint.

Reset tokens expire after `PASSWORD_RESET_TTL` (default `PT30M`). Confirmation requires an active account and active company, consumes the token, and invalidates the account's existing JWTs. A password change, account deactivation or company suspension/archival revokes outstanding reset tokens.

The encrypted, bounded asynchronous request stage is controlled by `PASSWORD_RESET_ASYNC_ENABLED` (default `false`, staging/production only). With this version, staging and production return `503` for valid reset requests while it is disabled or the queue is full; development/test retain their synchronous behavior. IP admission occurs before queueing; the worker applies the account limit before issuing a token, so account-throttled attempts also consume queue capacity. Both reset endpoints limit bodies to 4 KiB, and confirmation has a separate distributed IP limit (default 10 attempts per window, then `429`). See [the security acceptance report](docs/integration/PASSWORD_RESET_SECURITY_ACCEPTANCE.md) for capacity and retry configuration, release gates, and rolling-upgrade and drain-before-rollback precautions. The frontend restriction remains until the documented deployment checks and approvals are complete.

Set `WORKMARK_FRONTEND_BASE_URL` to the HTTPS frontend origin in staging/production so token emails link to `/activate` and `/reset-password`. HTTP is permitted only for development/test loopback. Callback tokens are query parameters: the frontend must remove them from the URL immediately and hosting/proxy logs must not record them. A Super Admin can discover and manage companies through the directory and lifecycle operations described in [the integration contract](docs/integration/FRONTEND_API_CONTRACT.md). The legacy company status endpoint now requires a reason. Archive is reversible and does not delete tenant data; restoring leaves the company suspended. See [the implementation report](docs/integration/BACKEND_IMPLEMENTATION_REPORT.md) for migration, SMTP, security and deployment gates.

Company administrators and HR can create employee logins using `POST /api/v1/auth/employee-account`. A company administrator can create HR or manager logins at `POST /api/v1/auth/company-account`. Creating an employee or manager login is rejected if any account is already linked to that employee, including a disabled or pending account. `POST /api/v1/auth/password` lets a user change their password; all existing access tokens are invalidated and the user must sign in again.

## Modules

Read-only reporting is available under `/api/v1/reporting`. Workforce, recorded attendance and leave reports are tenant-scoped; managers see current direct reports and employees see only themselves. Upcoming leave and pending approval-scope reports are available; missing submission history produces unknown pending age, not zero. Authorized historical reports include inactive employees without changing operational attendance access; upcoming defaults to active employees. Department attribution and employee status are current, not historical. Authorized CSV/XLSX exports are bounded and audited; V18 adds audit events. Defaults and limitations are in the [API contract](docs/reporting/04-api-contract.md) and [OpenAPI](docs/reporting/openapi.yaml). New balance/utilization/turnaround reports and schedule/payroll analytics remain deferred. Export limits, dependencies and migration require production-like validation before release.

| Module | Main routes |
|---|---|
| Auth | `/auth/login`, `/auth/activate`, `/auth/logout`, `/auth/me` |
| Company | `POST /companies` (Super Admin only), `/companies/me`, `/companies/{id}/status` (Super Admin only; transitions are audited) |
| Employee | `/employees`, `/employees/imports` (bulk CSV/XLSX import: template, preview, confirm, error report, history) |
| Department | `/departments` |
| Leave | `/leaves`, `/leaves/pending`, `/leaves/policies`, `/leaves/balances`, `/leaves/{id}/history`, `/leaves/{id}/approve`, `/leaves/{id}/reject`, `/leaves/{id}/cancel` |
| Attendance | `/attendance/check-in`, `/attendance/check-out`, `/attendance/daily`, `/attendance/employee`, `/attendance/{id}/corrections`, `/attendance/summary/monthly` |

Employee, department, attendance, leave request, balance ledger and leave history list APIs accept Spring pageable parameters (`page`, `size`, and `sort`); page size is capped at 100. Department deletion is rejected while employees reference it. Employee and department status values are `ACTIVE` and `INACTIVE`. Leave days are counted as inclusive calendar days; holiday/weekend calendars and half-day policies are intentionally not included. Paid leave approvals require an active leave policy and available ledger balance. HR and company administrators can manage policy and allocation; unpaid leave does not consume a balance. Approved future leave cancellation restores its balance and every leave status transition is audited. Carry-forward limits are supported, but non-zero carry-forward expiry is rejected until the ledger can correctly account for consumption across expiring allocation lots.

Attendance check-in uses the company's configured IANA timezone (UTC by default); update it through the company profile. Check-out can close an open check-in from the previous local day. HR and company administrators can correct attendance only with a reason; before/after values are retained in an immutable audit history. Attendance summary totals cover one employee and one calendar month.

Company administrators and HR can create employees in bulk from a CSV, XLSX or XLS file under `/api/v1/employees/imports`: download a tenant-scoped template, upload the file for validation and preview (duplicates, unknown departments/managers, manager cycles, invalid dates), then confirm. Confirmation re-validates every row and inserts atomically by default; rows are never overwritten, formulas are never evaluated, and optional login-account provisioning reuses the activation outbox. Limits are configured with `EMPLOYEE_IMPORT_*` variables (default 2 MiB / 1000 rows); V21 adds the `employee_imports` audit table. See [docs/employee-import](docs/employee-import/01-architecture-and-api-design.md) and its [OpenAPI](docs/employee-import/openapi.yaml).

## Tenant and authorization model

Clients cannot supply a tenant selector for data access. The authenticated principal's company ID is the sole source of tenant context, and every company-owned lookup includes that ID. A company-owned employee reference (manager, department, leave, attendance, or user account) is validated within that same company; database composite foreign keys reinforce those boundaries.

Roles:

- `SUPER_ADMIN`: platform-wide company lifecycle operations.
- `COMPANY_ADMIN`: company profile, staff, and approvals.
- `HR`: staff administration and approvals.
- `MANAGER`: employee, leave, and attendance access limited to direct reports; approval only for their direct reports.
- `EMPLOYEE`: self-service leave and attendance when the account is linked to an employee.

`SUPER_ADMIN` is not publicly self-registered; the initial platform account must be provisioned through a controlled operator process.

JWTs are signed with an environment-supplied HMAC secret, expire after a configurable interval, and contain no tenant authority claims. Every request reloads the account and checks its token version and company status. The logout implementation is deliberately stateful: it revokes all access tokens belonging to that account. Security responses include a restrictive Content-Security-Policy and a Permissions-Policy; inline scripts and styles are not permitted.

JWTs require `iss=workmark` and `aud=workmark-api` by default. Override only through `JWT_ISSUER` and `JWT_AUDIENCE` where all signing and verification deployments share the same values. Expiration must be positive and no more than 86400 seconds.

Failed logins are temporarily throttled by both source IP and normalized account identifier. Limits are configurable with `LOGIN_RATE_LIMIT_MAX_FAILURES`, `LOGIN_RATE_LIMIT_WINDOW`, `LOGIN_RATE_LIMIT_BASE_BLOCK`, `LOGIN_RATE_LIMIT_MAX_BLOCK`, and `LOGIN_RATE_LIMIT_MAX_TRACKED_KEYS`. Development and test use an in-memory limiter; production uses PostgreSQL-backed shared buckets with HMAC-hashed identifiers. Forwarded IP headers are ignored unless the immediate proxy is listed in `TRUSTED_PROXY_CIDRS`. Configure `CORS_ALLOWED_ORIGINS` as a comma-separated exact-origin allowlist; defaults vary by profile and wildcard origins are not supported.

Deactivating an employee deactivates every linked account and increments its token version in the same transaction. Reactivating the employee record does not reactivate its account; an authorized account-recovery/reactivation workflow must be completed separately.

## Database and configuration

- Schema migrations: `src/main/resources/db/migration/V1__initial_schema.sql` through `V14__password_reset_bucket_cleanup_index.sql`
- V8 leave overlap exclusion requires PostgreSQL's `btree_gist` extension in the same database used by `DB_URL`. Docker initialization installs it before application migrations on a new data volume. For an existing/local database, connect as a database administrator and run `CREATE EXTENSION IF NOT EXISTS btree_gist;`, for example:

  ```powershell
  psql -h localhost -p 5432 -U your-database-admin -d workmark -c "CREATE EXTENSION IF NOT EXISTS btree_gist;"
  ```

  For an existing Docker volume, run:

  ```powershell
  docker compose exec postgres sh -lc 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "CREATE EXTENSION IF NOT EXISTS btree_gist;"'
  ```

  Init scripts do not rerun for an existing volume; do not delete the volume to apply this change. Restart the application after the extension is installed. Keep the application role least-privileged rather than granting it superuser access.

For externally managed PostgreSQL, provision `btree_gist` with a database administrator before deploying V8 or V11. The application role must not be granted superuser privileges. From an administrator shell:

```powershell
psql "$env:DB_URL" -U "database-admin" -v ON_ERROR_STOP=1 -c "CREATE EXTENSION IF NOT EXISTS btree_gist;"
```

The repository also provides `scripts/provision-btree-gist.ps1`; it requires the database URL, administrator username, and secure administrator password, and intentionally does not grant any role-based privilege escalation.
- Configuration: `application.yml`, `application-dev.yml`, and `application-prod.yml`
- Required secrets and database properties are environment variables; see `.env.example`. `SUPER_ADMIN_BOOTSTRAP_ENABLED` defaults to `false`.
- Spring Boot Actuator exposes health and info publicly; metrics require a Super Admin token.

## Tests

Run the complete unit and PostgreSQL integration suites locally with:

```powershell
.\scripts\test-postgres.ps1
```

The script starts a separate, non-persistent PostgreSQL 17 Compose service, runs `clean test bootJar`, and removes the service and its data when the run finishes. Set `WORKMARK_TEST_POSTGRES_IMAGE` to `postgres:15-alpine` to run against PostgreSQL 15. CI runs the entire suite against both versions. Integration tests create an isolated database per test class and initialize `btree_gist`; they require the explicit `WORKMARK_TEST_POSTGRES_URL`, `WORKMARK_TEST_POSTGRES_USERNAME`, and `WORKMARK_TEST_POSTGRES_PASSWORD` settings. Missing or unreachable PostgreSQL fails the tests with setup details rather than skipping them. A direct `.\gradlew.bat test` is supported when those variables point to a dedicated test-only PostgreSQL service with `CREATEDB` permission; do not point them at development, staging, or production data. SMTP sender tests use mocks and do not require credentials. Real database TLS, SMTP STARTTLS/certificate/hostname verification, and delivery require the staging checks above.
