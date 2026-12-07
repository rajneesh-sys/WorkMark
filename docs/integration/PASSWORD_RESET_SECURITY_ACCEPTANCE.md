# Password-reset security acceptance

## Decision

**Not accepted for frontend production enablement yet.** The tested changes are uncommitted, so no commit containing them has been verified. The deployment-specific checks below must also be completed. Do not merge or deploy automatically.

The tested base commit is `e947ee3b308f426285933f70b578bdfd8c91b0be`; the tested implementation is the modified working tree on top of it, not that commit alone.

## Findings and remediation

| Severity | Finding | Remediation |
|---|---|---|
| Medium | Reset issuance used the activation-token lifetime rather than `PASSWORD_RESET_TTL`; HR/manager setup used the reset lifetime. | Use the configured lifetime for each purpose. |
| Medium | Confirmation did not recheck account and tenant eligibility, and pending reset tokens could survive deactivation, suspension or a password change. | Lock the company before the account, recheck eligibility and token state, and revoke outstanding reset tokens on those transitions. |

Reset request rate-limit updates now use an independent transaction. This preserves counts when the enclosing request rolls back and avoids holding rate-limit row locks while acquiring company/account locks.

## Test evidence

On 2026-12-07, `.\gradlew.bat test --rerun-tasks --no-daemon` passed: **140 tests, 26 suites, zero failures, errors or skips**. PostgreSQL tests used Testcontainers. `.\gradlew.bat bootJar --no-daemon` also passed. The password-reset HTTP suite runs with the production profile and PostgreSQL; token delivery is mocked while the real encrypted outbox is exercised.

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

`.\gradlew.bat test dependencyCheckAnalyze --no-daemon` completed the OWASP Dependency-Check `runtimeClasspath` scan: **zero vulnerabilities reported**. The scan started before the implementation edits; dependency manifests were unchanged. The Sonatype OSS Index analyzer was disabled because credentials were unavailable, so its coverage is missing. The HTML report is `build/reports/dependency-check-report.html`.

## Remaining release risks

- The generic production response and request throttling were tested, but timing-based account enumeration and error behavior during infrastructure failures have not been ruled out.
- Confirmation has no dedicated application-level attempt limiter. The reset token contains 256 bits of secure randomness, but deployment-level request-size and rate limits should protect against resource exhaustion.
- Mocked SMTP and link tests do not prove the configured staging/production SMTP service, mailbox, frontend route, callback sanitization, proxy/CDN log redaction or trusted-proxy settings. Exercise these with an authorized staging mailbox and verify HTTPS, TLS, delivery and observability.
- Restore the missing Sonatype analyzer coverage or document an equivalent approved scan, commit the reviewed changes, then rerun the required checks against that exact commit and deployed configuration before reconsidering the frontend restriction.

## Changed files

- `src/main/java/com/workmark/auth/entity/UserAccount.java`
- `src/main/java/com/workmark/auth/repository/UserAccountRepository.java`
- `src/main/java/com/workmark/auth/service/AuthService.java`
- `src/main/java/com/workmark/auth/service/PostgresPasswordResetRateLimiter.java`
- `src/test/java/com/workmark/auth/service/AuthServiceTest.java`
- `src/test/java/com/workmark/auth/service/PasswordResetHttpIntegrationTest.java`
- `src/test/java/com/workmark/auth/service/PostgresPasswordResetRateLimiterIntegrationTest.java`
- `README.md`, `docs/integration/FRONTEND_API_CONTRACT.md`, and this report.
