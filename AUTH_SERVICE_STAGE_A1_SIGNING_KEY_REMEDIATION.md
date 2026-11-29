# Auth Service: Stage A1 Signing-Key Remediation

**Repository:** `talent-hiring` · **Service:** `services/auth-service` · **Date:** 2026-11-16 · **Mode:** controlled implementation (nothing committed, pushed, staged or migrated)

This document contains no key material, token or secret value. Keys are identified by their **fingerprint**: the lowercase hex SHA-256 of the DER SubjectPublicKeyInfo. To reproduce one: `openssl pkey -in <private.pem> -pubout -outform DER | sha256sum` (or `-pubin` for a public key).

---

## 1. Verdict

| Scope | Status | Why |
|---|---|---|
| **Stage A1 code change** (merge after review) | **GO** | All ten requirements are implemented in auth-service. 750/750 tests pass. The packaged jar contains no key material. No API contract changed. |
| **Production deployment of auth-service** | **NO-GO** | The five committed private keys (section 2) have **not been rotated**. That is an operational step this stage may not perform. Two out-of-scope residuals also remain: **R2** (one-time signup is open under non-`prod` profiles) and **R3** (downstream verifiers still trust profile names). |

---

## 2. Findings (requirements 1 and 2)

### 2.1 Committed private keys

There are **five** RSA private keys in Git history. The repository's earlier inventory (`docs/security/PRIVATE_KEY_REMEDIATION_AND_ROTATION.md`) listed four and stated that the Notification key was not exposed. That statement is wrong.

| # | Key | Fingerprint (SHA-256 SPKI) | Size | Tracked path(s) today | First commit(s) | Used by auth-service as |
|---|---|---|---|---|---|---|
| K1 | User access/refresh JWT | `94d29b9d001e99508465b4322cee3b83d1aa7b0379fe557656cc1153977a5e3e` | 4096 | `auth-service/src/main/resources/keys/private_key.pem`; byte-identical copies in `src/test/resources/keys/private_key.pem` of candidate, interview, job and offer services | `2421be7`, `b93bc28` (2026-09-23); copies `787b1e8`, `e1d9256`, `0f3b33f`, `0168803` | signer and verifier (`AUTH_JWT_*`) |
| K2 | Auth service-token | `580812aefb0a3020d7a0f1db01cd105196c7ff0f2ebfd83ede47de13fe6c3368` | 2048 | `auth-service/src/main/resources/keys/auth_service_token_private_key.pem` | `47fb25e` (2026-10-08) | signer (`AUTH_SERVICE_TOKEN_PRIVATE_KEY`) |
| K3 | Application service-token | `49d92b89ce684c34832326d8f7533d709c47ca35402b9519f8ebbeb5c0859bc3` | 2048 | `application-service/src/main/resources/keys/application_service_token_private_key.pem` | `47fb25e` | inbound verifier (`APPLICATION_SERVICE_TOKEN_PUBLIC_KEY`) |
| K4 | Offer service-token | `62afc24b75fb6fb0518aaf68a33b2ba96a7b01afb668eb980996e18816700e25` | 2048 | `offer-service/src/main/resources/keys/offer_service_private_key.pem` (plus a test copy of K1) | `0168803` (2026-10-06) | not used by auth |
| K5 | **Notification service-token (new finding)** | `503a437e952b3aeb3b755f5ff9846529cf3026f8f625d6b65bfa52ffd1a1ef83` | 2048 | `notification-service/src/main/resources/keys/notification_service_token_private_key.pem` | `363a15e` (2026-10-13) | inbound verifier (`NOTIFICATION_SERVICE_JWT_PUBLIC_KEY`) |

Every historical blob of K1 has the same fingerprint, so the key was never rotated in history. All five entries are already listed in `.gitleaksignore`, so CI passes, but the keys are still exposed. Local-dev's per-machine Notification key (`local-dev/.keys/`, git-ignored) is a different key.

**History exposure:**
- Remote: `github.com/enterprisehan/talenthiring-java`.
- 168 commits; 74 local and remote branches contain `2421be7`.
- Anyone who has cloned or forked the repository has K1–K5. Only rotation makes them worthless (section 8).

### 2.2 Development secret

`AUTH_CANDIDATE_ACTIVATION_LINK_SECRET` defaults to a committed `local-development-...` value. With it, anyone can forge candidate activation links.

### 2.3 Weaknesses in auth-service before this stage

| # | Weakness | Consequence |
|---|---|---|
| W1 | Every guard asked only "is a `prod`/`production` profile active?" | A deployment under any other profile (`staging`, `k8s`, `eu-live`, or none) with a missing key **silently signed tokens with K1/K2** and used the development HMAC secret. **The repository's own k8s manifests set no profile.** |
| W2 | Auth cookies were `Secure` only under `prod`/`production` | Any other profile shipped session cookies without `Secure`. |
| W3 | `keys/*.pem` was packaged into the jar by `mvn package` | Only the Docker build excluded them. Any other build of the jar carried the private keys. |
| W4 | No validation of configured keys | An explicitly configured copy of K1 was accepted under `prod`. A mismatched public/private pair started fine and failed every login. Weak (1024-bit) keys were accepted. Bad values could be echoed in error messages. |
| W5 | No rotation support | Tokens carried no key id, and verification accepted exactly one key. Rotating K1 meant either logging everyone out (refresh tokens last 30 days) or no rotation at all. |

---

## 3. What changed

### 3.1 Policy: fail closed, no profile-name inference (requirements 4, 5, 6)

There is one explicit switch: **`AUTH_INSECURE_DEVELOPMENT_MODE`** (`auth.insecure-development-mode`), which defaults to `false` in `application.yaml`.

| Configuration | Before | After |
|---|---|---|
| No key, any profile except `prod`/`production` | committed dev key, with a WARN | **startup fails**, naming the variable to set |
| No key, `prod` / `production` | startup fails | startup fails |
| Committed key K1–K5 configured explicitly, any profile | accepted | **startup fails** (fingerprint denylist) |
| Development HMAC secret, any profile except `prod`/`production` | accepted | **startup fails** |
| `AUTH_INSECURE_DEVELOPMENT_MODE=true`, no prod profile | (n/a) | development keys and secret accepted, each logged at WARN |
| `AUTH_INSECURE_DEVELOPMENT_MODE=true` with `prod`/`production` (including via profile groups) | (n/a) | **startup fails** (contradictory configuration) |
| `AUTH_INSECURE_DEVELOPMENT_MODE=yes`, `1`, `on`, … | (n/a) | **startup fails** (must be exactly `true` or `false`) |
| Plain construction outside Spring (null Environment) | treated as development | treated as **not** development |

Profiles are still read, but only to *refuse*. They can never grant development credentials.

### 3.2 Key validation: `KeyMaterial` (requirements 4, 6)

Every key auth-service loads is checked at startup: JWT private and public, previous JWT public keys, its own service-token key, and the inbound Notification and Application public keys.

- The value must be inline PEM or a path to a readable, non-empty file.
- Private keys must be unencrypted PKCS#8 and public keys must be X.509 SPKI. A swapped kind, PKCS#1, encrypted or non-RSA key is refused with an actionable message.
- RSA keys must be **at least 2048 bits**.
- The **K1–K5 fingerprint denylist** applies unless development mode is on.
- The JWT **public key must match the private key** (checked with a sign/verify probe).
- If only `AUTH_JWT_PRIVATE_KEY` is set, the public key is **derived** from it. A real private key can therefore never be paired with the committed public key.
- Error messages name the setting and **never echo the value**. Tests check this for a pasted key body.

### 3.3 Keys removed from deployable artifacts (requirement 3)

- `pom.xml` excludes `keys/**` from the main resources and adds those files to the **test classpath only**.
- `PackagedKeyExclusionTest` fails the build if any `.pem`, `.key`, `.p12`, `.pfx`, `.jks` or `.der` file, or any `PRIVATE KEY-----` text, reaches `target/classes`.
- The existing Dockerfile check and `.dockerignore` are unchanged and still apply.
- The files themselves stay at their current path, deliberately. An application-service test and the local-dev scripts reference that path, and moving tracked keys would have required staging changes in the index. See R4.

### 3.4 Cookies (requirement 7)

- `Secure` is **on by default under every profile**. It is off by default only in explicit development mode.
- `AUTH_COOKIE_SECURE=false` is refused at startup outside development mode.
- `SameSite` must be `Strict`, `Lax` or `None`, and `None` requires `Secure` (unchanged).
- `HttpOnly` stays on for the access and refresh cookies. The CSRF cookie stays readable by design (unchanged).
- Tests assert all of these attributes, including for unknown profiles and when cookies are cleared.

### 3.5 Rotation readiness (requirement 8)

- **Access, refresh and verification tokens** now carry a `kid` header, `rsa-` followed by the first 16 hex characters of the key fingerprint. Verifiers can compute it, so no extra configuration is needed.
- **`AUTH_JWT_PREVIOUS_PUBLIC_KEYS`** (comma-separated inline PEMs or file paths, each one validated) keeps tokens from a retired key verifiable during a rotation window.
- Verification selects the key by `kid`. An unknown `kid` is rejected. A `kid` cannot redirect verification to another key, because the signature is checked against the named key.
- Tokens issued before this change have no `kid`. They are tried against the current key, then the previous keys, so the first rotation does not log anyone out.
- The **signature algorithm is unchanged** (still chosen from the key size), so the six downstream verifiers need no change for this stage.
- The service-token key already sent `AUTH_SERVICE_TOKEN_KEY_ID`, and those tokens live 60 s, so its rotation needs no overlap window (section 8).

### 3.6 API contract (requirement 10)

Unchanged:
- endpoints, request and response bodies, status codes and error codes
- cookie names, paths and lifetimes
- claims, and the token signature algorithm

The only addition on the wire is the `kid` JWS header. RFC 7515 allows it, and verifiers configured with a fixed key ignore it.

### 3.7 Changed files

All under `services/auth-service/` unless noted. None are staged.

| File | Change |
|---|---|
| `config/BundledKeyPolicy.java` | Rewritten: explicit development-mode opt-in, strict parsing, a production profile can only refuse. `isProduction()` kept only for the out-of-scope signup gate. |
| `config/KeyMaterial.java` **(new)** | PEM resolution, validation, fingerprints, K1–K5 denylist, pair check, no value echo |
| `config/JwtKeyRing.java` **(new)** | Signing key and verification keys by `kid` |
| `config/JwtConfig.java` | Fail closed, validated keys, public key derived when omitted, `jwtKeyRing` bean with previous keys. Removed the implicit-development no-argument constructor. |
| `config/ServiceTokenKeyConfig.java` | Fail closed, validated, denylisted. Removed the null-Environment overload. |
| `config/NotificationServiceKeyConfig.java` | Inbound key validated and denylisted; the Environment is injected |
| `config/BundledSecretGuard.java` | Development secret refused unless development mode is on |
| `core/CookieService.java` | `Secure` by default; `false` only in development mode |
| `security/JwtService.java` | `kid` header; verification through the key ring, with a fallback for tokens without `kid` |
| `security/ApplicationServiceTokenVerifier.java` | Inbound key validated and denylisted; Spring constructor takes the Environment |
| `pom.xml` | `keys/**` excluded from the jar, added to test resources |
| `src/main/resources/application.yaml` | `auth.insecure-development-mode` (default `false`), `auth.jwt.previous-public-keys`, comments updated |
| `src/main/resources/keys/README.md` | Rewritten for the new rules (excluded from the jar) |
| `src/test/resources/application-test.yaml` | Test profile enables development mode |
| `test/.../config/SigningKeyFailClosedTest.java` **(new)** | Replaces the deleted `ProductionSigningKeyFailFastTest.java` |
| `test/.../security/JwtKeyRotationTest.java` **(new)** | Rotation behaviour |
| `test/.../config/PackagedKeyExclusionTest.java` **(new)** | Artifact exclusion |
| `test/.../core/CookieServiceSecurityTest.java`, `test/.../security/JwtServiceTest.java` | Expectations updated from profile-based to development-mode-based |
| `local-dev/scripts/run-auth-service.ps1` (repo root) | Native run opts in explicitly: sets `AUTH_INSECURE_DEVELOPMENT_MODE=true` and points the three key settings at the dev files, unless `auth.env` already sets them |
| `docs/security/PRIVATE_KEY_REMEDIATION_AND_ROTATION.md` (repo root) | Two-line pointer to this document and the K5 correction |

---

## 4. Security impact

- **Closed: W1 and W2.** A deployment under any profile name now needs real keys, a real secret and Secure cookies, or it does not start. This includes the repository's own k8s manifests, which set no profile but do supply every key. The only way to get development behaviour is a deliberate, visible, logged opt-in, which is refused together with a production profile.
- **Closed: W3.** No build of the jar contains key material, and the build fails if that regresses.
- **Closed: W4.** Copies of K1–K5, weak or non-RSA keys, swapped key kinds and mismatched pairs are all refused at startup, so a misconfiguration fails at deploy time instead of at the first login.
- **Reduced: W5.** The user JWT key can be rotated in auth-service without logging users out (section 8). Downstream services still load a single key (R3).
- **Not changed:** the keys are still compromised. This stage prevents their *use*; only rotation removes the exposure (section 8).

---

## 5. Test evidence

| Run | Result |
|---|---|
| Baseline: clean `git archive HEAD` copy of auth-service, `mvnw test` | 679 tests. The only 2 failures (`AttendeeOptionsResponseContractTest`) came from the isolated copy lacking the sibling `interview-service` contract file, an artifact of the copy. |
| **After:** `mvnw clean package` in the working tree | **750 tests, 0 failures, 0 errors, 0 skipped. BUILD SUCCESS.** |
| Jar inspection: `unzip -l target/auth-service-0.0.1-SNAPSHOT.jar` | **0** `.pem` or `keys/` entries; **0** occurrences of `PRIVATE KEY-----` in `BOOT-INF/classes` |

New and updated suites (all passing):

| Suite | Cases | Covers |
|---|---|---|
| `SigningKeyFailClosedTest` | 66 | **Missing keys** under none, `default`, `dev`, `test`, `staging`, `k8s`, `eu-live`, `preprod`, `nonprod`, `prod`, `production` and multi-profile; a real Spring Boot startup under a custom profile fails. **Unknown profiles** and production from a profile group combined with development mode (real startup) fail. **Invalid keys:** bad base64, non-key DER, public/private swapped, PKCS#1, encrypted, EC, RSA-1024, missing, empty or directory path, pasted body not echoed. **Insecure fallbacks:** K1/K2 configured explicitly under four profiles; K3/K4/K5 read from sibling services and refused; the inbound verifiers refuse committed keys; the development secret is refused under five profiles; the development-mode flag accepts only `true`/`false` and defaults to `false`. **Positive cases:** fresh keys under every profile, the public key derived, a mismatched pair refused. |
| `JwtKeyRotationTest` | 8 | `kid` on all token types; algorithm unchanged (RS256 for 2048-bit, same as before for 4096-bit); previous key accepted only while configured; expiry preserved; unknown `kid` rejected; `kid` cannot redirect verification; tokens without `kid` from current and previous keys; previous keys loaded and validated from configuration |
| `PackagedKeyExclusionTest` | 2 | No key material in `target/classes`; dev keys only under `test-classes` |
| `CookieServiceSecurityTest` | 23 | Secure under every non-development profile; development mode is the only insecure path; `false` refused outside it; SameSite and HttpOnly asserted |
| `JwtServiceTest`, `ApplicationServiceTokenVerifierTest` | 13 + 10 | Unchanged behaviour |

**Not executed in this stage:**
- Docker image build
- Compose and k8s stacks
- an end-to-end native run of `run-auth-service.ps1` (parsed only)
- a gitleaks scan

No files containing key material were added or moved, so no new secret-scan findings are expected.

---

## 6. Operational changes for deployers

1. **Every non-local environment** must set `AUTH_JWT_PRIVATE_KEY` (and optionally `AUTH_JWT_PUBLIC_KEY`), `AUTH_SERVICE_TOKEN_PRIVATE_KEY` and `AUTH_CANDIDATE_ACTIVATION_LINK_SECRET`, all from the secret store. The repository's Compose and k8s stacks already do this.
2. **Never set `AUTH_INSECURE_DEVELOPMENT_MODE`** outside a developer machine. Add a deployment-policy or CI check that rejects it in manifests (see R6).
3. **Do not set `AUTH_COOKIE_SECURE=false`** anywhere except development mode; startup now refuses it.
4. **Local stacks over plain http:**
   - Chromium and Firefox accept Secure cookies from `http://localhost`, so Compose and k8s local work unchanged.
   - If you browse them from another host or with Safari, set `AUTH_INSECURE_DEVELOPMENT_MODE=true` for that local stack only.
5. **Native local run:** use `local-dev/scripts/run-auth-service.ps1`. Running from the IDE now needs the same variables; startup prints exactly which ones are missing.

---

## 7. Residual risks

| # | Risk | Severity | Owner / next step |
|---|---|---|---|
| R1 | **K1–K5 and the development HMAC secret are still valid wherever any environment trusts them.** They remain in Git history on GitHub. | Critical until rotated | Security and platform: rotate (section 8), then decide on a history rewrite (section 9) |
| R2 | **One-time signup is still gated by profile name** (`AuthController` → `AuthService.signupOneTime`). Under any profile other than `prod`/`production`, including the k8s manifests, an unauthenticated caller can create a new tenant's first MANAGEMENT account, whatever `AUTH_ONE_TIME_SIGNUP_ENABLED` says. Left as is because the stage forbids changing authorization behaviour. | High | Stage A2: base it on `!developmentModeEnabled`, or require `AUTH_ONE_TIME_SIGNUP_ENABLED=true` everywhere |
| R3 | **Downstream services keep the old profile-name policy.** Job, candidate, application, document, interview and offer verify with a bundled copy of K1's public key whenever `AUTH_JWT_PUBLIC_KEY` is unset and no `prod` profile is active, so they accept tokens forged with K1. This applies to any jar built outside the Docker image build, which strips the keys. They also load a single verification key (no `kid` support). Notification, application and offer have the same issue for K2–K5. | High | Stage A2 per service: port `BundledKeyPolicy` and `KeyMaterial`; add key-set verification |
| R4 | The dev keypair still lives under `src/main/resources/keys/`. It is excluded only by the pom. A build that ignores the pom's resource configuration (for example a hand-made IDE artifact) could package it. The fail-closed policy and the denylist still refuse it at runtime. | Low | Move the keys to a non-`src/main` directory with a coordinated update to application-service's test and the local-dev env files |
| R5 | Inbound service-token verifiers (Notification, Application) hold one key each. Rotating K3 or K5 relies on the verifier-first ordering with 60 s tokens. | Low | Acceptable; same as the existing runbook |
| R6 | `AUTH_INSECURE_DEVELOPMENT_MODE` is a single switch. If it is set in a non-production, non-`prod`-profile environment, every development fallback opens, each logged at WARN. | Medium | Add a CI or admission policy that rejects the variable outside `local-dev/` and the test profile |
| R7 | A **K5-signed token** would pass auth's `/internal/**` activation-link resolver in any environment that configures K5's public key. That is now refused at startup, unless development mode is on. | Mitigated | Rotate K5 (Notification owner) |

---

## 8. Rotation runbook (enabled by this stage, **not performed**)

Prerequisite: this change is deployed. From then on, every newly issued token carries a `kid`.

**User JWT key (K1, or any future key):**
1. Generate a new RSA key pair (2048 bits or more) in the secret store. Never commit it.
2. Downstream verifiers trust the new public key. Until R3 is fixed, they hold one key, so this is a coordinated switch.
3. On auth-service:
   - set `AUTH_JWT_PRIVATE_KEY` to the new key
   - set `AUTH_JWT_PUBLIC_KEY` to the new public key, or leave it unset (derived)
   - set `AUTH_JWT_PREVIOUS_PUBLIC_KEYS` to the old public key, then restart.

   Startup logs `signing kid=… verification kids=[new, old]`.
4. Keep the old key for at least the refresh-token lifetime (`AUTH_REFRESH_TOKEN_EXPIRATION_DAYS`, 30 days by default). The alternative is to invalidate sessions and accept a single forced re-login.
5. Remove `AUTH_JWT_PREVIOUS_PUBLIC_KEYS`. Check that a token signed with the old key gets `TOKEN_INVALID`.

Exception: K1 itself is now denylisted. As long as no real environment ever used K1, there is nothing to put in `AUTH_JWT_PREVIOUS_PUBLIC_KEYS`, so simply configure new keys. If an environment did run on K1, rotate with a forced re-login; never add K1 as a previous key.

**Auth service-token key (K2):**
1. Give Notification Service the new public key (`AUTH_SERVICE_TOKEN_PUBLIC_KEY`).
2. Set `AUTH_SERVICE_TOKEN_PRIVATE_KEY` and a new `AUTH_SERVICE_TOKEN_KEY_ID` on auth-service.

Tokens live 60 s, so no overlap is needed.

**Inbound keys (K3, K5):**
1. Set the new public key on auth-service (`APPLICATION_SERVICE_TOKEN_PUBLIC_KEY`, `NOTIFICATION_SERVICE_JWT_PUBLIC_KEY`).
2. Then set the new private key on the signer.

**`AUTH_CANDIDATE_ACTIVATION_LINK_SECRET`:** set a new random value of 32 bytes or more. Every unsent activation link becomes invalid (it fails closed). Schedule this with the business owner.

---

## 9. Git history cleanup (separate, decision required, **not performed**)

This section is kept apart on purpose. Nothing here was executed, and the Git index and history were not touched.

**Rewriting history does not fix the exposure.** The five keys have been on GitHub since 2026-09-23 / 2026-10-13. Any clone, fork, CI cache or mirror already has them. Rotation (section 8) is the fix. A rewrite only reduces future accidental reuse and scanner noise.

If the security owner still requires a rewrite after rotation:
1. **Freeze:** announce it, merge or close open PRs, and get every collaborator to push their work. 74 branches contain `2421be7`.
2. **Mirror backup:** `git clone --mirror`. Store the backup under restricted access, because it contains the keys.
3. **Rewrite** with `git filter-repo` on a fresh mirror, removing every path listed in section 2.1 across all refs:
   ```
   git filter-repo --invert-paths \
     --path services/auth-service/src/main/resources/keys/private_key.pem \
     --path services/auth-service/src/main/resources/keys/auth_service_token_private_key.pem \
     --path services/application-service/src/main/resources/keys/application_service_token_private_key.pem \
     --path services/offer-service/src/main/resources/keys/offer_service_private_key.pem \
     --path services/notification-service/src/main/resources/keys/notification_service_token_private_key.pem \
     --path services/candidate-service/src/test/resources/keys/private_key.pem \
     --path services/job-service/src/test/resources/keys/private_key.pem \
     --path services/interview-service/src/test/resources/keys/private_key.pem \
     --path services/offer-service/src/test/resources/keys/private_key.pem
   ```
   The tests and local runs need replacement development keys first: either keys generated at test time, as the new tests do, or freshly generated committed development keys at a non-`src/main` path.
4. **Verify:** run a full-history gitleaks scan with the ignore entries for these paths removed, expecting 0 findings. Also run `git log --all -- <path>` for each path, expecting no output.
5. **Force-push** all branches and tags. Ask GitHub support to purge cached views and PR refs (`refs/pull/*` cannot be rewritten by the repository owner).
6. **Every collaborator re-clones.** Old clones must not be pushed back.
7. **Update** `.gitleaksignore` (remove the entries that no longer exist), `KeyMaterial.EXPOSED_KEYS` (keep it: the keys stay compromised), and the docs.

Open questions for the security owner:
- Was the repository ever public, forked or mirrored?
- Did any shared environment ever run on K1–K5 or on the development secret?
- Does policy require a rewrite once rotation is done?

---

## 10. Compliance with stage restrictions

- **Authorization and session behaviour:** not modified. Login, refresh, revocation, CSRF, permissions and the one-time-signup gate are unchanged; R2 is reported, not fixed.
- **Migrations:** none run or added.
- **Git:** no commit or push. The index is untouched: the user's 22 staged job-service files are unchanged, and nothing was staged. The only deletion (`ProductionSigningKeyFailFastTest.java`) is a working-tree deletion.
- **Git history cleanup:** documented separately (section 9), not performed.
