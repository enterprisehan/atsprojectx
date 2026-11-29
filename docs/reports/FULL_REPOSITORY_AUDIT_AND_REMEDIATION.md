# Full Repository Audit and Remediation

**Repository:** `talent-hiring` · **Branch:** `feature/set-up-Kubernetes` (HEAD `cef1628`, uncommitted changes) · **Date:** 2026-10-28
**Scope:** local development (Compose and Docker Desktop Kubernetes), PostgreSQL, authentication, gateway, Kubernetes manifests, security, tests.
No secret values appear in this report. No commits, branch switches, resets, stashes, volume or database deletions, or credential changes were made.

---

## 1. Executive summary

The `401 Invalid username or password` is **not a code defect**. Compose and Kubernetes are **two deliberately separate environments**, each with its own PostgreSQL server, data and generated passwords (`k8s/README.md`: the cluster database "starts empty"). The six users exist only in the Compose database. Logins sent to the Kubernetes stack (port-forward `18080`) hit an empty `users` table. The cluster's auth-service logged seven `LOGIN_FAILED reason=invalid_credentials` events between 10:11 and 10:14 today.

Two environment problems made this look like a database mismatch:

1. **Port collision on 15432.** Compose publishes PostgreSQL on `127.0.0.1:15432` (IPv4). A running `kubectl port-forward svc/postgres 15432:5432` could bind only `[::1]:15432` (IPv6). So `localhost:15432` reaches the Compose server or the cluster server depending on whether the client resolves `localhost` to IPv4 or IPv6.
2. **The Compose images are about two weeks older than the code.** The Compose `job_db` is at Flyway V14 and `application_db` at V11. The cluster runs V15 and V12. A plain data copy from Compose would violate the cluster's constraints (job status `PUBLISHED` vs `ACTIVE`, a renamed column).

Two high-severity defects were confirmed and fixed in code or configuration:

- **H1.** `POST /api/v1/auth/signup-onetime` (unauthenticated) had its production gate hard-wired open. Any caller could bootstrap a MANAGEMENT account for any tenant without accounts, in any environment.
- **H2.** The new local legacy-api manifest mounted `postgres-secrets`, the Secret that holds the PostgreSQL superuser password and every service's database password. The repository's own policy test failed on it.

A **controlled, repeatable data migration** (`k8s/scripts/migrate-compose-data.sh`) has been implemented. It was validated against the real servers (read-only check and staging) and end to end against a throwaway replica of the cluster. **It has not been run against the cluster**, which needs your approval (section 10).

All relevant test suites pass (section 8).

---

## 2. Current state established

| Item | Finding |
|---|---|
| Uncommitted work (before this audit) | `k8s/overlays/local/kustomization.yaml` (modified), `api-gateway-legacy-url.yaml`, `legacy-api/` (new): a local legacy Python API deployment. `backups/` (untracked, **not** Git-ignored). |
| Compose stack | Running for 8 days, all healthy. Gateway on `127.0.0.1:8090` (`.env` `GATEWAY_HTTP_PORT=8090`), PostgreSQL `127.0.0.1:15432`, Mailpit, Eureka. Images built 2026-10-14. |
| Kubernetes (`docker-desktop`) | 11 pods `1/1 Running` (9 base workloads + postgres + legacy-api), 0 restarts. Live cluster equals the committed overlay plus the uncommitted legacy-api overlay. Images: auth and gateway `f69fb59` (no later source changes in either). |
| Port-forwards found | `svc/api-gateway 18080:8080` (PID 31552), `svc/postgres 15432:5432` (PID 23344, colliding). |
| Other listeners | A **native Windows PostgreSQL** on `0.0.0.0:5432` and `[::]:5432` (PID 6876), outside this repository. It is a third server, and the `application.yaml` defaults (`localhost:5432`) point natively run services at it. |
| Intended architecture | Compose is the "working fallback environment". Kubernetes is an additional, isolated local environment with its own volumes and passwords (`k8s/README.md`, "PostgreSQL data: a separate volume, never the Compose one"). |

---

## 3. Database audit and source-of-truth decision

### Evidence (both servers PostgreSQL 16.15)

| Database | Compose rows | Cluster rows | Flyway Compose / cluster | Schema after Flyway |
|---|---|---|---|---|
| auth_db | 32 (users 6, refresh_tokens 16, role_defs 7, activation/outbox/provisioning 1 each) | 0 | 9 / 9, same checksums | identical |
| job_db | 4 (jobs, versions, requirements, recruiters) | 0 | **14 / 15** | **differs (V15 lifecycle)** |
| candidate_db | 2 | 0 | 5 / 5 | identical |
| application_db | 5 | 0 | **11 / 12** | **differs (V12 recruiter columns)** |
| document_db | 2 (+2 files, 2.1 MB, in volume `document-storage`) | 0 | 1 / 1 | identical |
| notification_db | 2 | 0 | 3 / 3 | identical |
| interview_db, offer_db | 0 | 0 | same | identical |
| legacy_db | role_defs 6 (Alembic seed) | same 6 rows | — | identical (not migrated) |

"Identical" means equal after normalising pg_dump's random `\restrict` tokens and a dump/restore round trip (section 7).

- **The data is linked across databases.** Users (auth) → candidates (candidate) → applications (application) → documents (document, plus files). Migrating `auth_db` alone would leave dangling references, so all eight Java databases and the document files move together.
- **The data is smoke-test data.** Tenants are `docker-smoke` and `docker-smoke-2`. All passwords are bcrypt. User 1 was never verified, so it would fail with "not verified" rather than "invalid".
- **Outbox rows** are all `DELIVERED`/`SENT`, so nothing re-dispatches after import.
- **Ownership and grants:** tables are owned by `<db>_user` and closed to PUBLIC on both servers. The migration loads data as `postgres` inside the server and never changes owners, grants, roles or passwords.
- **Connectivity:** the cluster's services reach PostgreSQL through the Service DNS name `postgres.talent-hiring.svc.cluster.local:5432`. No container IP addresses are used anywhere.

### Decision

- **Kubernetes stack:** its authoritative database is the cluster PostgreSQL Service. That is the current design, and it is kept. Use DBeaver on the **same** server through `kubectl port-forward --address 127.0.0.1 svc/postgres 25432:5432` (documented in `k8s/README.md`).
- **Existing development data:** the source of truth today is the **Compose database**, because it is the only place the data exists. After an approved migration, use one stack for day-to-day work. Do not write to both, because they diverge immediately.
- **Not chosen:** pointing the cluster at the Compose database or the reverse, or sharing volumes. The README rules forbid it, and it would couple the stacks' passwords and lifecycles.

### Backups

| Backup | Status |
|---|---|
| `backups/auth_db_docker_20261028.dump` | **Verified readable** (`pg_restore --list` in a network-less container), retained. auth_db only. |
| `backups/auth_db_data.sql` | Retained, not used. It is data-only and auth-only, and it triggered the circular-FK warning on `refresh_tokens` (self-reference `replaced_by_token_id`). The migration uses `--disable-triggers` with a full integrity check instead. |
| `backups/migration-20261028/` | Staged migration work directory: per-database data dumps, schemas, fingerprints, document manifest. |
| Pre-load cluster backup | Written automatically by `apply` to `<work-dir>/cluster-before/` and verified before anything is loaded. |

`backups/` is now Git-ignored. It contains password hashes, token hashes and personal data.

---

## 4. Findings by severity

| ID | Sev. | Finding | Evidence | Root cause | Fix / status | Validation |
|---|---|---|---|---|---|---|
| H1 | **High** | `signup-onetime` was open in every environment, for every tenant without accounts. | `AuthController` passed the constants `productionMode=false, enableOneTimeSignup=true`, so the service's production check could never fire. The one-time check used the caller-chosen `tenantId`. | Python's gate (`is_production and not ENABLE_ONETIME_SIGNUP`) was lost in the port. The per-tenant redesign only checked for a `one_time:<tenant>` marker. | **Fixed.** The controller passes the real production profile (`prod`/`production`, via the existing `BundledKeyPolicy`) and `auth.one-time-signup.enabled` (`AUTH_ONE_TIME_SIGNUP_ENABLED`, default `false`). The service also refuses any tenant that already has accounts (for example imported users without the marker). Development behaviour for a new tenant is unchanged. **Not deployed:** the cluster and Compose still run the old image. | `OneTimeSignupGateTest` (4), `OneTimeSignupWiringTest` (3), `AuthControllerTest.signupOneTime_shouldRefuseATenantThatAlreadyHasAccounts`. Full suite 653/653. |
| H2 | **High** | The legacy-api pod mounted `postgres-secrets` (superuser and all nine database passwords; only one item was projected, but the pod depended on the whole Secret). | `Test-SecretMatrix.ps1`: 3 failed, "references Secret 'postgres-secrets' (only legacy-api-secrets is allowed)". | The new manifest took the password from the PostgreSQL Secret instead of the consumer's own, as Compose does (`dev-secrets` gives legacy-api `secret_key` and `db_password`). | **Fixed in the manifest.** Only `legacy-api-secrets` (`secret_key`, `db_password`) with mode 0440. **Manual step before apply:** add `db_password` to the live Secret (README command, value never displayed). | SecretMatrix 154/154. Server-side dry run passes Pod Security admission. |
| H3 | **High** (operational) | Login 401 with the Compose users. | The cluster `users` table has 0 rows. auth logged `LOGIN_FAILED reason=invalid_credentials` (7× today). | Two separate environments by design. The data was only in Compose. | **Migration implemented and validated, not executed** (needs approval). Code unchanged: login is correct. | See section 7. |
| H4 | **High** (operational) | `localhost:15432` reaches two different servers. | Listeners: Docker `127.0.0.1:15432`, kubectl `[::1]:15432`. | A port-forward to a port Compose publishes, without `--address`. | **Documented:** use `127.0.0.1:25432` with `--address 127.0.0.1`. **Manual:** stop PID 23344. | — |
| M1 | Medium | The Compose stack runs stale images and an older schema. | Images created 2026-10-14. job V15 committed 2026-10-16 (`aefb620`). Flyway 14 vs 15, 11 vs 12. | The Compose images were not rebuilt. | The migration stages the data through the pending repository migrations. **Manual:** rebuild Compose (`docker compose up -d --build`) after backing up its database, because V15/V12 migrate it forward and cannot be reversed. | The schema-equality guard in `stage`. |
| M2 | Medium | `backups/` was not Git-ignored. | `git check-ignore` matched nothing. | — | **Fixed:** `/backups/` in `.gitignore`. | `git check-ignore` now matches. |
| M3 | Medium | The bootstrap verification email contains the plaintext password the user just chose. | `EmailServiceImpl.sendAccountVerification` writes "Temporary password: …". `signupOneTime` passes the request password. | Parity with Python. | **Open** (product decision): drop the password from the email. | — |
| M4 | Medium | A native PostgreSQL listens on all interfaces (`0.0.0.0:5432`, `[::]:5432`). | `Get-NetTCPConnection`. | Outside the repository. | **Open:** restrict `listen_addresses` or the firewall, or stop it if unused. Natively run services default to `localhost:5432` and would use it. | — |
| M5 | Medium | The nested `legacy-api/kustomization.yaml` broke the overlay policy (rendered alone, it has no restricted Namespace). | SecretMatrix failure 3. | The test renders every kustomization under `overlays/` as a full overlay. | **Fixed:** the three files are listed directly in the local overlay, and the nested kustomization was removed (its content folded in). | SecretMatrix 154/154. |
| M6 | Medium | legacy-api missed the hardening and settings the other workloads and Compose have. | No `automountServiceAccountToken: false` or `enableServiceLinks: false`. No `TRUSTED_PROXIES` (in development mode legacy trusts *all* private ranges). Mail and integration settings implicit. | New manifest. | **Fixed:** both flags set, `TRUSTED_PROXIES=10.244.0.0/16` (the gateway replaces `X-Forwarded-For`), `MAIL_SUPPRESS_SEND`/`MAIL_TEST_MODE=true`, integrations explicitly empty (fail closed), as in Compose. | Dry-run diff reviewed. |
| M7 | Medium | Nothing documented access to the cluster. The cluster has no mail server, so a `signup-onetime` account can never be verified there. | No port-forward docs. `auth.mail.suppress-send` on, and the link is never logged (correct). | — | **Documented** in `k8s/README.md`. Mailpit in Kubernetes stays **open** (already planned there). | — |
| L1 | Low | auth (and now legacy) trust `X-Forwarded-For` from the whole pod CIDR. | `AUTH_RATE_LIMIT_TRUSTED_PROXIES=10.244.0.0/16,127.0.0.1`. | The gateway pod IP is not fixed. | Accepted for local use. The gateway strips client headers, and a NetworkPolicy limits auth's callers to 5 workloads. Production needs a fixed proxy identity. | — |
| L2 | Low | Personal data in logs: usernames (`security.events`), recipient emails (suppressed-mail log). | Log lines. | — | Open: consider masking. | — |
| L3 | Low | Tests use Testcontainers `postgres:17-alpine`; runtime is 16.15. | `TestDatabaseIsolation`. | — | Open: pin 16 to match runtime. | — |
| L4 | Low | The legacy-api image is `:local` with `imagePullPolicy: Never`, so it cannot be traced to a commit. | Manifest. | Built from the external repository. | Open: tag with the legacy repository's commit SHA. | — |
| L5 | Low | Vite dev server `host: true` (reachable on the LAN). Its default proxy target `:8080` is not where Compose listens (8090). | `vite.config.js`, `.env`. | — | Open: set `VITE_GATEWAY_TARGET`. Consider `host: "127.0.0.1"`. | — |
| L6 | Low | The cluster PostgreSQL uses local-path with reclaim **Delete** and no scheduled backup. | `k8s/README.md`. | Local-only design (documented). | `apply` now backs up before loading. Take a `pg_dump` before any cluster reset. | — |
| L7 | Low | Development private keys were committed historically. | `docs/security/PRIVATE_KEY_REMEDIATION_AND_ROTATION.md`. | Known and documented. | No new leaks (gitleaks: full history and changed files). Never mounted in Kubernetes (policy test). | gitleaks |

### Verified correct (no change needed)

- **Login:** a single constant 401 message for unknown user or bad password, then active and verified checks, bcrypt matching, security-event logging, and the client IP resolved only through trusted proxies.
- **Gateway:** `RemoveXForwardedRequestHeadersFilter` plus `ClientAddressForwardingFilter` replace client forwarded headers. The h2c upgrade fix (`UpstreamHttpClientConfiguration`) is in the deployed image `f69fb59`. Live routes: `/api/v1/auth/me` 401 unauthenticated, `/api/v1/careers/jobs` 200 (legacy), `/actuator/health` 404 (management port only).
- **Cookies and CSRF:** `CsrfFilter` and `RateLimitFilter` cover all auth state-changing endpoints, including `signup-onetime`.
- **CORS:** with the Vite proxy (`changeOrigin: false`) and gateway-served pages, requests are same-origin.
- **Compose:** configuration valid with and without the `legacy` profile. Loopback-only publishing. Internal `data`/`discovery` networks. Per-service secret subpaths.

### Not audited in depth (honest scope)

- Refresh-token rotation and revocation internals were not traced line by line; the existing tests cover them and pass.
- The other seven Java services' code was not reviewed beyond configuration and manifests.
- The legacy Python repository (read-only reference) was not tested.
- Dependency CVE scanning (Trivy) was not run.
- File-upload handling was not reviewed.

---

## 5. Files changed

| File | Change | Reason |
|---|---|---|
| `services/auth-service/.../controller/AuthController.java` | Injects `Environment` and `auth.one-time-signup.enabled`, and passes them to `signupOneTime`. | H1 |
| `services/auth-service/.../service/AuthService.java` | One-time signup also refused when the tenant has any user. | H1 |
| `services/auth-service/.../repository/UserRepository.java` | `existsByTenantId`. | H1 |
| `services/auth-service/src/main/resources/application.yaml` | `auth.one-time-signup.enabled: ${AUTH_ONE_TIME_SIGNUP_ENABLED:false}`, documented. | H1 |
| `services/auth-service/src/test/.../service/OneTimeSignupGateTest.java` (new) | Gate unit tests. | H1 regression |
| `services/auth-service/src/test/.../controller/OneTimeSignupWiringTest.java` (new) | Controller passes profile and flag. | H1 regression |
| `services/auth-service/src/test/.../controller/AuthControllerTest.java` | Existing-tenant takeover → 409 (database-backed). | H1 regression |
| `k8s/overlays/local/legacy-api/deployment.yaml` (your new file, edited) | Own Secret only; hardening; trusted proxies; mail and integration settings. | H2, M6 |
| `k8s/overlays/local/legacy-api/kustomization.yaml` (your new file) | **Removed**; its content folded into the overlay. | M5 |
| `k8s/overlays/local/kustomization.yaml` | Lists the legacy-api files directly, adds comments, removes the UTF-8 BOM and trailing blank lines. | M5 |
| `k8s/scripts/migrate-compose-data.sh` (new) | Guarded migration: check, stage, apply, rollback. | H3, M1 |
| `k8s/README.md` | Legacy API secret, local access and port table, DBeaver, migration, bootstrap notes. | H4, M7, H2 |
| `.gitignore` | `/backups/`. | M2 |
| `reports/FULL_REPOSITORY_AUDIT_AND_REMEDIATION.md` (new) | This report. | — |

`api-gateway-legacy-url.yaml` and `legacy-api/{service,pvc}.yaml` were kept unchanged.

---

## 6. Security summary

- **Fixed:** H1 (unauthenticated MANAGEMENT bootstrap), H2 (excess secret exposure to legacy-api), M2 (hash-bearing dumps committable), M6 (legacy proxy trust and hardening).
- **Migration security:** Compose refresh tokens are **revoked** during staging (12 live sessions), so Compose sessions never become valid cluster sessions. Pass `--keep-sessions` to override. Activation tokens are copied but are bound to the Compose HMAC secret. Staging runs with `--network none`. No password or key is read or printed; both servers are reached as `postgres` over the container-local socket.
- **Secret scan:** gitleaks v8.30.1 (the CI image) found no leaks in 110 commits. A directory scan of every changed or new file was also clean.
- **No rotation needed:** no new active credential was exposed. The historical development keys are already covered by `docs/security/PRIVATE_KEY_REMEDIATION_AND_ROTATION.md`.
- **Open:** M3 (password in email), M4 (native PostgreSQL on all interfaces), L1–L5.

---

## 7. Migration design and validation

`k8s/scripts/migrate-compose-data.sh`, all eight Java databases plus document files:

1. **check** (read-only): verifies the backup dumps, row counts, Flyway versions and checksums, pending versions, the legacy_db equality and document counts.
2. **stage:** restores the Compose dumps into a throwaway container (`postgres:16.15-alpine`, same digest as the cluster, no network). It applies the repository migrations the cluster has and Compose lacks (job **V15**, application **V12**), so the data is transformed exactly as Flyway would transform it, for example job `PUBLISHED` → `ACTIVE` with a `MIGRATED` history row. It revokes refresh tokens, then proves each staged schema identical to the cluster's after a normalising round trip. It writes data-only dumps (no Flyway history), fingerprints and a document manifest.
3. **apply** (`--confirm docker-desktop`):
   - It refuses unless every cluster table and the document storage are empty and the schemas are unchanged since staging.
   - It backs up each cluster database and verifies the backup.
   - It loads each database in **one transaction**, together with a check of **every foreign key** (no orphans) and **every identity sequence** (not behind the data). Any failure rolls that database back.
   - It verifies per-table data fingerprints, copies the document files and verifies their SHA-256 checksums.
4. **rollback** (`--confirm`): `TRUNCATE … RESTART IDENTITY` on the migrated tables (Flyway history kept) and removal of the copied files.

**Validation performed:**

- `check` against both real servers: OK.
- `stage` against the real servers: OK for all 8 databases, schemas identical.
- On a **throwaway replica** of the cluster (its exact schema and Flyway history), with a GNU tar container standing in for document storage:
  - `apply`: OK. The `users` fingerprint is identical to Compose (IDs, tenants, hashes); 0 live refresh tokens; next ids 7 and 17 (above the maximum).
  - `apply` refuses without `--confirm` and refuses a non-empty target.
  - Negative tests: an injected orphan → `foreign key fk_refresh_tokens_user … 1 row(s) without a parent`; a lagging sequence → `sequence users_id_seq (at 2) is behind users.id (max 6)`. Both rolled back.
  - `rollback`: 0 rows left, 0 files left, 9 Flyway rows kept.
  - The replica containers and the self-test work directory were removed.

The real cluster was not modified.

---

## 8. Tests executed

| Check | Command | Result |
|---|---|---|
| auth-service baseline (before changes) | `./mvnw -B -q test` | Pass (exit 0) |
| auth-service affected classes | `./mvnw -B test -Dtest=OneTimeSignupGateTest,OneTimeSignupWiringTest,AuthControllerTest` | **33/33 pass** |
| auth-service full suite (after changes) | `./mvnw -B test` | **653 run, 0 failures, 0 errors, 0 skipped** |
| Frontend unit tests | `npm test` | **334/334 pass** (37 files) |
| Frontend production build | `npm run build` | **Pass** |
| Kubernetes policy | `k8s/tests/Test-SecretMatrix.ps1` | Before: **3 failed / 153 passed** → after: **154/154 pass** |
| Kubernetes manifest tests (7 scripts) | `k8s/tests/Test-*Manifests.ps1` | All pass (14+13+13+12+13+13+14 checks) |
| Kustomize render | `kubectl kustomize k8s/base`, `k8s/overlays/local` | Pass (29 resources) |
| Server-side validation | `kubectl apply -k k8s/overlays/local --dry-run=server` | Pass (restricted Pod Security admission). Nothing persisted. |
| Compose config | `docker compose config -q` (with and without `--profile legacy`) | Valid |
| Secret scan | gitleaks v8.30.1, `git` mode (full history) and `dir` mode (changed files) | No leaks |
| Migration script | `bash -n`; check, stage (real); apply, negative tests, rollback (replica) | Pass |
| Not run | Other eight Maven suites (code unchanged); legacy Python tests (external repository); Trivy; shellcheck (not installed) | — |

---

## 9. Remaining risks and blockers

1. The H1 fix is **not running anywhere** until the auth-service image is rebuilt from a commit and redeployed (the repository rule is commit-SHA tags).
2. The legacy-api manifest fix needs the `db_password` key in `legacy-api-secrets` **before** `kubectl apply`. Without it, the new pod cannot start; the old ReplicaSet keeps serving.
3. The cluster has no users until the migration is applied. There is no mail server, so a `signup-onetime` bootstrap cannot be verified there.
4. The Compose images are stale (M1). Rebuilding them migrates the Compose database forward (forward-only).
5. If the stage work directory is older than a later cluster schema change, `apply` refuses. Re-run `stage`.
6. M3, M4, L1–L7 remain open.

---

## 10. Manual actions requiring approval (in order)

1. **Stop the colliding port-forward** (PID 23344, `svc/postgres 15432:5432`) and use:
   `kubectl --context docker-desktop -n talent-hiring port-forward --address 127.0.0.1 svc/postgres 25432:5432`
   Optionally move the gateway port-forward from 18080 to 8080 (matches the cluster's `AUTH_FRONTEND_BASE_URL`).
2. **legacy-api Secret, then apply** (`k8s/README.md`, "Legacy API"):
   ```powershell
   $pw = kubectl --context docker-desktop -n talent-hiring get secret postgres-secrets -o jsonpath='{.data.legacy_db_password}'
   kubectl --context docker-desktop -n talent-hiring patch secret legacy-api-secrets --type merge -p ('{"data":{"db_password":"' + $pw + '"}}')
   Remove-Variable pw
   kubectl --context docker-desktop apply -k k8s/overlays/local
   kubectl --context docker-desktop -n talent-hiring rollout status deploy/legacy-api
   ```
3. **Migrate the data** (staged work directory `backups/migration-20261028` is ready):
   ```bash
   k8s/scripts/migrate-compose-data.sh check
   k8s/scripts/migrate-compose-data.sh apply --work-dir backups/migration-20261028 --confirm docker-desktop
   ```
   Then log in at the cluster gateway with an existing Compose account (all Compose sessions were revoked, so a fresh login is expected).
4. **Commit, build and deploy** auth-service with the H1 fix (image tagged with the commit SHA, as for `f69fb59`).
5. **Rebuild Compose** (after `docker exec talent-hiring-postgres-1 pg_dumpall -U postgres > backups/compose-before-rebuild.sql`): `docker compose up -d --build`.
6. Decide M3 (password in email) and Mailpit in Kubernetes. Restrict or stop the native PostgreSQL (M4).
7. Delete `backups/` work directories and `backups/auth_db_data.sql` once no longer needed.

---

## 11. Final local verification commands

```powershell
# Static checks
kubectl kustomize k8s/overlays/local > $null
powershell -NoProfile -File k8s/tests/Test-SecretMatrix.ps1
Get-ChildItem k8s/tests/Test-*Manifests.ps1 | ForEach-Object { powershell -NoProfile -File $_.FullName }
docker compose config -q
cd services/auth-service; ./mvnw -B test; cd ../..
cd frontend; npm test; npm run build; cd ..

# Runtime (after the manual steps)
kubectl --context docker-desktop apply -k k8s/overlays/local --dry-run=server
kubectl --context docker-desktop -n talent-hiring get pods
bash k8s/scripts/migrate-compose-data.sh check      # cluster rows should equal Compose rows after apply
curl.exe -s -o NUL -w "%{http_code}`n" http://127.0.0.1:8080/api/v1/careers/jobs   # 200
```

Login check: `POST http://localhost:8080/api/v1/auth/login` with an existing account → 200 and auth cookies. The cluster auth-service log then shows `event=LOGIN_SUCCEEDED`.

---

## 12. Rollback instructions

| Change | Rollback |
|---|---|
| Code and configuration edits | `git diff` shows every change. Revert per file with `git checkout -- <file>` (or `git restore`); delete the new test, script and report files. Nothing was committed. |
| legacy-api manifest | Revert `k8s/overlays/local/legacy-api/deployment.yaml` and `kustomization.yaml`, then `kubectl apply -k k8s/overlays/local`. The added Secret key is harmless; remove it with `kubectl patch secret legacy-api-secrets --type json -p '[{"op":"remove","path":"/data/db_password"}]'`. |
| Data migration (if applied) | `k8s/scripts/migrate-compose-data.sh rollback --work-dir backups/migration-20261028 --confirm docker-desktop`. This empties the migrated tables (also anything created after apply) and removes the copied files; Flyway history is kept. A per-database pre-load backup is in `<work-dir>/cluster-before/`. The Compose database is only read, never changed. |
| auth-service deployment (after step 4) | `kubectl -n talent-hiring rollout undo deploy/auth-service`. |
