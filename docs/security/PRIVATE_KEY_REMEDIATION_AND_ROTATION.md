# Private-Key Remediation, Coordinated Rotation Plan, and Secret-Scanning Enforcement

**Repository:** `talent-hiring`  
**Last reviewed:** 2026-10-13  
**Status:** Production fail-fast for every bundled key and development secret is implemented and tested. Secret scanning (CI, pre-commit) is in place. **The four exposed private keys have NOT been rotated** and remain in the Git history; rotation (section 5) is required before any production deployment.

> **Update 2026-11-16 (auth-service Stage A1):** auth-service no longer uses the production-profile rule of section 7. Its keys, secrets and cookies now fail closed under every profile unless `AUTH_INSECURE_DEVELOPMENT_MODE=true`. A **fifth** committed private key was also found: Notification Service's service-token key (commit `363a15e`, contrary to "Not exposed" in section 1). See [AUTH_SERVICE_STAGE_A1_SIGNING_KEY_REMEDIATION.md](../../AUTH_SERVICE_STAGE_A1_SIGNING_KEY_REMEDIATION.md). The other services still follow section 7.

No private key material, token or secret value appears in this document. Keys are identified by a fingerprint: the first 12 hex characters of the SHA-256 of the key's base64 body.

---

## 1. Exposed Keys

Four distinct RSA-2048 private keys are committed, in eight `.pem` files:

| Key | Fingerprint | Committed files | Signs | Verified by | First commit |
|---|---|---|---|---|---|
| User access/refresh JWT key | `18a9de29a836` | `auth-service/src/main/resources/keys/private_key.pem`, plus byte-identical copies in `src/test/resources/keys/private_key.pem` of candidate, interview, job and offer services | auth-service: `auth_access` / `auth_refresh` tokens | auth, job, candidate, application, document, interview, offer (`public_key.pem`) | `2421be7` |
| Auth service-token key | `af3bc78e4f54` | `auth-service/src/main/resources/keys/auth_service_token_private_key.pem` | auth-service → notification-service (activation-link resolve) | notification-service (no bundled public key) | `47fb25e` |
| Application service-token key | `72da500048df` | `application-service/src/main/resources/keys/application_service_token_private_key.pem` | application-service → auth (provision), candidate (account contact), job (candidate job view) | auth, candidate, job (no bundled public key) | `47fb25e` |
| Offer service-token key | `f0b91e94c635` | `offer-service/src/main/resources/keys/offer_service_private_key.pem` | offer-service → application (offer outcome), notification | application, notification (no bundled public key) | `0168803` |

Not exposed: notification-service's service-token key (only in the git-ignored `local-dev/.keys/`, and generated per machine by the Docker stack), interview-service's service-token key (no bundled key on either side; `INTERVIEW_SERVICE_JWT_PRIVATE_KEY` on interview-service, `INTERVIEW_SERVICE_JWT_PUBLIC_KEY` on application-service), and every key the Docker stack generates (`docs/DOCKER.md`, section 2).

Three HMAC secrets also have publicly known development defaults in `application.yaml` (all prefixed `local-development-`): auth's candidate activation-link secret (`AUTH_CANDIDATE_ACTIVATION_LINK_SECRET`), application's public-token secret (`APPLICATION_PUBLIC_TOKEN_SECRET`) and offer's public-token secret (`OFFER_PUBLIC_TOKEN_SECRET`). With them anyone can forge the candidate links they sign.

## 2. Exposure in Git History

All four keys are in the permanent history (commits `2421be7`, `b93bc28`, `47fb25e`, `0168803`, `0f3b33f`, `787b1e8`, `e1d9256`). Anyone with clone access has them. Deleting or ignoring the files does not change that; only rotation makes them worthless (section 5). This repository contains no deployment manifests, and no hosted deployment of the Java services is known to exist; whether any external environment ever ran with these keys must be confirmed by operations (section 10).

## 3. Severity and Impact

**Critical** for any environment that trusts these keys:

- User JWT key: forge an access token for any user, tenant and permission set, accepted by all seven Java services.
- Service-token keys: call the `/internal/**` endpoints they guard (candidate account provisioning, candidate contact lookup, candidate job view, offer-outcome updates, activation-link resolution).
- Development HMAC secrets: forge candidate activation, logistics, JD-confirmation and offer-review links.

## 4. Signing and Verification Matrix

```
User JWT key (18a9de29a836)
  Signer:    auth-service            JwtConfig            AUTH_JWT_PRIVATE_KEY
  Verifiers: auth-service            JwtConfig            AUTH_JWT_PUBLIC_KEY
             job, application, document, interview, offer  JwtConfig  AUTH_JWT_PUBLIC_KEY
             candidate-service       JwtService           AUTH_JWT_PUBLIC_KEY
Auth service-token key (af3bc78e4f54)
  Signer:    auth-service            ServiceTokenKeyConfig          AUTH_SERVICE_TOKEN_PRIVATE_KEY
  Verifier:  notification-service    AuthServiceKeyConfig           AUTH_SERVICE_TOKEN_PUBLIC_KEY
Application service-token key (72da500048df)
  Signer:    application-service     ServiceTokenKeyConfig          APPLICATION_SERVICE_TOKEN_PRIVATE_KEY
  Verifiers: auth-service, candidate-service, job-service  ApplicationServiceTokenVerifier  APPLICATION_SERVICE_TOKEN_PUBLIC_KEY
Offer service-token key (f0b91e94c635)
  Signer:    offer-service           ServiceTokenKeyConfig          OFFER_SERVICE_JWT_PRIVATE_KEY
  Verifiers: application-service     OfferServiceKeyConfig          OFFER_SERVICE_JWT_PUBLIC_KEY
             notification-service    OfferServiceKeyConfig          OFFER_SERVICE_JWT_PUBLIC_KEY
Notification service-token key (not exposed)
  Signer:    notification-service    SecureLinkConfig               NOTIFICATION_SERVICE_TOKEN_PRIVATE_KEY
  Verifier:  auth-service            NotificationServiceKeyConfig   NOTIFICATION_SERVICE_JWT_PUBLIC_KEY
```

## 5. Rotation Steps (NOT yet performed)

Rotation needs the approvals in section 11 and access to the production secret store. Nothing here has been executed.

### User JWT key
1. Generate a new RSA key pair in the secret store. Never commit it.
2. Dual verification window: verifiers trust the new public key in addition to the old one. The current verifiers load one key each, so this needs either a short code change (accept a key set) or a hard cut-over.
3. Cut-over: set `AUTH_JWT_PRIVATE_KEY` / `AUTH_JWT_PUBLIC_KEY` on auth-service to the new pair and `AUTH_JWT_PUBLIC_KEY` on all six verifying services; restart.
4. Old access tokens expire within 60 minutes; refresh tokens within 7 days. Either keep the window for 7 days or invalidate all sessions (section 6).
5. Remove the old public key everywhere and verify that tokens signed with it are rejected.

### Service-token keys (auth, application, offer)
Tokens live at most 60 seconds, so no overlap is needed: deploy the new public key to every verifier first, then the new private key to the signer; confirm activation-link resolution, candidate provisioning, contact lookup and offer-outcome callbacks.

### HMAC secrets
Set the three secrets to new random values (32+ bytes) from the secret store. Changing a secret invalidates every outstanding link it signed (they fail closed); plan the timing with the business owners.

### After rotation
The committed key files remain the development defaults; they must never be configured anywhere else. Optionally replace them with freshly generated development keys so the history copies are also no longer valid in development.

## 6. Session Impact

- Access tokens (60 min): seamless with dual verification; a hard cut-over logs every user out once.
- Refresh tokens (7 days): seamless with a 7-day window.
- Service tokens (60 s): negligible when verifiers are updated before signers.

## 7. Production Fail-Fast (implemented)

A service running under a **production profile** never uses a bundled key or a development secret; startup stops with `IllegalStateException: Production mode requires <VARIABLE> to be configured. ...` naming the missing setting (never its value).

- **Production profile:** `prod` or `production`, read from Spring's `Environment` (`acceptsProfiles`), however activated: `SPRING_PROFILES_ACTIVE`, `spring.profiles.active`, profile groups, `spring.profiles.include`. No text matching: `preprod`, `nonprod` or `production-like` are not production. Each service's `config/BundledKeyPolicy` holds the rule.
- **Covered** (every place that can fall back to something bundled):
  - Signers: auth `JwtConfig` (private key) and `ServiceTokenKeyConfig`; application and offer `ServiceTokenKeyConfig`.
  - Verifiers: `JwtConfig` in auth, job, application, document, interview and offer; candidate `JwtService` (refuses any classpath key, including an explicit `classpath:` setting); application `OfferServiceKeyConfig`. That service bundles no offer public key today, so unconfigured it closes `/internal/**`; the guard covers the case of one being added.
  - HMAC secrets: `BundledSecretGuard` in auth, application and offer refuses a value starting with `local-development-` (the prefix of every development default; a test reads `application.yaml` so the two cannot drift apart).
- **Not affected**: verifiers with nothing bundled (auth `NotificationServiceKeyConfig` and `ApplicationServiceTokenVerifier`, candidate and job `ApplicationServiceTokenVerifier`, notification-service). Unconfigured, they reject every service token.
- **Development and tests** keep the bundled keys, now with a startup warning naming the variable to set.
- **Requirement for every real environment:** activate `prod` (or `production`) and set every variable in section 4. A deployment without a production profile is treated as development and would still fall back. The Docker stack is development: it mounts its own generated keys and never needs the bundled ones.
- **Tests:** `JwtConfigProductionGuardTest` (job, application, document, interview, offer), `JwtServiceProductionGuardTest` (candidate), `ProductionSigningKeyFailFastTest` (auth), `ApplicationServiceTokenFailFastTest`, `OfferServiceTokenFailFastTest`. They cover missing keys under `prod` and `production`, activation through `spring.profiles.active` (including lists), profile groups and `spring.profiles.include` with a real Spring Boot startup, non-production profiles including look-alikes, configured keys under production, and the development secrets.

## 8. Test Fixtures

The four test-resource copies of the user JWT key are the same exposed key (fingerprint `18a9de29a836`), used to mint test tokens; `InternalOfferOutcomeSecurityIntegrationTest`, `OfferOutcomeTransitionIntegrationTest` and `ProductionJwtKeyVerificationTest` in application-service read auth-service's dev key file directly. Test resources are not packaged into jars, and the Docker images contain no key at all (`docs/DOCKER.md`). New tests should generate keys at run time (as the fail-fast tests do).

## 9. Secret Scanning

### `.gitleaks.toml`
Gitleaks' default rules only, no path or regex allowlist. The previous custom `private-key` rule matched the header text alone (19 false positives in code that strips it) and a global allowlist hid every secret under `src/test/resources`; both were removed. The built-in rule needs a key body, so a real key is reported in any file, test resources included.

### `.gitleaksignore`: reviewed historical findings
A full-history scan (gitleaks v8.30.1) reports 23 findings. Each was checked against the actual file content and is listed by its exact fingerprint (`commit:file:rule:line`), which can only ever match that finding:

| Group | Findings | Verdict |
|---|---|---|
| Real private keys | 9 (the 8 `.pem` files of section 1; `auth-service/.../private_key.pem` in two commits) | **Real, not remediated**: listed so CI can run; still require rotation (section 5) |
| Code false positives | 4 (`JwtConfig` at `48464c5`; header stripping in two application-service tests; a PEM built at run time from a key generated inside a notification-service test) | No key material |
| Test literals | 10 (`jwt`, `generic-api-key` in notification and offer tests) | Placeholder JWTs (HS256, only `sub`, dummy signatures), a constant token hash, example link tokens |

Verified on 2026-10-13: the history scan with the ignore file reports 0 findings; in a scratch repository, a newly generated key committed at the same path and line as an ignored finding, and a token-shaped string, were both reported and the scan failed. New entries need the same individual review; never add paths or wildcards.

### CI (`.github/workflows/ci.yml`)
- `secret-scan`: the gitleaks CLI image pinned by digest (no `GITLEAKS_LICENSE` needed, unlike `gitleaks-action@v2` on organisation repositories) over the full history with the repository config and `.gitleaksignore`. Git's `safe.directory` is set for the mount, and the job fails if no commit was scanned: without that, git refusing the checkout made gitleaks scan nothing and exit 0.
- `test-services`: every service's full test suite (matrix), so the fail-fast tests run in CI; plus the existing gateway and frontend jobs.

### Pre-commit hook (`.githooks/pre-commit`)
Enable once per clone: `git config core.hooksPath .githooks`. With the gitleaks CLI installed it runs `gitleaks git --pre-commit --staged` with the same config and ignore file. Otherwise a built-in check blocks staged additions containing a private-key header with a key body (also inside strings with `\n` escapes) or an AWS access key ID. No path is exempt; file names with spaces are handled; secrets are never printed. The hook is a convenience, not a control: CI is the enforcement point.

### `.gitignore`
`*.pem`, `*.key`, `*.p12`, `*.jks`, etc. are ignored with no exceptions, so a new key file anywhere is never picked up by `git add`. The committed key files stay tracked (ignore rules do not apply to tracked files).

## 10. History Rewrite: Decision Pending

Rewriting history (`git filter-repo`, BFG) changes every commit hash on every branch, invalidates open pull requests and forks, and needs a coordinated force-push. It does not help with copies already cloned. Recommended order: rotate first (section 5), which makes the history copies worthless, then decide on a rewrite. Open questions:

- [ ] Was the repository ever public, mirrored or forked? Audit clone/access logs.
- [ ] Did any environment ever run with the bundled keys or the development secrets?
- [ ] Is a history rewrite required by policy once rotation is done?

## 11. Approvals Required Before Rotation

1. Security owner: key specification (RSA 2048/4096 or EC) and secret store.
2. Platform/DevOps: secret injection into the target environment, and activation of the `prod` profile there.
3. Application owner: dual-verification window or hard cut-over; link invalidation for the HMAC secrets.
4. Session invalidation sign-off.

## 12. Open Items

1. **Rotate the four exposed keys and the three development secrets** before any production deployment (sections 5, 11, 14).
2. Target production secret store: not decided.
3. Hosted deployment: none exists; production cut-over pending.
4. Legacy Python endpoints that need a legacy session remain blocked with `ENDPOINT_NOT_MIGRATED` until migrated.

Resolved on `feature/security-hardening` (code, not production operations):

- Auth cookies: `Secure` follows the Environment-based production check (`prod`/`production`, including profile groups); production refuses `AUTH_COOKIE_SECURE=false`, and `SameSite=None` requires `Secure` (`CookieService`).
- CSRF: the API Gateway applies the double-submit check to the six business services, which had none (`CsrfProtection`, gateway README "CSRF"); Auth Service keeps its own `CsrfFilter`.
- Service-to-service HTTP clients in job, candidate, interview and application now have connect/read timeouts (2s/5s, document-service read 30s), configurable per client.
- The gateway validates, returns and logs the correlation ID (gateway README "Correlation ID"); downstream logging is not done yet.

## 13. Docker Images and the Local Docker Stack

- No key in any image: each service's `.dockerignore` excludes `src/main/resources/keys/` and every `*.pem`, `*.key`, `*.p12`, `*.jks`, `.env`; each Java Dockerfile fails the build if a `.pem` reaches `target/classes`. Verified for all nine images.
- Without mounted keys a container stops at startup (the bundled keys are not in the image to fall back to).
- The local stack (`compose.yaml`, [docs/DOCKER.md](../DOCKER.md)) generates its own key pairs, HMAC secrets and database passwords per machine and mounts only each container's own files, read-only. Never use them for a shared or production environment.

## 14. Production Readiness Plan (not performed; approvals in section 11)

Nothing below has been executed. Each step needs the named approval and production access; none of it belongs in a general configuration service.

| # | Work | Owner / approval | Done when |
|---|---|---|---|
| 1 | Choose the secret store and how secrets reach each service (environment injection or mounted files; the services already accept a file path or inline PEM for every key) | Security owner, Platform | Decision recorded; no secret in repository, image, Compose file or config server |
| 2 | Generate new key pairs for the user JWT and the auth, application and offer service tokens, and new 32+ byte values for `AUTH_CANDIDATE_ACTIVATION_LINK_SECRET`, `APPLICATION_PUBLIC_TOKEN_SECRET`, `OFFER_PUBLIC_TOKEN_SECRET`, inside the secret store | Security owner | Values exist only in the store |
| 3 | Deployment manifests set `SPRING_PROFILES_ACTIVE=prod` (or `production`) for every Java service | Platform | Each service starts only with every variable of section 4 set; startup fails otherwise (section 7) |
| 4 | Rotate in the order of section 5 (verifiers before signers; user JWT with a dual-verification window or an approved hard cut-over) | Application owner, session sign-off | Section 5 verification passes; tokens signed with the old keys are rejected |
| 5 | TLS terminated at or in front of the API Gateway; the public origin is `https://`; services and PostgreSQL only on private networks | Platform | Auth cookies carry `Secure` (automatic under the production profile); `AUTH_COOKIE_SECURE` not set to false; HSTS at the TLS edge |
| 6 | `AUTH_CORS_ALLOWED_ORIGINS`, `AUTH_FRONTEND_BASE_URL`, `FRONTEND_BASE_URL` and the notification link allowlists point at the production origin; offer-review links are `https://` | Application owner | Activation and offer emails resolve to the production origin |
| 7 | Decide on a Git history rewrite after rotation (section 10) | Security owner, all repository users | Decision recorded |
| 8 | Remove `.gitleaksignore` entries only for findings that no longer exist (never to hide new ones) | Security owner | Gitleaks history scan passes with the reviewed list |

A future Config Service, if approved, may hold non-secret settings only (URLs, timeouts, feature flags). Private keys, passwords, HMAC secrets and provider credentials stay in the secret store and are never exposed through configuration endpoints.
