# Password-reset security acceptance

## Decision

The reviewed backend commit is `555c86eed492263fda716d68c4711dd18b560913`. Its [GitHub Actions push run 47796752228](https://github.com/rajneesh-sys/WorkMark/actions/runs/47796752228) passed `build-test` and `dependency-scan`; the [PR run 47796765866](https://github.com/rajneesh-sys/WorkMark/actions/runs/47796765866) also passed. The PR run tests GitHub's synthetic merge revision; the push run tests the named branch commit. These runs are automated evidence, not acceptance of a deployment. Subsequent hardening and this report are worktree changes, not part of that commit, and require a new commit and CI run.

**Frontend production enablement is not authorized.** Deployment-specific checks and the security review gates below remain open. No deployment was performed or verified as part of this review.

| Decision | Status |
|---|---|
| Backend code ready for merge | Not established; the subsequent hardening requires complete validation and CI. |
| Backend ready for deployment | No; deployment controls and approvals remain open. |
| Deployed backend verified | No; no deployed revision or live environment was verified. |
| Frontend password-reset enablement authorized | No. |

## Findings and remediation

| Severity | Finding | Remediation |
|---|---|---|
| Medium | Reset issuance used the activation-token lifetime rather than `PASSWORD_RESET_TTL`; HR/manager setup used the reset lifetime. | Use the configured lifetime for each purpose. |
| Medium | Confirmation did not recheck account and tenant eligibility, and pending reset tokens could survive deactivation, suspension or a password change. | Lock the company before the account, recheck eligibility and token state, and revoke outstanding reset tokens on those transitions. |
| Medium | Concurrent reset requests could return an account-dependent 500. | Projection-based lookup and locking fix in the worktree; new CI remains pending. |
| Medium | Legacy request processing exhibited account-dependent timing locally. | Asynchronous intake mitigates the measured local signal; new staging/production replicas fail closed with 503 while it is disabled. Production-like validation remains open. |
| Medium | Synchronous account-bucket admission exposed request-history timing locally even after queue padding. | Worktree intake now checks only the IP bucket; account admission is made and persisted by the worker. Controlled local tests improved, but deployment timing remains unverified. |
| Medium | Confirmation lacked a dedicated application limiter and reset bodies had no explicit size control. | The worktree adds pre-parse distributed per-IP confirmation admission and a 4 KiB byte limit for both endpoints. Ingress protection and deployment validation remain necessary. |

Reset request rate-limit updates now use an independent transaction. This preserves counts when the enclosing request rolls back and avoids holding rate-limit row locks while acquiring company/account locks.

The follow-up review confirmed that concurrent requests for an eligible account could produce a 500 due to a stale managed entity during lock acquisition. An isolated production-profile PostgreSQL/MockMvc timing experiment also found a strong local account-enumeration signal: eligible versus unknown requests had a 7.923 ms median paired difference, 100/100 positive differences, two-sided sign-test p=1.578e-30 and AUC 0.948. These results do not establish Internet exploitability.

The worktree changes replace the initial managed-entity lookup with a projection and add atomic distributed admission. Asynchronous intake checks the IP limit and persists encrypted requests before responding, without consulting an account or its rate-limit bucket; staging and production fail closed when it is disabled. The worker applies the account limit and records its decision durably before taking company/user locks; retries reuse that decision. An account-throttled request is completed without issuing a token. The separate queue uses bounded capacity, expiry, durable per-attempt leases, retry limits, retention and transactional processing; a database security generation rejects queued requests superseded by account security changes. The confirmation limit uses a separate keyed IP bucket and applies before body parsing, including malformed requests. Both reset endpoints reject bodies over 4 KiB, including unknown-length bodies. These changes are not covered by the cited CI run.

The review also confirmed reset-specific TTL issuance, active account and company checks, account-row locking and one-time consumption, JWT version invalidation, and reset-token revocation on password changes, account deactivation and company suspension.

### Local timing comparison

The same isolated production-profile PostgreSQL/MockMvc experiment was repeated with asynchronous intake enabled and the worker paused: 15 warmup and 100 measured randomized serial blocks, plus 16 samples per category at eight-worker concurrency. Before/final-after eligible medians were 28.965/28.184 ms and unknown medians were 20.686/28.705 ms. The eligible-minus-unknown paired median changed from 7.923 ms (100/100 positive, p=1.578e-30, AUC 0.948) to -0.026 ms (50 positive, 50 negative, p=1.0, AUC 0.510). Final-after p95 was 68.081 ms for eligible and 90.665 ms for unknown; eight-worker medians were 167.415 and 182.130 ms respectively, with only 16 samples each.

The change adds durable writes and admission operations; the final serial unknown median was 8.019 ms higher and the eligible median 0.781 ms lower than before. Earlier post-change runs measured serial medians of 38.797/39.373 and 21.577/20.845 ms eligible/unknown, demonstrating substantial run-to-run variation; these figures do not isolate write overhead. Before-change eight-worker medians were 65.353 ms for eligible and 41.317 ms for unknown. These small samples are not a capacity benchmark. Throttled and repeated requests remained distinguishable from first-time requests, reflecting request/bucket state; the repeated-request category is not directly comparable because the worker was paused. These measurements do not prove the absence of a side channel: they omit a network proxy, active workers and production load. Assess request-history disclosure, database capacity, worker latency and end-to-end timing in a production-like environment before release.

After adding the HTTP boundary, the same isolated experiment (worker paused) measured serial eligible/unknown medians of 19.023/19.066 ms; paired median difference was -0.455 ms, with 40 positive and 60 negative differences, p=0.05689 and AUC 0.476. Throttled and repeated/pending requests still differed from first-time eligible requests (paired medians 8.962 ms and 5.014 ms respectively). This is local evidence only, not proof of constant-time behavior or deployed safety.

An intermediate encrypted no-op padding approach still showed a throttled-versus-eligible paired difference of 6.122 ms (99/100 positive, p=1.593e-28), so it was replaced with worker-side account admission. In a subsequent controlled local test with the worker paused and fresh IPs, account buckets were preseeded as blocked or previously used: eligible/unknown/blocked/previously-used medians were 15.369/15.339/15.392/15.340 ms. Eligible versus blocked had a paired median difference of 0.037 ms, 51 positive and 49 negative, p=0.9204, AUC 0.496; eligible versus unknown had a 0.090 ms paired difference, p=0.7644, AUC 0.500. Eligible versus archived was nominally different in this run (0.334 ms paired median, p=0.0352, AUC 0.520), among several comparisons. These finite samples, with no network or active workers, do not prove absence of a side channel.

## Staged rollout and rollback

Migration V16 is additive and uses a separate request table, so older delivery workers do not consume request jobs. Keep `PASSWORD_RESET_ASYNC_ENABLED=false` until every serving replica runs the new version and the migration and encryption key are present. New replicas return 503 for valid intake requests while disabled, but old replicas still execute the legacy path; mixed old/new intake does not provide the timing mitigation or guarantee atomic admission. After deployment, enable the flag on all serving replicas and verify queue depth, retries, expiry, SMTP delivery and end-to-end reset in an authorized environment. The request worker drains even with intake disabled. Before rollback, reapply the frontend restriction if it was lifted, disable asynchronous intake everywhere, keep new workers running until all pending requests have completed or expired, and only then stop those workers or deploy older code. Old binaries reintroduce the legacy timing and concurrent-admission risks even with the flag disabled; keep ingress protection and the frontend restriction until a safe version is restored and verified. Do not remove the migration, its trigger, or encryption key while jobs remain.

Protect or temporarily block the public reset-request endpoint at ingress while any replica uses the legacy path; a frontend restriction alone does not prevent direct HTTP requests.

The migration adds a trigger and sequence to track account security changes without a synchronous account lookup. Verify that every application database role, including any older replica during rollout, has the required access to the new sequence and tables. Review migration locking and execution time against production-sized data before deployment.

Request capacity, expiry, retention, batch size, retry count, processing lease, backoff and polling are externally configurable via the `PASSWORD_RESET_REQUEST_*` settings. Each claim consumes an attempt before processing, and expired leases can be reclaimed without exceeding the configured attempt limit. Account admission occurs at worker processing time and survives retries; the account-bucket transaction ends before company/user locks are acquired. IP-admitted but account-throttled requests consume queue capacity, increasing saturation risk under distributed abuse. Use consistent values across replicas and synchronized system clocks. A full queue returns 503, not a false acceptance. Metrics contain aggregate outcomes and unfinished count, without email addresses or tokens. Outbox SMTP delivery remains at-least-once, not exactly-once. Monitor database pressure and queue age, set appropriate gateway limits, and alert on failures, expiry and saturation.

The request `completed` outcome means processing finished, not that a token was issued or email delivered. It includes ineligible or superseded requests and requests that expire while waiting for account locks; use the separate delivery-outbox metrics to monitor mail.

## Test evidence

On 2026-12-07, the cited push run passed the Gradle test/build and production-image build. Its explicit PostgreSQL gate reported 36 tests across five suites with zero skips or failures. PostgreSQL tests used Testcontainers. The password-reset HTTP suite runs with the production profile and PostgreSQL; token delivery is mocked while the real encrypted outbox is exercised.

On the same date, a local `.\gradlew.bat test dependencyCheckAnalyze --rerun-tasks --no-daemon` run at the reviewed commit passed: **140 tests across 26 suites, zero failures, errors or skips**. The scan reported zero vulnerabilities and also lacked Sonatype coverage.

For the subsequent worktree, `.\gradlew.bat test dependencyCheckAnalyze build --rerun-tasks --no-daemon` passed **175 tests across 29 suites**, with zero failures, errors or skips. The PostgreSQL suites covered by the updated CI gate passed locally: 12 reset HTTP, seven boundary HTTP, 16 request-queue, nine rate-limiter, six delivery-outbox, two migration, 20 company-onboarding and five leave-ledger tests (77 total). The dependency scan reported zero vulnerabilities with Sonatype disabled. This is local worktree evidence, not a verified commit or a new GitHub Actions run.

The container image built by the cited CI run was for the reviewed commit, not the later worktree changes. A new production-image build and CI run are required.

The following worktree regressions passed in that full run:

- `PasswordResetHttpIntegrationTest.concurrentRequestsQueueOnlyOneResetToken`, `ineligibleAccountsReceiveTheSameResponseWithoutQueuedMail`, and `queuedRequestsCanBeDrained`.
- `PasswordResetBoundaryHttpIntegrationTest.disabledProductionIntakeIsGenericAndDoesNotPreventQueueDraining`, `malformedConfirmationsAreThrottledBeforeParsingAndKeepSecurityHeaders`, `confirmationAdmissionIsAtomicAtTheHttpBoundary`, `confirmationUsesOnlyTrustedForwardingHeaders`, `bothEndpointsEnforceFourKibibytesIncludingUtf8Bytes`, `encodedEndpointPathsCannotBypassTheBodyLimit`, and `realChunkedRequestsEnforceTheByteLimit`; `PasswordResetBoundaryFilterTest.rejectsUnknownLengthBodiesBeforeTheyReachEitherEndpoint` also exercises an unknown-length servlet stream.
- `AuthServiceTest.stagingRejectsDisabledAsyncIntakeBeforeRateLimiting`; `InMemoryPasswordResetRateLimiterTest.confirmationAdmissionIsIndependentAndProgressivelyBlocks`; `PostgresPasswordResetRateLimiterIntegrationTest.confirmationAdmissionIsDistributedAtomicAndIndependent` and `confirmationAdmissionRespectsSharedBucketCapacity`.
- `PostgresPasswordResetRateLimiterIntegrationTest.atomicAdmissionEnforcesAccountThresholdUnderConcurrency`, `newBucketsCannotExceedCapacityDuringConcurrentAdmission`, and `blockDurationStartsAfterWaitingForBucketLock`.
- `PasswordResetRequestQueueIntegrationTest.requestsAreDurableEncryptedAndProcessedAfterTheResponse`, `expiredRequestsAreDiscardedAndReleaseCapacity`, `corruptRequestsRetryThenFailWithoutIssuingTokens`, `fullQueueFailsExplicitlyWithoutCreatingARequest`, `concurrentIntakeCannotExceedQueueCapacity`, `queuedRequestsAreRevokedByAccountAndTenantSecurityChanges`, `intakeDoesNotWaitForAnAccountTableLock`, `failedQueueInsertDoesNotReturnAcceptedOrReserveCapacity`, `processingRollbackDoesNotLeaveTokenOrDeliveryAndCanRetry`, and `simultaneousRequestsAndWorkersIssueOnlyOneToken` (2, 10, 25 and 50 concurrent requests).
- `PasswordResetRequestQueueIntegrationTest.expiredLeaseIsReclaimedAfterInterruptedWorker`, `interruptedFinalAttemptIsNotRetriedBeyondLimit`, `competingWorkersCannotExceedRetryLimit`, `accountLimitedRequestsUseBoundedEncryptedNoOpAndStillConsumeIpQuota`, `intakeDoesNotWaitForAnAccountRateLimitBucketLock`, and `workerReleasesAccountBucketBeforeWaitingForUserLock`; `PostgresPasswordResetRateLimiterIntegrationTest.workerAccountAdmissionEnforcesThresholdAcrossConcurrentTransactions`.

An earlier atomic-admission test used a one-second block and observed six admissions as the block expired during the test; its assertion was corrected to use a one-minute block, and it passed in the full run. The original two-request HTTP regression failed with a 500 before the projection fix and passed afterward.

The block-duration regression passed after correcting the calculation to use the time after the bucket lock is acquired.

All of the following passed:

- `PasswordResetHttpIntegrationTest.malformedBodiesTokensAndPasswordsAreRejectedWithoutLeakingInput`
- `PasswordResetHttpIntegrationTest.requestIsGenericAndEnqueuesEncryptedTokenWithConfiguredLifetime`
- `PasswordResetHttpIntegrationTest.requestThrottleKeepsResponseGenericAndSuppressesFurtherIssuance`
- `PasswordResetHttpIntegrationTest.expiredAndConsumedTokensCannotBeReused`
- `PasswordResetHttpIntegrationTest.concurrentConfirmationConsumesTokenExactlyOnce`
- `PasswordResetHttpIntegrationTest.resetChangesOnlyBoundAccountAndRevokesItsJwt` (includes new/old password login and another tenant's JWT)
- `PasswordResetHttpIntegrationTest.resetRejectsTokenWhenAccountOrTenantIsInactive`
- `PasswordResetHttpIntegrationTest.tenantSuspensionPermanentlyRevokesOutstandingResetToken`
- `PasswordResetHttpIntegrationTest.authenticatedPasswordChangeRevokesOutstandingResetToken`
- `AuthServiceTest.companyAccountSetupUsesActivationLifetime`, `passwordResetConsumesTokenAndInvalidatesPreviouslyIssuedTokens`, and `deactivationRevokesOutstandingResetTokenEvenAfterReactivation`
- `PostgresPasswordResetRateLimiterIntegrationTest.requestCountsSurviveRollbackOfTheCallingTransaction`, `concurrentRequestsForOneAccountDoNotLoseBucketUpdates`, and `unrelatedAccountBucketsProceedWithoutTheFormerGlobalLock`
- All six `PostgresAccountTokenOutboxIntegrationTest` cases, including encrypted payloads, transactional rollback, retries, expiry and concurrent workers.
- `ProductionCorsIntegrationTest.productionProfileUsesConfiguredEmailLinkOrigin` and `SmtpAccountTokenDeliveryTest.sendsPasswordResetFrontendLink`, `smtpFailureDoesNotLogSecrets`, and `refusesToStartWithoutRequiredStartTlsAndHostnameVerification`.

The cited CI run's OWASP Dependency-Check `runtimeClasspath` scan reported **zero vulnerabilities**; its [scan log](https://github.com/rajneesh-sys/WorkMark/actions/runs/47796752228/job/146552316466) and report artifact are available in the run. Sonatype OSS Index was disabled because credentials were unavailable, so this is not evidence of Sonatype coverage. A successful scan job alone is not a deployment approval.

## Remaining release risks

- Old binaries still expose the measured legacy timing distinction even when asynchronous intake is disabled. The latest controlled timing samples do not establish constant-time behavior, and confirmation IP limits can affect shared networks; production-like timing and load assessment, ingress controls, deployment validation and risk-owner approval are required before enabling the frontend.
- The rollback test injects a transactional failure, and lease-recovery tests simulate interrupted workers in PostgreSQL; neither is evidence from killing and restarting a worker process. Mixed-version replicas, sustained production-scale load, queue latency under SMTP/database degradation, and rollback against an actual deployment remain unverified.
- New rate-limit buckets serialize through a database advisory lock to enforce the configured bucket limit. A flood can saturate the bounded buckets or request queue and delay legitimate requests; validate capacity, monitor bucket count in PostgreSQL, and enforce upstream abuse controls. A generic throttled response does not distinguish bucket saturation.
- Application confirmation limits are IP-based and can be evaded with distributed sources or exhaust shared bucket capacity; validate trusted proxy configuration and keep deployment-level abuse controls. The chunked network test reaches local embedded Tomcat, not a live deployment or proxy.
- Mocked SMTP and link tests do not prove the configured staging/production SMTP service, mailbox, frontend route, callback sanitization, proxy/CDN log redaction or trusted-proxy settings. Exercise these with an authorized staging mailbox and verify HTTPS, TLS, delivery and observability.
- Sonatype coverage need not be restored specifically if the responsible security owner approves an alternative with equivalent coverage. The alternative must scan the resolved transitive runtime dependencies, use current vulnerability data including Maven-specific advisories, retain reviewable results, and have findings resolved or formally accepted. No such alternative or approval has been evidenced here; NVD coverage alone is not proof of equivalence.
- Identify and verify the actual deployed image or commit, then complete the staging/production checks and obtain the required security and release approvals before reconsidering the frontend restriction. Repeat automated checks for any subsequent code changes.

## Files changed in the reviewed commit

- `src/main/java/com/workmark/auth/entity/UserAccount.java`
- `src/main/java/com/workmark/auth/repository/UserAccountRepository.java`
- `src/main/java/com/workmark/auth/service/AuthService.java`
- `src/main/java/com/workmark/auth/service/PostgresPasswordResetRateLimiter.java`
- `src/test/java/com/workmark/auth/service/AuthServiceTest.java`
- `src/test/java/com/workmark/auth/service/PasswordResetHttpIntegrationTest.java`
- `src/test/java/com/workmark/auth/service/PostgresPasswordResetRateLimiterIntegrationTest.java`
- `README.md`, `docs/integration/FRONTEND_API_CONTRACT.md`, and this report.

## Subsequent worktree changes

- `.github/workflows/ci.yml`, `README.md`, `docs/integration/FRONTEND_API_CONTRACT.md`, `docs/integration/openapi.yaml`, and this report.
- `src/main/java/com/workmark/auth/entity/UserAccount.java`, `src/main/java/com/workmark/auth/repository/UserAccountRepository.java`, `src/main/java/com/workmark/auth/service/AuthService.java`.
- `src/main/java/com/workmark/auth/service/PasswordResetRateLimiter.java`, `InMemoryPasswordResetRateLimiter.java`, `PostgresPasswordResetRateLimiter.java`, and `PostgresAccountTokenOutbox.java` (the last three are in the same service directory).
- `src/main/java/com/workmark/security/SecurityConfiguration.java` and new `PasswordResetBoundaryFilter.java` in the same directory.
- New `src/main/java/com/workmark/auth/service/PasswordResetRequestQueue.java`, `src/main/java/com/workmark/auth/service/PasswordResetRequestWorker.java`, and `src/main/resources/db/migration/V16__password_reset_request_queue.sql`; settings in `src/main/resources/application.yml`.
- `src/test/java/com/workmark/auth/service/AuthServiceTest.java`, `InMemoryPasswordResetRateLimiterTest.java`, `PasswordResetHttpIntegrationTest.java`, `PostgresPasswordResetRateLimiterIntegrationTest.java`, and new `PasswordResetRequestQueueIntegrationTest.java` and `PasswordResetBoundaryHttpIntegrationTest.java` (all in the same test directory).
- `src/test/java/com/workmark/security/DevelopmentCorsIntegrationTest.java`, `ProductionCorsIntegrationTest.java`, `ProductionConfigurationStartupTest.java`, and new `PasswordResetBoundaryFilterTest.java` in the same directory.
