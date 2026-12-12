# WorkMark 1.1 Release Checklist and Runbook

**Status: NO-GO — release evidence and owner approvals remain open.**  
Prepared 2026-12-12 from the checked-out feature branches. No Azure account,
staging target, production resource, database, secret value, or customer data
was accessed.

## Repository and implementation baseline

| Repository | Checked-out feature ref | Default branch | Verified state |
|---|---|---|---|
| Backend `rajneesh-sys/WorkMark` | `feature/WM-0001` at `cb3dc13` | `main` at `35b87bd` | Reporting APIs, CSV/XLSX exports, and V1–V18 migrations are present. |
| Frontend `rajneesh-sys/Workmark-UI-proj` | `WM-UI-0001` at `f317ce2` | `main` at `4e8e148` | Reporting page, role-aware route/navigation, API services, and export download are present. |

No master execution tracker was found in either repository; the available
session todo tracker was empty. This file is the consolidated release gate and
operator runbook. Do not treat feature-branch presence as a release: neither
feature tip is on `main`. The reporting changes are not in open PRs, and this
worktree has uncommitted release-document changes in the backend and
uncommitted timeout/E2E changes in the frontend.

The backend’s latest CI run (`48999142530`) failed at `git diff --check`
because of trailing Markdown spaces in the added audit reports; dependency
scan passed, while build/test did not run. Those whitespace defects are fixed
in the current local working tree, but the branch must be updated and CI
rerun. The UI feature branch has no reporting-tip CI run in the available
workflow history.

Verified repository-only evidence:

* Backend `.\gradlew.bat test --no-daemon --rerun-tasks`: **226 tests passed,
  0 failures, 0 errors, 0 skipped**.
* Frontend `npm run typecheck`, `npm run lint`, production build, and serial
  `npm run test`: **202 tests passed** after the reporting export-timeout
  change. The production build passed with validated production URL variables.
  The full mocked Playwright suite passed **30/30**, including five synthetic
  role visibility/route cases.
* Frontend `npm audit` and `npm audit --omit=dev`: **0 vulnerabilities** in
  each report. This does not replace backend runtime/development dependency
  coverage or live advisory-database freshness.
* Backend Dependency-Check: **0 reported vulnerabilities**, but no NVD API key
  was supplied, Sonatype OSS Index was unavailable for missing credentials,
  and database freshness/CVSS policy are not proven.
* The existing backend synthetic integration test generated 25,000 directory
  rows locally: CSV **2,014,293 bytes / 2,688 ms** and XLSX
  **1,417,779 bytes / 3,391 ms** in this run. These are local Testcontainers
  observations only, not heap/RSS/GC, concurrent-load, or Azure capacity
  evidence.
* Current provisional export limits are CSV 50,000 rows, XLSX 25,000 rows,
  8 MiB output, 50,000 scoped employees, two exports per process, and a
  30-second query timeout. Do not raise or call them production-safe without
  measurements. The limiter is process-local, not replica-global.
* V18 adds an export audit table and is covered by fresh-schema and populated
  V17-to-V18 tests. No production-like backup/restore or old-image/new-schema
  rehearsal was found. An application rollback does not reverse Flyway.

## Consolidated release gates

| Blocker | Severity | Required evidence | Exact action | Copilot can resolve autonomously? | Product-owner intervention? |
|---|---|---|---|---|---|
| Feature branches are not released and backend feature-tip CI failed | High | Both PRs reviewed/merged; CI green at exact merge SHAs | Corrected local Markdown whitespace must be delivered on the backend branch; rerun backend CI and UI CI; merge both PRs only after review/approval | Can prepare/fix and verify locally; cannot publish/merge | **Yes** |
| Real backend/frontend integration and five-role acceptance | High | Approved isolated staging URLs, all five test roles, sanitized fixtures, HTTP/error evidence | Run the staging scenario below: login/RBAC, tenant and manager boundaries, reports/filters/pagination, CSV/XLSX, attendance, leave, company suspension, account deactivation, and error cases | Can run only after an authorized target and credentials are supplied | **Yes** |
| Azure capacity and export performance | High | Actual CPU/memory, JVM max heap, replicas/scalers, PostgreSQL tier/connections, pool settings, repeated/concurrent export metrics, normal API latency | Collect the read-only Azure values below, then run the synthetic benchmark against isolated staging with matching capacity; publish p50/p95/p99, heap/GC/RSS/CPU, pool pressure, errors and cleanup | Harness/documentation can be prepared; measurements require approved infrastructure access | **Yes** |
| Production export limits not empirically justified | High | Measured safe limits at actual container and database capacity | Do not change current limits based on guesswork. After benchmark, lower values if needed and rerun full load suite; retain process-local concurrency disclosure | No, not without representative measurements | **Yes** |
| PostgreSQL migration/rollback rehearsal | High | Backup completion and restore validation; `flyway_schema_history` at V18; app startup and representative requests on V18; prior app behavior against V18 or a documented compatible rollback plan | Rehearse on an isolated sanitized restore. Confirm V18 is additive, record Flyway checksums, and validate rollback by restoring backup or deploying a tested compatible image. Never delete schema or reverse migration in production | Can analyze scripts and execute in authorized isolated staging | **Yes** |
| Deployable rollback artifacts and procedure | High | Retained prior backend image digest; verified ACA revision/traffic rollback; retained or reproducible prior frontend build; staging rollback smoke evidence | Record the active and previous backend image SHA/digest and verify ACR retention; verify a previous frontend build can be redeployed or rehearse source-revert deployment; validate both rollback paths in staging | Can document/rehearse after access is authorized | **Yes** |
| Export audit retention has no automated enforcement | Medium | Approved retention owner, volume forecast, archival/deletion procedure, least-privilege and restore evidence | Have the data/security owner approve a retention mechanism compatible with the immutable V18 trigger; implement and test only in a separately approved change | Can design/test after decision; cannot choose retention policy or delete audit records autonomously | **Yes** |
| Dependency coverage and freshness | Medium | Current NVD data, scan report/artifact, direct/transitive review, agreed severity threshold; disposition of unavailable Sonatype source | Configure `NVD_API_KEY` as a GitHub Actions secret; rerun Dependency-Check; review its report and keep artifacts on failure. Enable Sonatype Guide only with approved current credentials/config, otherwise document that coverage gap and use GitHub Dependabot plus `npm audit` as compensating checks | Can rerun scans and triage non-secret reports | **Yes**, to provision credentials/approve risk policy |
| Frontend production format check | Low/Medium | Full `npm run format:check` green | The check currently reports 24 existing files outside reporting changes; either approve a separate formatting-only cleanup or record an explicit CI policy exception. New/changed feature files have targeted Prettier checks | Yes, but broad formatting creates unrelated churn and needs a scope decision | **Yes** for scope/policy |
| Password reset / mail delivery deployment gates | High | Compatible backend, SMTP STARTTLS/hostname verification, outbox key/config, queue monitoring, callback URL redaction, authorized mailbox and security checks | Keep `VITE_PASSWORD_RESET_ENABLED` unset/false until the backend security handoff’s exact requirements are signed off | Can validate code/config shape, not real provider or environment behavior | **Yes** |
| Release owner sign-off | High | Sanitized staging report, security/backend/frontend/environment owners’ approval, production window and rollback authority | Review this checklist and the evidence bundle; explicitly authorize the production workflow | No | **Yes** |

The reports and analytics implementation is present in the feature branches.
The backend test matrix includes role/scope and export tests; frontend unit
tests cover API query grouping, download sanitization/object-URL cleanup, and
navigation role visibility. Playwright role checks are mocked and do not
replace live RBAC or tenant-isolation tests. No real backend/frontend
integration or all-five-role live E2E run has been verified.

## Azure read-only verification

**Do not run these commands until the product/environment owner authorizes
read-only Azure inspection.** They do not retrieve secret values. Verified
backend identifiers from `.github/workflows/ci.yml` are resource group
`workmark-rg`, Container App `workmark-app`, and registry
`workmarkcontainregistry`. No PostgreSQL server resource name or staging
resource name was verified.

Run in PowerShell after authenticating to the owner-approved subscription.
Supply the subscription ID explicitly to each command so no account context
is changed:

```powershell
$subscription = "<approved-subscription-id>"
$metadataQuery = "{id:id,name:name,location:location,resourceGroup:resourceGroup,revisionMode:properties.configuration.activeRevisionsMode,containerResources:properties.template.containers[].resources,scale:properties.template.scale}"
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
az postgres flexible-server list --subscription $subscription --query "[].{name:name,resourceGroup:resourceGroup,location:location,sku:sku.name,tier:sku.tier,version:version,storageGiB:storage.storageSizeGb,ha:highAvailability.state}" --output table
az postgres flexible-server show --subscription $subscription --resource-group "<server-resource-group>" --name "<server-name>" --query "{name:name,sku:sku,storage:storage,version:version,backupRetentionDays:backup.backupRetentionDays,highAvailability:highAvailability}" --output json
az postgres flexible-server parameter show --subscription $subscription --resource-group "<server-resource-group>" --server-name "<server-name>" --name max_connections --query "{name:name,value:value,source:source}" --output json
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

No standalone load harness, production-like target, or authorized Azure
capacity was found. The existing Testcontainers integration test creates
synthetic 25,000-row directory data and exports CSV/XLSX, but does not measure
JVM heap, RSS, GC, CPU under concurrency, or normal API latency. Do not
describe it as an Azure-capacity result.

After an isolated staging target is approved:

1. Record container CPU/memory, JVM flags/max heap, replica min/max/rules,
   PostgreSQL tier/max connections, Hikari maximum pool, and all proxy/request
   timeouts.
2. Seed synthetic-only records at representative cardinality and width,
   including long strings, Unicode, high-cardinality values, and realistic
   tenant skew. Do not copy production employee data.
3. Exercise CSV at 1k/10k/50k rows and XLSX at 1k/10k/25k rows, including
   maximum supported filters, output-size rejection, and wide-row rejection.
4. Run 1, 2, and 3+ concurrent exports, mixed formats, sustained repetitions,
   and normal attendance/leave reads during export activity. Confirm safe
   429 rejection and prompt permit/buffer cleanup after success, oversized
   result, query failure, and disconnect.
5. Capture request p50/p95/p99, throughput, status/error rates, timeouts,
   peak and retained heap, allocation/GC, process/container RSS, CPU, threads,
   DB connection/pool utilization, query plans/timings, and normal API p95
   degradation. Compare with approved acceptance thresholds; current audit
   thresholds are heap below 75% of JVM max, container memory below 80% of
   limit, no OOM/restarts, and normal API p95 degradation no more than 25%.
6. If limits fail, lower them and repeat. Do not add distributed locking or
   infrastructure to compensate for per-process concurrency without separate
   design approval.

The current frontend download timeout is 60 seconds; the backend export query
timeout is 30 seconds. This avoids the previous 15-second browser timeout
being shorter than the query limit, but does not replace gateway, end-to-end,
or performance validation.

## Staging release preparation

No authorized staging ACA app, database, Static Web App, accounts, or test
data authorization was identified. `application-staging.yml` exists, but that
does not prove an environment is deployed. The current Azure workflow deploys
backend only on a push to `main` when `ENABLE_AZURE_DEPLOY=true`; the frontend
workflow validates pull requests and deploys to its configured Static Web App
only from `main`. No staging deployment job or staging resource name is
verified.

After the owner supplies the isolated staging target and authorizes its test
accounts/data:

1. Deploy the reviewed backend feature PR to the approved staging ACA using a
   staging-only configuration and database; set `SPRING_PROFILES_ACTIVE=staging`.
   Keep Swagger disabled/publicly inaccessible.
2. Confirm ACA readiness at `/actuator/health/readiness`, startup logs,
   database connectivity, and Flyway V1–V18 history/checksums.
3. Deploy the frontend to an isolated staging Static Web App using
   `VITE_API_BASE_URL=https://<approved-staging-api>/api/v1` and
   `EXPECTED_API_ORIGIN=https://<approved-staging-api>`. Never point staging
   builds to production.
4. Run the existing mocked suite (`npm run test`, `npm run e2e`) and the
   separately guarded live suite only after the live-test plan’s explicit
   environment/data authorization and five role accounts are provided.
5. Validate login and role claims for Super Admin, Company Admin, HR, Manager,
   Employee; positive and negative tenant/direct-report/self-scope tests;
   reporting filters/pagination; every supported export type in CSV and XLSX;
   safe filename/download behavior; and 400/401/403/413/429/5xx/timeouts.
6. Exercise company suspend/reactivate and employee account deactivation with
   disposable, approved synthetic records. Also exercise attendance and leave
   reads/workflows and verify audit/log output contains no tokens or personal
   data.
7. Record sanitized evidence, fixture IDs only if synthetic/non-personal,
   cleanup owner, and final state. Do not run mutation tests or mail delivery
   against production accounts or customer records.

## Dependency security

The backend workflow uses OWASP Dependency-Check against `runtimeClasspath`
and uploads its HTML report. The Gradle configuration reads `NVD_API_KEY` from
the environment; the GitHub Actions workflow maps the repository secret of
that name. The current scan reported zero vulnerabilities but explicitly
lacked an NVD key and Sonatype OSS Index credentials. Database freshness is
unverified, test/build dependencies are outside `runtimeClasspath`, and no
CVSS threshold is configured.

Owner/CI steps:

1. Request an NVD API key at
   [NVD API Key Request](https://nvd.nist.gov/developers/request-an-api-key).
   Store it in GitHub **Settings → Secrets and variables → Actions → New
   repository secret** as `NVD_API_KEY` (never a repository variable or
   source file). The existing backend workflow already maps that secret to
   the Dependency-Check job.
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
tenant FK, uniqueness, and an immutability trigger. The integration suite
covers fresh migration and populated V17→V18 behavior. This is not a production
backup/restore, checksum, lock-duration, or mixed-version rehearsal. The
previous app version’s compatibility with V18 must be exercised or explicitly
accepted by the backend/database owner.

After explicit authorization and confirmation of the PostgreSQL server name,
the supported Azure CLI backup commands are:

```powershell
az postgres flexible-server backup create --subscription "<approved-subscription-id>" --resource-group "<server-resource-group>" --server-name "<server-name>" --name "workmark-pre-1.1-<UTC-YYYYMMDD-HHMM>"
az postgres flexible-server backup list --subscription "<approved-subscription-id>" --resource-group "<server-resource-group>" --server-name "<server-name>" --output table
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
   `ENABLE_AZURE_DEPLOY=true`; ensure the production environment variable is
   intentionally enabled before the merge, because the merge push triggers
   deployment automatically. It builds/deploys image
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

1. Authorize publication of the current local changes. From the backend
   repository, stage only the release-document fixes and checklist, commit,
   push `feature/WM-0001`, then create its PR. From the frontend repository,
   stage the API timeout/tests/docs changes, commit, push `WM-UI-0001`, then
   create its PR. Exact commands (run from each repository root):

   ```powershell
   # Backend repository
   git diff --check origin/main
   git add docs/reporting/audit/01-executive-summary.md docs/reporting/audit/02-security-audit.md docs/reporting/audit/04-database-and-migration-audit.md docs/release/WORKMARK_1_1_RELEASE_CHECKLIST.md
   git commit -m "docs: prepare WorkMark 1.1 release checklist"
   git push -u origin feature/WM-0001
   gh pr create --repo rajneesh-sys/WorkMark --base main --head feature/WM-0001 --title "WorkMark 1.1 reporting release" --body "Prepare reporting release evidence and correct release documentation."

   # Frontend repository
   git diff --check origin/main
   git add docs/API_INTEGRATION.md src/features/reporting/reporting-api.ts src/features/reporting/reporting-api.test.ts e2e/reporting.spec.ts
   git commit -m "test: verify reporting exports and role routes"
   git push -u origin WM-UI-0001
   gh pr create --repo rajneesh-sys/Workmark-UI-proj --base main --head WM-UI-0001 --title "WorkMark 1.1 reporting UI release" --body "Verify reporting export timeout and five-role routes."
   ```

   Review the resulting PRs, run backend CI and frontend CI, and approve
   merges only after release gates pass. This execution has not run these
   mutating commands.
2. Name an isolated staging environment and grant scoped access to its app,
   database, Static Web App, test-only accounts for all five roles, and
   synthetic fixture/cleanup plan.
3. Authorize read-only Azure discovery for `workmark-rg/workmark-app` and
   identify the PostgreSQL server; authorize the staging benchmark and agree
   numeric acceptance thresholds.
4. Assign the V18 audit retention owner and approve a compliant retention
   mechanism; approve the V18-compatible rollback/restore strategy.
5. Provision NVD API key and approve dependency severity policy; security
   owner to decide Sonatype Guide or formally accept its unavailable analyzer.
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
