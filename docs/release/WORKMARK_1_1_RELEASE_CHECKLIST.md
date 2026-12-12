# WorkMark 1.1 Release Checklist and Runbook

**Status: NO-GO — staging acceptance, performance, security and owner approval remain open.**
Updated 2026-12-13. Azure discovery was read-only. Local rehearsals used synthetic
data only. No live resource was changed, no production database was accessed,
and no secret value or production employee data was retrieved.

## Repository and implementation baseline

| Repository | Checked-out feature ref | Default branch | Verified state |
|---|---|---|---|
| Backend `rajneesh-sys/WorkMark` | `feature/WM-0001` at `d943a99` | `main` at `35b87bd` | Reporting APIs, CSV/XLSX exports, and V1–V18 migrations are present. Draft PR [#3](https://github.com/rajneesh-sys/WorkMark/pull/3) exists. |
| Frontend `rajneesh-sys/Workmark-UI-proj` | PR head `WM-UI-0001` at `34066dd` | `main` at `4e8e148` | Reporting page, role-aware route/navigation, API services, and export download are present. Draft PR [#5](https://github.com/rajneesh-sys/Workmark-UI-proj/pull/5) exists. |

No master execution tracker was found in either repository; the available
session todo tracker was empty. This file is the consolidated release gate and
operator runbook. Draft PRs exist for the backend [#3](https://github.com/rajneesh-sys/WorkMark/pull/3)
and frontend [#5](https://github.com/rajneesh-sys/Workmark-UI-proj/pull/5).
Neither has been merged. Backend commit `d943a99` tightens the export
defaults and updates regression tests/contract and release evidence. Its
build/test and Dependency-Check passed on both push run `49012583617` and PR
run `49012587409`; publish and Azure deployment jobs were skipped. The
workflows were checked: feature-branch/PR validation cannot run production
deployment jobs.

Verified repository-only evidence:

* Backend `.\gradlew.bat test --no-daemon --console=plain --rerun-tasks` in an
  isolated worktree containing the current changes: **226 tests passed, 0
  failures, 0 errors, 0 skipped**.
* Backend GitHub CI for `d943a99`: build/test and production-image build passed
  on both push run `49012583617` and PR run `49012587409`; dependency scans
  were in progress at this update. Publish and Azure deployment jobs were
  skipped.
* Frontend `npm run typecheck`, `npm run lint`, production build, and serial
  `npm run test`: **202 tests passed** after the reporting export-timeout
  change. The production build passed with validated production URL variables.
  The full mocked Playwright suite passed **30/30**, including five synthetic
  role visibility/route cases. Frontend PR checks passed; its deploy job was
  skipped.
* Frontend `npm audit` and `npm audit --omit=dev`: **0 vulnerabilities** in
  each report. This does not replace backend runtime/development dependency
  coverage or live advisory-database freshness.
* Backend Dependency-Check run `49012587409`: **0 reported vulnerabilities**.
  Its job log shows a masked `NVD_API_KEY` was supplied, but NVD database
  freshness was not verified. Sonatype OSS Index was disabled for missing
  credentials; no CVSS policy is configured. The report artifact is attached
  to the run. The scan does not establish full dependency security coverage.
* A real local backend/frontend integration used synthetic accounts for all
  five roles. Authentication, report pages/filters/pagination, CSV/XLSX,
  tenant and manager boundaries, attendance/leave, account deactivation and
  company suspension/reactivation passed. This is not an approved Azure
  staging sign-off.
* Local capacity test on a 0.5-CPU/1-GiB backend: 5,000-row CSV/XLSX returned
  200; requests above configured limits returned 413; with one permit, three
  concurrent exports returned `200, 429, 429`. Observed heap peaks were about
  144–165 MB of 259.5 MB and container peaks 479–503 MB of 1 GiB. Sampling
  was sparse; these are indicative local measurements only. Hikari reached 5
  active connections of 10 with 0 pending in one synthetic run; reliable
  sustained GC/CPU figures were not retained.
* The measured normal workforce API p95 increased from 58 ms without exports
  to 193 ms during exports (+233%), above the provisional 25% degradation
  target. The target therefore **fails** and export limits remain provisional.
  Current defaults are CSV/XLSX 5,000 rows, 8 MiB output, 50,000 scoped
  employees, one export per tenant/process, and a 30-second query timeout.
  The limiter is process-local, not replica-global.
* Read-only Azure discovery found ACA `workmark-app` at 0.5 CPU/1 GiB, one
  minimum/maximum replica and HTTP concurrency scaling at 10; PostgreSQL
  `workmark-db` is Standard_B2s, 32 GiB, PostgreSQL 18, `max_connections=429`,
  seven-day backup retention, HA disabled. These findings do not establish
  adequate export capacity.
* Fresh V1–V17 migrations followed by V17→V18 passed on a disposable database;
  PostgreSQL backup/restore preserved verification counts and V18 history.
  The previous backend revision started, passed readiness, login and
  authenticated `/me` against the restored V18 schema. No destructive
  rollback was performed.
* The frontend full formatting check still reports 24 pre-existing
  discrepancies; none are in reporting-related files, so no unrelated
  formatting changes were made.

## Consolidated release gates

| Blocker | Severity | Required evidence | Exact action | Copilot can resolve autonomously? | Product-owner intervention? |
|---|---|---|---|---|---|
| Release owner review and remaining evidence gates | High | Green exact-commit CI plus staging, performance, security and rollback evidence | Backend commit `d943a99` passed build/test, dependency scan and image build on push and PR runs; deployment/publication jobs were skipped. Frontend PR checks passed. Do not merge until the remaining gates are resolved | CI monitoring complete; remaining staging/policy gates need owner input | **Yes** |
| Azure staging acceptance remains outstanding | High | Approved isolated staging URLs, five test roles, sanitized fixtures, HTTP/error evidence | Repeat the already-passed local synthetic integration against owner-provided staging; include migration, auth, tenant/manager boundaries, reports, exports, attendance/leave, suspension/deactivation, and errors | Only after owner provisions access and test accounts | **Yes** |
| Export performance acceptance fails locally | High | Agreed API-latency target met on isolated staging at verified target capacity | Local p95 degraded 233% (58→193 ms) during exports against a provisional 25% ceiling. Diagnose in approved staging, measure heap/GC/RSS/CPU/pool pressure and either reduce limits/fix contention or obtain explicit SLO acceptance | Can investigate with approved isolated staging; cannot waive SLO | **Yes** |
| Provisional export limits are not production-validated | High | Supported row/byte/concurrency limits measured at actual container/database capacity | Current 5,000 CSV/XLSX rows, 8 MiB, 50,000 scoped employees, one export per tenant/process and 30-second query timeout are conservative provisional defaults, not certified production limits. Repeat tests after staging performance issue is resolved | Can tune code after evidence; no live configuration changes | **Yes** |
| PostgreSQL migration/rollback rehearsal | High | Backup/restore validation, V18 history, previous app readiness and authenticated API checks on V18 | Disposable local rehearsal passed fresh V1–V17, V17→V18, backup/restore and previous revision startup/login/`/me`. Owner must still verify Azure backup retention and authorize staging rehearsal. Never delete schema or reverse migration in production | Local rehearsal complete; Azure/staging requires owner access | **Yes** |
| Deployable rollback artifacts and procedure | High | Retained prior backend image digest; verified ACA revision/traffic rollback; retained or reproducible prior frontend build; staging rollback smoke evidence | Record the active and previous backend image SHA/digest and verify ACR retention; verify a previous frontend build can be redeployed or rehearse source-revert deployment; validate both rollback paths in staging | Can document/rehearse after access is authorized | **Yes** |
| Export audit retention has no automated enforcement | Medium | Approved retention owner, volume forecast, archival/deletion procedure, least-privilege and restore evidence | Have the data/security owner approve a retention mechanism compatible with the immutable V18 trigger; implement and test only in a separately approved change | Can design/test after decision; cannot choose retention policy or delete audit records autonomously | **Yes** |
| Dependency coverage and freshness | Medium | Current NVD data, scan report/artifact, direct/transitive review, agreed severity threshold; disposition of unavailable Sonatype source | Configure `NVD_API_KEY` as a GitHub Actions secret; rerun Dependency-Check; review its report and keep artifacts on failure. Enable Sonatype Guide only with approved current credentials/config, otherwise document that coverage gap and use GitHub Dependabot plus `npm audit` as compensating checks | Can rerun scans and triage non-secret reports | **Yes**, to provision credentials/approve risk policy |
| Frontend production format check | Low/Medium | Reporting-related formatting is clean; disposition for 24 existing discrepancies | All 24 reported discrepancies are outside reporting-related files. No unrelated formatting was changed; record as pre-existing or approve a separate cleanup | Yes, for reporting files; unrelated cleanup needs scope approval | **Yes** for scope/policy |
| Password reset / mail delivery deployment gates | High | Compatible backend, SMTP STARTTLS/hostname verification, outbox key/config, queue monitoring, callback URL redaction, authorized mailbox and security checks | Keep `VITE_PASSWORD_RESET_ENABLED` unset/false until the backend security handoff’s exact requirements are signed off | Can validate code/config shape, not real provider or environment behavior | **Yes** |
| Release owner sign-off | High | Sanitized staging report, security/backend/frontend/environment owners’ approval, production window and rollback authority | Review this checklist and the evidence bundle; explicitly authorize the production workflow | No | **Yes** |

The real local synthetic integration exercised backend APIs through the actual
frontend for five roles, including role restrictions and cross-tenant
isolation. It does not replace owner-approved staging acceptance or prove
Azure production capacity.

## Azure read-only verification

Read-only inspection was authorized and performed. The active subscription was
verified before queries. Verified resources: resource group `workmark-rg`,
Container App `workmark-app`, PostgreSQL Flexible Server `workmark-db`,
registry `workmarkcontainregistry`; no staging resource was found. Findings:
ACA South India, 0.5 CPU/1 GiB, active revision
`workmark-app--0000031`, min/max one replica, HTTP concurrent-request scaler
at 10. PostgreSQL 18 Standard_B2s, 32 GiB, `max_connections=429`, seven-day
backup retention, HA disabled. Runtime environment had only
`SPRING_PROFILES_ACTIVE=prod` among the inspected non-secret settings; no JVM
flags, Hikari overrides, export-limit overrides, or request/query-timeout
overrides were found. Backend export SQL statement timeout is 30 seconds;
frontend download timeout is 60 seconds. Hikari's default maximum pool size
is 10 (observed locally); the Azure app has no pool override, so verify the
effective runtime metric rather than assuming that default. No secrets or live
database connections were queried.

These exact read-only commands reproduce the metadata discovery. Confirm the
active account/subscription before use. They do not change Azure context or
retrieve secret values:

```powershell
$account = az account show --query "{id:id,name:name,state:state}" --output json | ConvertFrom-Json
$subscription = $account.id
$metadataQuery = "{id:id,name:name,location:location,resourceGroup:resourceGroup,revisionMode:properties.configuration.activeRevisionsMode,ingress:properties.configuration.ingress,containerResources:properties.template.containers[].resources,scale:properties.template.scale}"
$app = az containerapp show --subscription $subscription --resource-group workmark-rg --name workmark-app --query $metadataQuery --output json | ConvertFrom-Json
$app | ConvertTo-Json -Depth 8
az containerapp revision list --subscription $subscription --resource-group workmark-rg --name workmark-app --query "[].{name:name,active:properties.active,trafficWeight:properties.trafficWeight,createdTime:properties.createdTime,replicas:properties.replicas}" --output table
```

The `$app` object contains only the requested resource metadata, resources and
replica scaling settings; it does not fetch container environment values.
Read the names of relevant environment settings without reading their values:

```powershell
az containerapp show --subscription $subscription --resource-group workmark-rg --name workmark-app --query "properties.template.containers[].env[?name=='JAVA_TOOL_OPTIONS' || name=='JAVA_OPTS'].name" --output tsv
$safeNames = @(
  'SPRING_PROFILES_ACTIVE',
  'SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE',
  'SPRING_DATASOURCE_HIKARI_MINIMUMIDLE',
  'SPRING_DATASOURCE_HIKARI_CONNECTIONTIMEOUT',
  'SPRING_DATASOURCE_HIKARI_VALIDATIONTIMEOUT',
  'SPRING_DATASOURCE_HIKARI_IDLETIMEOUT',
  'SPRING_DATASOURCE_HIKARI_MAXLIFETIME',
  'APP_REPORTING_EXPORT_MAXCSVROWS',
  'APP_REPORTING_EXPORT_MAXEXCELROWS',
  'APP_REPORTING_EXPORT_MAXSCOPEEMPLOYEES',
  'APP_REPORTING_EXPORT_MAXBYTES',
  'APP_REPORTING_EXPORT_MAXCONCURRENTPERTENANT',
  'APP_REPORTING_EXPORT_MAXCONCURRENTGLOBAL',
  'APP_REPORTING_EXPORT_QUERYTIMEOUTSECONDS',
  'APP_REPORTING_EXPORT_AUDITRETENTIONDAYS',
  'SPRING_TRANSACTION_DEFAULTTIMEOUT',
  'SERVER_TOMCAT_CONNECTIONTIMEOUT'
)
$safeFilter = ($safeNames | ForEach-Object { "name=='$_'" }) -join ' || '
$safeSettingsQuery = "properties.template.containers[].env[?$safeFilter].{name:name,value:value}"
az containerapp show --subscription $subscription --resource-group workmark-rg --name workmark-app --query $safeSettingsQuery --output table
```

Only query those names after verifying none have been used to store secrets.
The filter excludes database URLs/usernames/passwords, JWT material, SMTP
credentials, registry credentials, outbox keys, and all other secret names.
Spring Boot environment-variable names replace periods with underscores,
remove dashes, and uppercase the remaining characters; the names above follow
that mapping.

The repository Dockerfile launches `java -jar` without heap flags and no
application configuration sets an explicit JVM maximum. If either JVM option
name is present, inspect its deployment setting privately and record only the
heap flags; do not dump or paste the entire setting. The actual maximum heap
can also be read from the protected Spring actuator metric using an
owner-approved Super Admin token injected from a secret manager:

```powershell
$apiBase = "https://<approved-api-host>"
$headers = @{ Authorization = "Bearer $env:WORKMARK_READONLY_SUPERADMIN_TOKEN" }
try {
  Invoke-RestMethod -Method Get -Uri "$apiBase/actuator/metrics/jvm.memory.max?tag=area:heap" -Headers $headers |
    Select-Object name, measurements | ConvertTo-Json -Depth 4
} finally {
  Remove-Item Env:WORKMARK_READONLY_SUPERADMIN_TOKEN -ErrorAction SilentlyContinue
}
```

This is a read-only API call; do not put the token literal into command
history, output, or evidence. The backend restricts actuator metrics to
Super Admin. If no approved metrics account exists, have the environment
owner capture the metric without sharing credentials.

Get the app resource ID for time-series metrics without printing app
environment variables:

```powershell
$appId = $app.id
$start = (Get-Date).ToUniversalTime().AddDays(-7).ToString('o')
$end = (Get-Date).ToUniversalTime().ToString('o')
foreach ($metric in @('UsageNanoCores','WorkingSetBytes','Replicas')) {
  az monitor metrics list --subscription $subscription --resource $appId --metric $metric --interval PT1M --aggregation Average Maximum --start-time $start --end-time $end --output json
}
```

List PostgreSQL Flexible Servers without revealing connection secrets, then
query only the chosen server’s compute and connection-limit settings:

```powershell
az postgres flexible-server show --subscription $subscription --resource-group workmark-rg --name workmark-db --query "{name:name,location:location,sku:sku,storage:storage,version:version,backupRetentionDays:backup.backupRetentionDays,highAvailability:highAvailability}" --output json
az postgres flexible-server parameter show --subscription $subscription --resource-group workmark-rg --server-name workmark-db --name max_connections --query "{name:name,value:value,source:source}" --output json
```

For database-observed `SHOW max_connections;` and current connection count,
use an approved read-only database identity through the approved secret
manager. Do not put credentials in command-line arguments, shell history,
logs, or this report.

### Azure Portal path

1. Select the authorized subscription and resource group `workmark-rg`.
2. Open Container App `workmark-app` → **Overview** and **Monitoring →
   Metrics**. Capture CPU Usage, Memory Working Set Bytes, and Replica Count
   over at least the benchmark and representative seven-day window.
3. Open **Scale** for min/max replicas and each scale rule; open **Revisions
   and replicas** for active revisions/replica counts.
4. Open **Containers** and inspect resource requests/limits; inspect only
   whitelisted non-secret environment values as above. Never reveal or export
   secret values.
5. In **PostgreSQL Flexible Server**, record compute tier/vCores, storage,
   availability/backup retention, `max_connections`, and Metrics → Active
   connections. Keep the server resource name in the approved evidence, not
   in public issue comments.
6. Confirm the application connection-pool settings against the ACA
   environment and compare aggregate pool maximum with PostgreSQL
   `max_connections`, all replicas, workers, admin/monitoring clients, and
   failover headroom.

## Performance and capacity plan

An actual local backend/frontend stack and PostgreSQL were run with synthetic
data. The backend container was constrained to the verified Azure app limit
(0.5 CPU/1 GiB); PostgreSQL was not constrained to Standard_B2s, so this is not
production-equivalent. At 5,000 rows, CSV and XLSX each returned 200; larger
unfiltered results were rejected with 413; three concurrent exports returned
`200, 429, 429`. Sampled heap peaks were 144–165 MB / 259.5 MB maximum heap,
and container peaks were 479–503 MB / 1 GiB. Sampling was sparse. A 10,000-row
XLSX run reached about 84% of max heap.

The blocking result is normal API latency: workforce p95 was 58 ms without
exports and 193 ms while exports ran (+233%), above the provisional 25%
degradation threshold. Do not call these limits safe for production. The
current 5,000-row CSV/XLSX cap, one process-local export permit, 8 MiB output,
50,000 scoped employees and 30-second query timeout are conservative
provisional defaults, not a validated capacity recommendation. No production
configuration was changed.

Before accepting performance, repeat against an isolated staging stack with
the verified Azure CPU/memory and PostgreSQL tier; capture API p50/p95/p99,
heap/GC/RSS/CPU, database pool pressure, concurrent/repeated exports,
oversized rejection, cleanup and normal API latency. Agree whether the 25%
threshold is mandatory; if it is, investigate the observed contention and
rerun before release. The frontend download timeout is 60 seconds and the
backend export query timeout is 30 seconds; verify gateway/request timeouts in
staging.

## Staging release preparation

No Azure staging app/database or staging Static Web App was found. The local
synthetic environment validated the actual backend and frontend across all
five roles: authentication; workforce, attendance and leave reporting;
filters/pagination; CSV/XLSX downloads; role-aware navigation; manager
direct-report restriction; cross-tenant isolation; account deactivation;
company suspension/reactivation; and existing attendance/leave behavior.
This does not replace remote staging validation.

Owner must provide an isolated staging target, non-production configuration,
five test accounts and synthetic-fixture cleanup plan. Then deploy using
`SPRING_PROFILES_ACTIVE=staging`, verify readiness and Flyway V1–V18, deploy
the UI with `VITE_API_BASE_URL=https://<approved-staging-api>/api/v1` and
`EXPECTED_API_ORIGIN=https://<approved-staging-api>`, and repeat the above
checks plus error cases (400/401/403/413/429/5xx/timeouts). Never use
production employee data or point staging at production.

## Dependency security

The backend workflow uses OWASP Dependency-Check against `runtimeClasspath`
and uploads its HTML report. The Gradle configuration reads `NVD_API_KEY` from
the environment; the GitHub Actions workflow maps the repository secret of
that name. The latest scan reported zero vulnerabilities, and its job log shows a masked
NVD key was supplied; retained evidence does not establish database
freshness. Sonatype OSS Index was unavailable without credentials.
Test/build dependencies are outside `runtimeClasspath`, and no CVSS threshold
is configured.

Owner/CI steps:

1. If no valid key is configured, request one at
   [NVD API Key Request](https://nvd.nist.gov/developers/request-an-api-key).
   Store it in GitHub **Settings → Secrets and variables → Actions → New
   repository secret** as `NVD_API_KEY` (never a repository variable or
   source file). The existing backend workflow already maps that secret to
   the Dependency-Check job. Confirm update/freshness timestamps in the next
   report without printing the secret.
2. Rerun the backend `dependency-scan` job and inspect scan timestamps,
   analyzer/data-source warnings, all findings, and the uploaded
   `dependency-check-report.html`.
3. For Sonatype, use the official
   [Guide PAT instructions](https://help.sonatype.com/en/using-guide-personal-access-tokens-with-oss-index-api-integrations.html)
   to create a token. If the security owner approves the analyzer and its
   usage terms, store the Guide account identifier as
   `SONATYPE_GUIDE_USERNAME` and token as `SONATYPE_GUIDE_TOKEN` in GitHub
   Actions repository secrets. The current workflow and Gradle configuration
   do not pass these credentials or configure the Guide endpoint; a reviewed
   code change must wire these secret names into the Dependency-Check job and
   the plugin's supported OSS Index settings before the analyzer can run.
   Never paste credentials into Gradle files, command lines, logs, or reports.
   Otherwise record the source as unavailable and retain the compensating
   current advisory checks.
4. Run `npm audit` and `npm audit --omit=dev` in the UI repo and review
   GitHub Dependabot alerts/dependency review for both lockfiles/manifests.
   Do not suppress findings merely to make CI green.
5. Define an approved severity threshold, triage SLA, and retained reports
   before production sign-off.

## Migration, backup and rollback

V18 is additive: it introduces `report_export_audit_events`, indexes, actor
tenant FK, uniqueness, and an immutability trigger. A disposable local
database was migrated from fresh V1 through V17, then V17→V18; readiness and
JPA schema validation passed. The local PostgreSQL superuser pre-installed
`btree_gist` because the configured application role cannot create that
extension. A custom-format `pg_dump` was restored into a separate synthetic
database; verification counts and migration version 18 matched. The previous
backend revision built from `main` started on the restored V18 schema and
passed readiness, synthetic Super Admin login, and authenticated `/me`.
This is local-only evidence: Azure backup readiness, restore duration, full
checksum comparison and remote staging rehearsal remain outstanding. Never
delete schema or reverse a migration to roll back an application.

After production approval, use the verified resource names and active
subscription to create/list an Azure-managed backup. Creating a backup is a
production operation and these commands are runbook instructions only:

```powershell
$account = az account show --query "{id:id,name:name}" --output json | ConvertFrom-Json
$subscription = $account.id
$backupName = "workmark-pre-1.1-$((Get-Date).ToUniversalTime().ToString('yyyyMMdd-HHmm'))"
az postgres flexible-server backup create --subscription $subscription --resource-group workmark-rg --server-name workmark-db --name $backupName
az postgres flexible-server backup list --subscription $subscription --resource-group workmark-rg --server-name workmark-db --output table
```

Verify backup status/retention and rehearse a restore to an already approved
isolated server before relying on it. A restore-to-new-server command creates
Azure resources and is intentionally not run or prescribed without cost and
environment approval. Never run destructive rollback SQL or manually delete
Flyway history. After V18, recovery is either a tested compatible application
rollback with schema retained, or a separately approved database restore that
explicitly accounts for writes since the backup.

## Production runbook

Production deployment is prohibited until the release gates above are
approved. No deployment command in this document has been executed.

### Required GitHub configuration

Backend workflow `.github/workflows/ci.yml`:

* Repository/environment variables: `ENABLE_GHCR_PUBLISH=true` if GHCR
  publishing is desired; `ENABLE_AZURE_DEPLOY=true` only when production
  approval is granted.
* GitHub Actions secrets: `WORKMARKAPP_AZURE_CLIENT_ID`,
  `WORKMARKAPP_AZURE_TENANT_ID`, `WORKMARKAPP_AZURE_SUBSCRIPTION_ID`,
  `WORKMARKAPP_REGISTRY_USERNAME`, `WORKMARKAPP_REGISTRY_PASSWORD`, and
  `NVD_API_KEY`.
* Runtime secrets must be configured on the existing ACA/Key Vault, not in
  GitHub workflow variables: `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`,
  `JWT_SECRET`, `ACCOUNT_TOKEN_OUTBOX_KEY`, `SMTP_USERNAME`,
  `SMTP_PASSWORD`, plus any configured registry or SMTP credentials.
* Runtime non-secret configuration includes `SPRING_PROFILES_ACTIVE=prod`,
  `DB_SSL_MODE=verify-full`, `WORKMARK_FRONTEND_BASE_URL`,
  `CORS_ALLOWED_ORIGINS`, `SMTP_HOST`, `SMTP_PORT`, `SMTP_FROM`,
  `TRUSTED_PROXY_CIDRS`, and any approved `APP_REPORTING_EXPORT_*` /
  `SPRING_DATASOURCE_HIKARI_*` settings. Keep
  `PASSWORD_RESET_ASYNC_ENABLED=false` until its independent rollout gates
  are closed.

Frontend workflow `.github/workflows/azure-static-web-apps-jolly-wave-05b752800.yml`:

* GitHub secret: `AZURE_STATIC_WEB_APPS_API_TOKEN_JOLLY_WAVE_05B752800`.
* GitHub variables: `VITE_API_BASE_URL`, `EXPECTED_API_ORIGIN`, and
  `VITE_PASSWORD_RESET_ENABLED` (leave unset/false until separately approved).
* `GITHUB_TOKEN` is supplied by GitHub Actions.

### Ordered deployment

1. **Pre-deployment:** review this checklist, verify approved PRs and exact
   merge SHAs, green backend build/test/dependency-scan and frontend CI,
   staged live integration report, export capacity evidence, and explicit
   release owner approval. Ensure production credentials remain in Key Vault
   or the approved secret store.
2. **Backup:** create/verify the PostgreSQL backup above; record UTC time,
   backup ID/status, server, retention, and restore owner. Do not proceed if
   restore readiness is unknown.
3. **Backend:** merge only after approval. Existing workflow deploys the
   tested `main` push to `workmark-app` in `workmark-rg` when
   `ENABLE_AZURE_DEPLOY=true`. Keep this variable unset/false until the
   production change is explicitly approved. After approval, the merge push
   itself triggers deployment; there is no separate production deploy command.
   The workflow builds/deploys image
   `workmarkcontainregistry.azurecr.io/workmark-app:<commit-sha>`. It rejects
   a stale `main` SHA and waits for CI/dependency scan. Record the resulting
   full SHA and image digest, and verify the prior compatible image is still
   retained. Do not manually deploy a different SHA.
4. **Migration:** verify startup logs and Flyway `flyway_schema_history` at
   V18, no failed validation, and readiness healthy. Do not infer success
   solely from container revision readiness.
5. **Backend smoke:** use approved synthetic smoke accounts to check
   `/actuator/health/readiness`, authentication, report summary, role scope,
   CSV and XLSX response headers/downloads, 403/413/429 paths, attendance,
   leave, suspend/reactivate, and account deactivation. Do not log credentials
   or employee payloads.
6. **Frontend:** confirm production variables against the approved frontend
   and API origins, keep reset confirmation disabled unless its independent
   gates are signed off, then merge the reviewed UI PR. A push to `main`
   automatically runs the existing Static Web Apps workflow and deploys
   `dist`; validate CSP, HTTPS, CORS, routes, and response headers. For an
   explicitly approved retry from `main`, use:

   ```powershell
   gh workflow run azure-static-web-apps-jolly-wave-05b752800.yml --repo rajneesh-sys/Workmark-UI-proj --ref main
   gh run list --repo rajneesh-sys/Workmark-UI-proj --workflow azure-static-web-apps-jolly-wave-05b752800.yml --branch main --limit 5
   ```
7. **Reporting smoke:** as approved roles, verify dates, pagination,
   workforce/attendance/leave views, CSV/XLSX files, sanitized filenames,
   no-store headers, and no fabricated metrics.
8. **Monitoring:** monitor health, failed requests, export 429/413/5xx/timeouts,
   request p95, CPU, working-set memory, replicas, restarts, DB active
   connections/pool waits, query duration, and audit event completion. Compare
   against pre-approved thresholds and preserve sanitized evidence.
9. **Rollback trigger:** readiness failure, migration validation failure,
   elevated 5xx/401/403 anomalies, unauthorized scope exposure, repeated
   export timeout/OOM/restart, DB pool exhaustion, or normal API latency
   degradation above the approved threshold.
10. **Rollback:** stop/disable traffic to the new revision using the owner’s
    ACA revision/traffic procedure; restore the last verified backend image
    only if its digest is retained and it is tested against V18, otherwise
    use the rehearsed database restore plan. The current frontend workflow
    does not retain a deployable `dist` artifact in GitHub; if no prior SWA
    artifact is available, use an approved source-revert PR and merge it to
    `main` to trigger a rebuild/deploy. Rehearse that path first. Do not
    attempt to reverse V18 or delete audit rows. Run the previous-version
    health and business smoke checks and record all changes.

An operator-approved direct backend rollback command, only for a tested
previous image compatible with V18, is:

```powershell
az containerapp update --subscription "<approved-subscription-id>" --resource-group workmark-rg --name workmark-app --image "workmarkcontainregistry.azurecr.io/workmark-app:<approved-previous-git-sha>"
```

This changes the production app and is provided for the runbook only; do not
execute without explicit production change approval. Prefer the normal
revision traffic rollback when the active revisions and rollback image have
been verified.

## Product-owner actions to unblock

1. Review draft PR [#3](https://github.com/rajneesh-sys/WorkMark/pull/3) and
   [#5](https://github.com/rajneesh-sys/Workmark-UI-proj/pull/5) after the
   backend evidence update is pushed and both CI suites pass at their exact
   feature commits. Do not merge until staging, performance, dependency and
   release-owner gates are resolved.
2. Name an isolated staging environment and grant scoped access to its app,
   database, Static Web App, test-only accounts for all five roles, and
   synthetic fixture/cleanup plan.
3. Decide whether the 25% normal-API p95 degradation ceiling is mandatory;
   authorize the isolated staging benchmark and agree numeric acceptance
   thresholds. Local measurements currently exceed that ceiling.
4. Verify NVD database freshness in the CI report; provision `NVD_API_KEY` as
   a GitHub Actions secret if absent. Approve Sonatype Guide credentials and
   workflow integration, or formally accept the unavailable analyzer with
   compensating evidence. Never place credentials in source or logs.
5. Assign the V18 audit retention owner and approve a compliant retention
   mechanism; approve the V18-compatible rollback/restore strategy.
6. Approve/deny repository-wide formatting cleanup and the password-reset
   release gate separately.
7. After staging evidence is reviewed, explicitly approve the production
   change window and rollback authority.

Until these actions and the required evidence are complete, the verdict is
**NO-GO**. Do not label the release ready or deploy to production.

## References

* [Backend reporting contract](../reporting/04-api-contract.md)
* [Backend Phase 4A executive summary](../reporting/audit/01-executive-summary.md)
* [Backend performance evidence and protocol](../reporting/audit/03-performance-and-memory-audit.md)
* [Backend migration findings](../reporting/audit/04-database-and-migration-audit.md)
* [Backend dependency findings](../reporting/audit/05-dependency-security-audit.md)
* [Frontend API integration](https://github.com/rajneesh-sys/Workmark-UI-proj/blob/WM-UI-0001/docs/API_INTEGRATION.md)
* [Frontend live test plan](https://github.com/rajneesh-sys/Workmark-UI-proj/blob/WM-UI-0001/docs/LIVE_INTEGRATION_TEST_PLAN.md)
* [Frontend release acceptance matrix](https://github.com/rajneesh-sys/Workmark-UI-proj/blob/WM-UI-0001/docs/RELEASE_ACCEPTANCE_MATRIX.md)
* [Azure Container Apps metrics](https://learn.microsoft.com/en-us/azure/container-apps/metrics)
* [Azure PostgreSQL Flexible Server backup CLI](https://learn.microsoft.com/en-us/cli/azure/postgres/flexible-server/backup?view=azure-cli-latest)
* [NVD API key request](https://nvd.nist.gov/developers/request-an-api-key)
* [Sonatype Guide PAT for OSS Index integrations](https://help.sonatype.com/en/using-guide-personal-access-tokens-with-oss-index-api-integrations.html)
* [Spring Boot environment-variable binding](https://docs.spring.io/spring-boot/reference/features/external-config.html#features.external-config.typesafe-configuration-properties.relaxed-binding.environment-variables)
