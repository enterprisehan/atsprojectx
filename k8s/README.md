# Talent Hiring on Kubernetes (Local Development Setup)

Kubernetes manifests for Talent Hiring, managed with
[Kustomize](https://kubectl.docs.kubernetes.io/references/kustomize/) (built
into `kubectl`; no Helm, no other tool).

> **IMPORTANT: LOCAL DEVELOPMENT ONLY — NOT PRODUCTION-READY**  
> This directory defines and configures a strictly verified **local development deployment**
> running on Docker Desktop Kubernetes (Windows) at HEAD `726ee4c669bbab5084edc54fd6c763b633392471`.
> It is **not** production-ready infrastructure: it uses local single-node storage (`rancher.io/local-path`),
> a single-replica PostgreSQL server without automated backups or replication, internal `ClusterIP`
> services with no public edge Ingress/TLS termination, and local-only development secret generation.
> Production deployment requirements are audited in [`docs/deployment/KUBERNETES_PRODUCTION_READINESS.md`](../docs/deployment/KUBERNETES_PRODUCTION_READINESS.md).

## Status

| | |
|---|---|
| Docker Compose (`compose.yaml`) | **Unchanged, and the working fallback environment.** Everything here is additional; nothing in this directory reads, changes or replaces the Compose stack, its containers or its volumes. Compose stays the fallback at every step. |
| Kubernetes cluster | **Deployed and verified live (local `docker-desktop`).** Docker Desktop's Kubernetes runs on the development machine (kubectl context `docker-desktop`, kind mode: nodes `desktop-control-plane` and `desktop-worker`, Kubernetes v1.36.1, both Ready). The `talent-hiring` namespace is active, Pod Security Admission strictly enforces the `restricted` profile, and all 10 workloads (`postgres`, `api-gateway`, and 8 Java microservices) are `1/1 Ready` with `0` restarts. |
| Deployment target | **Local development cluster (`docker-desktop`) only.** Pinned commit tags (e.g., `f69fb59...` for `auth-service` and `api-gateway`) are reconciled with the active cluster state at commit `726ee4c`. The base manifests assume no cloud provider, managed service, storage class, ingress controller, or registry host. |

### Components

| Component | Implemented | Validated offline | Runtime-tested in Kubernetes |
|---|---|---|---|
| Namespace (Pod Security restricted) | yes | yes | yes (`talent-hiring` active, `enforce: restricted`) |
| PostgreSQL (`base/postgres/`) | yes | yes | yes (`1/1 Ready`, 9 databases initialized) |
| Secrets (`scripts/New-LocalSecrets.ps1`) | yes | yes (`Test-SecretMatrix.ps1`) | yes (per-consumer Secrets applied and verified) |
| Auth Service (`base/auth-service/`) | yes | yes | yes (`1/1 Ready`, revision 4 image `f69fb59...`) |
| Ingress Policy (`auth-service-ingress`) | yes | yes | yes (enforced via `kindnet` nftables; 5 callers HTTP 200, unauthorized blocked) |
| Notification Service (`base/notification-service/`) | yes | yes | yes (`1/1 Ready`) |
| Document Service (`base/document-service/`) | yes | yes | yes (`1/1 Ready`) |
| Job Service (`base/job-service/`) | yes | yes | yes (`1/1 Ready`) |
| Application Service (`base/application-service/`) | yes | yes | yes (`1/1 Ready`) |
| Candidate Service (`base/candidate-service/`) | yes | yes | yes (`1/1 Ready`) |
| Interview Service (`base/interview-service/`) | yes | yes | yes (`1/1 Ready`) |
| Offer Service (`base/offer-service/`) | yes | yes | yes (`1/1 Ready`) |
| API Gateway (`base/api-gateway/`) | yes | yes | yes (`1/1 Ready`, revision 4 image `f69fb59...`) |
| ClamAV scanner (`base/clamav/`) | yes | yes (`Test-ClamAvManifests.ps1`, server-side dry run accepted by Pod Security `restricted`) | no (image verified in Docker only; not deployed) |
| Mailpit | no | no | no (local uses `NOTIFICATION_PROVIDER=logging`) |

"Validated offline" means: both Kustomize renders succeed and
`tests/Test-SecretMatrix.ps1` passes (208 checks).
"Runtime-tested in Kubernetes" means: workloads run `1/1 Ready` in local Docker Desktop Kubernetes.

## Layout

```
k8s/
  README.md                     this file
  base/                         shared by every environment
    kustomization.yaml          namespace talent-hiring, common labels, component list
    namespace.yaml              the namespace, Pod Security "restricted"
    auth-service/               Auth Service (see below)
      kustomization.yaml        component list
      deployment.yaml           Deployment: non-root 10001, restricted security context
      service.yaml              "auth-service" (ClusterIP 8081, internal clients)
    document-service/           Document Service (see below)
      kustomization.yaml        component list
      deployment.yaml           Deployment: non-root 10001, restricted security context
      service.yaml              "document-service" (ClusterIP 8085, internal clients)
      pvc.yaml                  claim "document-storage-pvc" (size from the overlay)
    clamav/                     ClamAV malware scanner for document-service (see below)
      kustomization.yaml        component list
      deployment.yaml           clamd + freshclam sidecar + signature init; non-root 100:101
      service.yaml              "clamav" (ClusterIP 3310, document-service only)
      pvc.yaml                  claim "clamav-signatures-pvc" (size from the overlay)
      networkpolicy.yaml        ingress: document-service only; egress: DNS + public HTTPS
    job-service/                Job Service (see below)
      kustomization.yaml        component list
      deployment.yaml           Deployment: non-root 10001, restricted security context
      service.yaml              "job-service" (ClusterIP 8082, internal clients)
    application-service/        Application Service (see below)
      kustomization.yaml        component list
      deployment.yaml           Deployment: non-root 10001, restricted security context
      service.yaml              "application-service" (ClusterIP 8084, internal clients)
    candidate-service/          Candidate Service (see below)
      kustomization.yaml        component list
      deployment.yaml           Deployment: non-root 10001, restricted security context
      service.yaml              "candidate-service" (ClusterIP 8083, internal clients)
    interview-service/          Interview Service (see below)
      kustomization.yaml        component list
      deployment.yaml           Deployment: non-root 10001, restricted security context
      service.yaml              "interview-service" (ClusterIP 8086, internal clients)
    offer-service/              Offer Service (see below)
      kustomization.yaml        component list
      deployment.yaml           Deployment: non-root 10001, restricted security context
      service.yaml              "offer-service" (ClusterIP 8087, internal clients)
    notification-service/       Notification Service (see below)
      kustomization.yaml        component list
      deployment.yaml           Deployment: non-root 10001, restricted security context
      service.yaml              "notification-service" (ClusterIP 8089, internal clients)
    api-gateway/                API Gateway & Frontend Hosting (see below)
      kustomization.yaml        component list
      deployment.yaml           Deployment: non-root 10001, restricted security context
      service.yaml              "api-gateway" (ClusterIP 8080 traffic, 8091 management)
    postgres/                   PostgreSQL (see below)
      kustomization.yaml        component list, init-script ConfigMap generator
      statefulset.yaml          the server: one replica, restricted security context
      service.yaml              "postgres" (ClusterIP, for clients), "postgres-headless"
      pvc.yaml                  claim "postgres-k8s-data" (size from the overlay)
      initdb/
        10-create-service-databases.sh   byte-identical copy of the Compose init script
  overlays/
    local/                      a developer's own cluster (Docker Desktop on Windows)
      kustomization.yaml
      auth-service-sizing.yaml  Auth Service CPU/memory requests and limits
      document-service-sizing.yaml  Document Service CPU/memory and the 5Gi claim
      job-service-sizing.yaml   Job Service CPU/memory requests and limits
      application-service-sizing.yaml Application Service CPU/memory requests and limits
      candidate-service-sizing.yaml Candidate Service CPU/memory requests and limits
      interview-service-sizing.yaml Interview Service CPU/memory requests and limits
      offer-service-sizing.yaml Offer Service CPU/memory requests and limits
      notification-service-sizing.yaml  Notification Service CPU/memory requests and limits
      api-gateway-sizing.yaml   API Gateway CPU/memory requests and limits
      postgres-sizing.yaml      PostgreSQL CPU/memory and the 5Gi claim
      api-gateway-legacy-url.yaml  the gateway's legacy route -> legacy-api Service
      legacy-api/               legacy Python API (local only; Secret legacy-api-secrets)
  scripts/
    New-LocalSecrets.ps1        creates the per-consumer Secrets (explicit opt-in)
    migrate-compose-data.sh     one-time copy of the Compose data (see "Local access")
  tests/
    Test-SecretMatrix.ps1       offline policy test
    Test-CandidateServiceManifests.ps1 candidate-service manifest tests
    Test-InterviewServiceManifests.ps1 interview-service manifest tests
    Test-OfferServiceManifests.ps1     offer-service manifest tests
    Test-ApiGatewayManifests.ps1       api-gateway manifest tests
```


Later steps (each reviewed separately) add, under `base/`, one directory per
component: the eight services, and the API gateway (which also serves the
React frontend). Each has its own `kustomization.yaml`, listed in
`base/kustomization.yaml`. Environment-specific values, such as hosts, sizes,
storage classes and image tags, go in an overlay. Mailpit (development email) will
exist only in the local overlay.

**Sizes only in overlays.** The base render deliberately sets no container
resources, no claim size and no storage class. `kubectl kustomize k8s/base`
therefore prints a PersistentVolumeClaim without a storage request, which an API
server would reject: base is never applied on its own, only an overlay. The test
enforces both halves (nothing sized in base; every claim and container sized
in every overlay).

## Rendering (offline)

Rendering is purely client-side: it reads these files and prints YAML, and
does not contact or change any cluster.

```powershell
kubectl kustomize k8s/base
kubectl kustomize k8s/overlays/local
```

Applying to a clean local cluster is a deliberate, step-by-step sequence in the
following order:
1. Namespace: `kubectl --context docker-desktop apply -f k8s/base/namespace.yaml`
2. Secrets: Run `k8s/scripts/New-LocalSecrets.ps1 -CreateSecrets -GeneratorImage eclipse-temurin@sha256:<digest> -ConfirmClusterUid <uid>`
3. Workloads overlay: `kubectl --context docker-desktop apply -k k8s/overlays/local`

Never apply `k8s/base` directly on its own (sizes, claims, and environment values belong in the overlay).
On the active development cluster, this deployment sequence has already been executed and verified.

## Legacy API (local overlay only)

`overlays/local/legacy-api/` runs the legacy Python API (image
`talent-hiring/legacy-api:local`, built from the separate legacy repository,
like the Compose `legacy` profile), which the gateway uses for the public
careers and rate-card APIs. As in Compose, it gets only its own Secret,
`legacy-api-secrets`, with the keys `secret_key` and `db_password` (the
`legacy_user` password). `New-LocalSecrets.ps1` does not create it. To add
`db_password` from the PostgreSQL Secret without displaying it:

```powershell
$pw = kubectl --context docker-desktop -n talent-hiring get secret postgres-secrets -o jsonpath='{.data.legacy_db_password}'
kubectl --context docker-desktop -n talent-hiring patch secret legacy-api-secrets --type merge -p ('{"data":{"db_password":"' + $pw + '"}}')
Remove-Variable pw
```

## Local access (port-forward) and the two stacks

Compose and Kubernetes are **two separate local environments**, each with its
own PostgreSQL server, data and passwords. A login only works against the
stack whose database holds that user: the Kubernetes database starts empty,
so Compose accounts get `401 Invalid username or password` there until their
data is migrated (below). Know which stack each browser tab and database tool
is talking to; preferably run only one of them at a time.

| | Compose | Kubernetes (port-forward) |
|---|---|---|
| App (gateway) | `http://localhost:${GATEWAY_HTTP_PORT:-8080}` | `http://localhost:8080` |
| PostgreSQL for DBeaver/psql | `127.0.0.1:15432` | `127.0.0.1:25432` |

```powershell
kubectl --context docker-desktop -n talent-hiring port-forward --address 127.0.0.1 svc/api-gateway 8080:8080
kubectl --context docker-desktop -n talent-hiring port-forward --address 127.0.0.1 svc/postgres 25432:5432
```

- **Never forward to a port Compose publishes** (15432, 18025, 18761, its
  gateway port). Without `--address`, kubectl binds both `127.0.0.1` and
  `[::1]`; if Docker already holds the IPv4 port, kubectl takes only the IPv6
  one, and `localhost:15432` then reaches a *different server* depending on
  whether the client resolves `localhost` to IPv4 or IPv6.
- Use 8080 for the gateway: the cluster's `AUTH_FRONTEND_BASE_URL` and
  `AUTH_CORS_ALLOWED_ORIGINS` are `http://localhost:8080`, so links in emails
  point there. If Compose also uses 8080, set `GATEWAY_HTTP_PORT` in `.env`.
- DBeaver: host `127.0.0.1`, port `25432`, database e.g. `auth_db`, user
  `auth_user` (each service database has its own `<db>_user`). Copy the
  password to the clipboard without displaying it:

  ```powershell
  [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String((kubectl --context docker-desktop -n talent-hiring get secret postgres-secrets -o jsonpath='{.data.auth_db_password}'))) | Set-Clipboard
  ```

### Migrating the Compose data into the cluster

`scripts/migrate-compose-data.sh` (Git Bash) copies the Compose databases and
document files into the empty cluster once, preserving IDs, password hashes,
tenants and relationships. It never touches Flyway history, schemas, roles,
grants or passwords. Compose images can be older than the cluster's, so the
data is first staged in a throwaway container and brought to the cluster's
migration level there. Compose refresh tokens are revoked on the way (users
log in again). See the script header for details.

```bash
k8s/scripts/migrate-compose-data.sh check                     # read-only report
k8s/scripts/migrate-compose-data.sh stage --work-dir backups/migration-$(date +%Y%m%d)
k8s/scripts/migrate-compose-data.sh apply --work-dir backups/migration-YYYYMMDD --confirm docker-desktop
k8s/scripts/migrate-compose-data.sh rollback --work-dir backups/migration-YYYYMMDD --confirm docker-desktop
```

`apply` refuses unless every cluster table is empty, backs each database up
to `<work-dir>/cluster-before/` first, and loads each database in a single
transaction that checks every foreign key and identity sequence. `rollback`
empties the migrated tables again (Flyway history kept) and removes the copied
files. `backups/` is ignored by Git. It holds password and token hashes:
delete work directories when you are done.

Without migrated data, a new tenant's first account comes from
`POST /api/v1/auth/signup-onetime`. That account stays unverified until its
emailed link is opened, and the cluster has no mail server yet (`auth.mail.suppress-send`
is on, and the link is never logged). `signup-onetime` is refused under a
production profile unless `AUTH_ONE_TIME_SIGNUP_ENABLED=true`. It is also
refused for any tenant that already has accounts.

## Namespace and Pod Security

Everything runs in the namespace `talent-hiring`. Pod Security Admission
enforces the **restricted** profile there (with `audit` and `warn` on the same
profile, version `latest`). Every workload must therefore run as a non-root user,
disallow privilege escalation, drop all Linux capabilities and use the
`RuntimeDefault` seccomp profile. The service images already run as the
non-root user `10001`.

## PostgreSQL

One PostgreSQL server holds the nine service databases, configured like the
Compose `postgres` service.

| | |
|---|---|
| Image | `postgres:16.15-alpine@sha256:721873c34ceb9f8d8fc265984940dc982404c105f19ad51be9fdc5970a6080ea`: the multi-arch index digest, checked against Docker Hub (`docker buildx imagetools inspect`) and identical to the local `postgres:16-alpine` Compose runs (PostgreSQL 16.15, Alpine 3.24). |
| Process | UID/GID 70 (the image's `postgres` user), `fsGroup` 70, no privilege escalation, all capabilities dropped, `RuntimeDefault` seccomp, read-only root filesystem. Writable: the data volume, `/var/run/postgresql` and `/tmp` (emptyDirs). |
| Data | Claim `postgres-k8s-data`, ReadWriteOnce, size from the overlay (local: 5Gi), cluster-default storage class. `PGDATA` is the subdirectory `pgdata/`, created by initdb with mode 0700. Docker Desktop's default class `standard` is `rancher.io/local-path`: it creates the volume directory with mode 0777 on one node (the pod then always runs there), cannot be expanded, and its reclaim policy is **Delete**: deleting the claim deletes the database. |
| Secret | `postgres-secrets` (created by `New-LocalSecrets.ps1`), mounted read-only at `/run/secrets/talent-hiring` with mode 0440 (root:70), exactly ten keys: `postgres_password` and the nine `<db>_db_password`. A missing Secret or key keeps the pod from starting. |
| Initialisation | `initdb/10-create-service-databases.sh`, a byte-identical copy of the Compose script (the test fails on any difference), via a ConfigMap with mode 0555, so the entrypoint executes it as in Compose. Runs only on an empty data volume. |
| Network | Service `postgres:5432` (ClusterIP, the Compose host name) and the headless `postgres-headless`. No NodePort, LoadBalancer, Ingress or port-forward. No NetworkPolicy yet. |
| Health | `pg_isready` over TCP on 127.0.0.1, as in Compose: startup probe (up to 5 minutes for initialisation), readiness, liveness. |
| Shutdown | The image's `STOPSIGNAL SIGINT` (PostgreSQL "fast" shutdown) is used by containerd's CRI instead of SIGTERM ("smart" shutdown, which waits for clients); grace period 60 s. |

**Verified in Docker and Kubernetes (local cluster).** Initialized all nine databases
with the init-script copy, each owned by its role and closed to PUBLIC, reported `max_connections` 200,
passed `pg_isready` over TCP, and confirmed running `1/1 Ready` under Pod Security restricted enforcement.

**Production considerations (out of local scope):** As documented in the production readiness audit,
automated WAL archiving, disaster recovery, streaming replication, and storage expansion are
not implemented in the local single-replica `rancher.io/local-path` setup and are planned for future production milestones.

## Notification Service

Handles candidate activation links and offer notification delivery.

| | |
|---|---|
| Image | `talent-hiring/notification-service:a54d09c562f2c5bd66911bdebfa7243e58daae99`: built from R1 commit (clean working tree). |
| Process | Non-root UID/GID 10001 (`app`), `fsGroup` 10001, `fsGroupChangePolicy: OnRootMismatch`, `allowPrivilegeEscalation: false`, all capabilities dropped, `RuntimeDefault` seccomp, read-only root filesystem. Writable: `/tmp` (emptyDir, sizeLimit 64Mi). |
| Database | PostgreSQL database `notification_db` on `postgres.talent-hiring.svc.cluster.local:5432`, user `notification_user`, password via `secretKeyRef` and `SPRING_CONFIG_IMPORT` configtree. |
| Secrets | Mounts `notification-service-secrets` read-only at `/run/secrets/talent-hiring` with mode 0440 (288). Contains `auth_service_token_public_key.pem`, `offer_service_public_key.pem`, `notification_service_token_private_key.pem`, `config__spring.datasource.password`, and `config__eureka-registry.password`. |
| Service tokens & Keys | Verifies inbound `auth-service` service tokens via `AUTH_SERVICE_TOKEN_PUBLIC_KEY` and `offer-service` tokens via `OFFER_SERVICE_JWT_PUBLIC_KEY`. Signs outbound tokens to Auth with `NOTIFICATION_SERVICE_TOKEN_PRIVATE_KEY`. |
| Auth Service resolution | Communicates directly with Auth Service at `http://auth-service.talent-hiring.svc.cluster.local:8081` via Kubernetes ClusterIP DNS to resolve candidate activation links. |
| Discovery | Eureka client disabled via `EUREKA_CLIENT_ENABLED=false`. Internal communication uses Kubernetes Service DNS. |
| Notification Provider | Local development uses `NOTIFICATION_PROVIDER=logging` (writes log lines, no Mailpit or SMTP server required). Background dispatching enabled via `NOTIFICATION_DISPATCH_ENABLED=true` (`notification.dispatch.scheduler.enabled`). |
| Network | ClusterIP Service `notification-service:8089` (targetPort 8089). Internal only. `automountServiceAccountToken: false` and `enableServiceLinks: false`. |
| Health & Sizing | Probes against `/actuator/health` on port 8089 (startup, readiness, liveness). Local sizing patch: 100m CPU / 256Mi memory request, 1 CPU / 768Mi memory limit. Graceful shutdown: 45s termination grace period, 30s Spring shutdown phase timeout. |

## Job Service

Job requisition, posting, and applicant pipeline management.

| | |
|---|---|
| Image | `talent-hiring/job-service:a54d09c562f2c5bd66911bdebfa7243e58daae99`: built from R1 commit (clean working tree). |
| Process | Non-root UID/GID 10001 (`app`), `fsGroup` 10001, `fsGroupChangePolicy: OnRootMismatch`, `allowPrivilegeEscalation: false`, all capabilities dropped, `RuntimeDefault` seccomp, read-only root filesystem. Writable: `/tmp` (emptyDir, sizeLimit 64Mi). No PVC required (stateless). |
| Database | PostgreSQL database `job_db` on `postgres.talent-hiring.svc.cluster.local:5432`, user `job_user`, password via `secretKeyRef` and `SPRING_CONFIG_IMPORT` configtree. 15 Flyway migrations. |
| Secrets | Mounts `job-service-secrets` read-only at `/run/secrets/talent-hiring` with mode 0440 (288). Contains `auth_jwt_public_key.pem`, `application_service_token_public_key.pem`, `config__spring.datasource.password`, and `config__eureka-registry.password`. No private keys. |
| Tokens & Public Keys | Verifies end-user JWTs via `AUTH_JWT_PUBLIC_KEY` (`auth_jwt_public_key.pem`) and service-to-service internal calls via `APPLICATION_SERVICE_TOKEN_PUBLIC_KEY` (`application_service_token_public_key.pem`). |
| Service Resolution | Communicates with `document-service` (8085), `auth-service` (8081), and `application-service` (8084) via Kubernetes ClusterIP DNS. Graceful fallback on unavailable downstream services. |
| Discovery | Eureka client disabled via `EUREKA_CLIENT_ENABLED=false`. Internal communication uses Kubernetes Service DNS. |
| Network | ClusterIP Service `job-service:8082` (targetPort 8082). Internal only. `automountServiceAccountToken: false` and `enableServiceLinks: false`. |
| Health & Sizing | Probes against `/actuator/health` on port 8082 (startup, readiness, liveness). Local sizing patch: 100m CPU / 256Mi memory request, 1 CPU / 768Mi memory limit. Graceful shutdown: 45s termination grace period, 30s Spring shutdown phase timeout. |

## Application Service

Candidate application submission, tracking, pipeline, and review workflows.

| | |
|---|---|
| Image | `talent-hiring/application-service:a54d09c562f2c5bd66911bdebfa7243e58daae99`: built from R1 commit (clean working tree). |
| Process | Non-root UID/GID 10001 (`app`), `fsGroup` 10001, `fsGroupChangePolicy: OnRootMismatch`, `allowPrivilegeEscalation: false`, all capabilities dropped, `RuntimeDefault` seccomp, read-only root filesystem. Writable: `/tmp` (emptyDir, sizeLimit 64Mi). No PVC required (stateless). |
| Database | PostgreSQL database `application_db` on `postgres.talent-hiring.svc.cluster.local:5432`, user `application_user`, password via `secretKeyRef` and `SPRING_CONFIG_IMPORT` configtree. 12 Flyway migrations. |
| Secrets | Mounts `application-service-secrets` read-only at `/run/secrets/talent-hiring` with mode 0440 (288). Contains `auth_jwt_public_key.pem`, `application_service_token_private_key.pem`, `offer_service_public_key.pem`, `interview_service_public_key.pem`, `config__spring.datasource.password`, `config__application.public-token.secret`, and `config__eureka-registry.password`. Holds its own service token private key; no other service's private keys. |
| Tokens & Public Keys | Signs outbound service tokens to `auth-service` and `candidate-service` via `APPLICATION_SERVICE_TOKEN_PRIVATE_KEY`. Verifies inbound end-user staff/candidate JWTs via `AUTH_JWT_PUBLIC_KEY` and service tokens from `offer-service` via `OFFER_SERVICE_JWT_PUBLIC_KEY` and `interview-service` via `INTERVIEW_SERVICE_JWT_PUBLIC_KEY`. `INTERVIEW_FEEDBACK_USER_ACTIONS_ENABLED` is a rollout flag: `true` only while the pre-Part-B interview-service image runs (`docs/deployment/P1_PANELIST_FEEDBACK_RUNBOOK.md`, section 8). |
| Service Resolution | Communicates with `auth-service` (8081), `job-service` (8082), `document-service` (8085), `notification-service` (8089), and `candidate-service` (8083) via Kubernetes ClusterIP DNS. Graceful fallback on unavailable downstream services; outbox provisioning relay uses bounded backoff. |
| Discovery | Eureka client disabled via `EUREKA_CLIENT_ENABLED=false`. Internal communication uses Kubernetes Service DNS. |
| Network | ClusterIP Service `application-service:8084` (targetPort 8084). Internal only. `automountServiceAccountToken: false` and `enableServiceLinks: false`. |
| Health & Sizing | Probes against `/actuator/health` on port 8084 (startup, readiness, liveness). Local sizing patch: 100m CPU / 256Mi memory request, 1 CPU / 768Mi memory limit. Graceful shutdown: 45s termination grace period, 30s Spring shutdown phase timeout. |

## Candidate Service

Candidate profile management, skill/experience profiles, and resume attachments.

| | |
|---|---|
| Image | `talent-hiring/candidate-service:a54d09c562f2c5bd66911bdebfa7243e58daae99`: built from R1 commit (clean working tree). |
| Process | Non-root UID/GID 10001 (`app`), `fsGroup` 10001, `fsGroupChangePolicy: OnRootMismatch`, `allowPrivilegeEscalation: false`, all capabilities dropped, `RuntimeDefault` seccomp, read-only root filesystem. Writable: `/tmp` (emptyDir, sizeLimit 64Mi). No PVC required (stateless). |
| Database | PostgreSQL database `candidate_db` on `postgres.talent-hiring.svc.cluster.local:5432`, user `candidate_user`, password via `secretKeyRef` and `SPRING_CONFIG_IMPORT` configtree. 5 Flyway migrations. |
| Secrets | Mounts `candidate-service-secrets` read-only at `/run/secrets/talent-hiring` with mode 0440 (288). Contains `auth_jwt_public_key.pem`, `application_service_token_public_key.pem`, `config__spring.datasource.password`, and `config__eureka-registry.password`. No private keys. |
| Tokens & Public Keys | Verifies end-user JWTs via `AUTH_JWT_PUBLIC_KEY` (`auth_jwt_public_key.pem`) and service-to-service internal calls from `application-service` via `APPLICATION_SERVICE_TOKEN_PUBLIC_KEY` (`application_service_token_public_key.pem`). |
| Service Resolution | Communicates with `document-service` (8085) via Kubernetes ClusterIP DNS. Provides `/internal/v1/candidates/{id}/account-contact` for account provisioning outbox lookups by `application-service`. |
| Discovery | Eureka client disabled via `EUREKA_CLIENT_ENABLED=false`. Internal communication uses Kubernetes Service DNS. |
| Network | ClusterIP Service `candidate-service:8083` (targetPort 8083). Internal only. `automountServiceAccountToken: false` and `enableServiceLinks: false`. |
| Health & Sizing | Probes against `/actuator/health/liveness` (startup, liveness) and `/actuator/health/readiness` (readiness) on port 8083. Local sizing patch: 100m CPU / 384Mi memory request, 1 CPU / 768Mi memory limit. Graceful shutdown: 45s termination grace period, 30s Spring shutdown phase timeout. |

## Interview Service

Interview scheduling, attendee management, and interview feedback.

| | |
|---|---|
| Image | `talent-hiring/interview-service:a54d09c562f2c5bd66911bdebfa7243e58daae99`: built from R1 commit (clean working tree). |
| Process | Non-root UID/GID 10001 (`app`), `fsGroup` 10001, `fsGroupChangePolicy: OnRootMismatch`, `allowPrivilegeEscalation: false`, all capabilities dropped, `RuntimeDefault` seccomp, read-only root filesystem. Writable: `/tmp` (emptyDir, sizeLimit 64Mi). No PVC required (stateless). |
| Database | PostgreSQL database `interview_db` on `postgres.talent-hiring.svc.cluster.local:5432`, user `interview_user`, password via `secretKeyRef` and `SPRING_CONFIG_IMPORT` configtree. 5 Flyway migrations. |
| Secrets | Mounts `interview-service-secrets` read-only at `/run/secrets/talent-hiring` with mode 0440 (288). Contains `auth_jwt_public_key.pem`, `interview_service_private_key.pem` (its own, signing service tokens to `application-service`), `config__spring.datasource.password`, and `config__eureka-registry.password`. No other service's private keys. |
| Tokens & Public Keys | Verifies end-user JWTs via `AUTH_JWT_PUBLIC_KEY` (`auth_jwt_public_key.pem`). Outbound calls to `application-service`, `auth-service`, `candidate-service`, and `job-service` forward the caller's JWT directly (`Authorization: Bearer <token>`). The exception is panel-outcome events, which the relay sends to `application-service` with a service token signed by `INTERVIEW_SERVICE_JWT_PRIVATE_KEY`. Issues no end-user tokens. |
| Service Resolution | Communicates with `application-service` (8084), `auth-service` (8081), `candidate-service` (8083), and `job-service` (8082, `JOB_SERVICE_URL`) via Kubernetes ClusterIP DNS. Mail delivery is optional (`INTERVIEW_MAIL_ENABLED=false`). |
| Discovery | Eureka client disabled via `EUREKA_CLIENT_ENABLED=false`. Internal communication uses Kubernetes Service DNS. |
| Network | ClusterIP Service `interview-service:8086` (targetPort 8086). Internal only. `automountServiceAccountToken: false` and `enableServiceLinks: false`. |
| Health & Sizing | Probes against `/actuator/health` on port 8086 (startup, readiness, liveness). Local sizing patch: 100m CPU / 256Mi memory request, 1 CPU / 768Mi memory limit. Graceful shutdown: 45s termination grace period, 30s Spring shutdown phase timeout. |

## Offer Service

Offer lifecycle management, candidate review portal links, and transactional outcome/notification outbox relays.

| | |
|---|---|
| Image | `talent-hiring/offer-service:a54d09c562f2c5bd66911bdebfa7243e58daae99`: built from R1 commit (clean working tree). |
| Process | Non-root UID/GID 10001 (`app`), `fsGroup` 10001, `fsGroupChangePolicy: OnRootMismatch`, `allowPrivilegeEscalation: false`, all capabilities dropped, `RuntimeDefault` seccomp, read-only root filesystem. Writable: `/tmp` (emptyDir, sizeLimit 64Mi). No PVC required (stateless). |
| Database | PostgreSQL database `offer_db` on `postgres.talent-hiring.svc.cluster.local:5432`, user `offer_user`, password via `secretKeyRef` and `SPRING_CONFIG_IMPORT` configtree. 6 Flyway migrations. |
| Secrets | Mounts `offer-service-secrets` read-only at `/run/secrets/talent-hiring` with mode 0440 (288). Contains `auth_jwt_public_key.pem`, `offer_service_private_key.pem`, `config__spring.datasource.password`, `config__offer.public-token.secret`, and `config__eureka-registry.password`. Projects its own private signing key only. |
| Tokens & Public Keys | Verifies end-user JWTs via `AUTH_JWT_PUBLIC_KEY` (`auth_jwt_public_key.pem`). Candidate public review/respond links authorized via HMAC secret (`config/offer.public-token.secret`). Signs outbound RS256 service tokens using `OFFER_SERVICE_JWT_PRIVATE_KEY` (`offer_service_private_key.pem`) for `application-service` and `notification-service`. Forward caller JWTs for `candidate-service` and `job-service`. |
| Service Resolution | Communicates with `application-service` (8084), `candidate-service` (8083), `job-service` (8082), and `notification-service` (8089) via Kubernetes ClusterIP DNS. |
| Discovery | Eureka client disabled via `EUREKA_CLIENT_ENABLED=false`. Internal communication uses Kubernetes Service DNS. |
| Network | ClusterIP Service `offer-service:8087` (targetPort 8087). Internal only. `automountServiceAccountToken: false` and `enableServiceLinks: false`. |
| Health & Sizing | Probes against `/actuator/health` on port 8087 (startup, readiness, liveness). Local sizing patch: 100m CPU / 256Mi memory request, 1 CPU / 768Mi memory limit. Graceful shutdown: 45s termination grace period, 30s Spring shutdown phase timeout. |

## ClamAV (malware scanner)

Scans every resume document-service's internal upload accepts (`POST /internal/v1/applications/{id}/resume`), before anything is stored. Used only once `INTERNAL_RESUME_UPLOAD_ENABLED=true` (default `false`; not set in any manifest or in Compose).

| | |
|---|---|
| Image | `talent-hiring/clamav:1.4.6-th1`, built locally from `services/clamav` (never pushed). Base `clamav/clamav:1.4@sha256:982e28f9...ca0` (ClamAV 1.4.6). The official image's `/init` needs root (`install -d`, `chown -R`, `sed -i /etc/clamav`), so this image never runs it: `tini` starts `clamd`/`freshclam` directly as `USER 100:101`. |
| Process | Non-root UID 100 / GID 101 (`clamav`), `fsGroup` 101, `allowPrivilegeEscalation: false`, all capabilities dropped, `RuntimeDefault` seccomp, read-only root filesystem, on all three containers. Writable: `/var/lib/clamav` (PVC `clamav-signatures-pvc`) and `/tmp` (emptyDirs, 256Mi / 64Mi). No Secret, no service-account token. |
| Signatures | Init container `signatures` seeds an empty PVC from the signatures bundled in the image, then runs one `freshclam` update over HTTPS (`database.clamav.net:443`). An update failure still lets clamd start with the complete older set (the sidecar retries); no database at all fails the pod. Sidecar `freshclam` checks every 2 hours; clamd reloads by itself every 10 minutes (`SelfCheck`), next to the loaded set (`ConcurrentDatabaseReload`), so scanning never pauses. The PVC avoids re-downloading ~300 MB on every restart (the mirror rate-limits). |
| Network | ClusterIP Service `clamav:3310`. NetworkPolicy `clamav`: ingress only from `document-service` pods on 3310; egress only kube-dns (53) and TCP 443 to public addresses (RFC 1918, link-local, CGNAT and loopback ranges excluded). clamd and the sidecar share the pod's network namespace; in Compose they are split (`scanner` internal network for clamd, `scanner-egress` for the updaters). |
| Health & Sizing | Startup/readiness/liveness exec `clamd-ping` (PING to 127.0.0.1:3310; `localhost` is `::1` in the image). Local sizing: clamd 100m CPU / 1536Mi request, 1 CPU / 3Gi limit (~1 GiB loaded, twice that during a reload); init and sidecar 10m / 64Mi request, 500m / 1Gi limit (a signature update test-loads the new set). PVC 1Gi. `Recreate` strategy (RWO volume). |

Verification (2026-10-29), all with `--user 100:101 --read-only --cap-drop ALL --security-opt no-new-privileges`:
signature init updated `daily` 28164 -> 28167 over HTTPS; with no network it seeded the empty volume and still succeeded; with no seed and no network it failed (exit 1);
clamd became healthy in 12-16 s at ~0.95 GiB; `freshclam --daemon` ran at ~10 MiB idle;
`ClamAvRealScannerTest` (opt-in) passed 5/5 against it: clean PDF and DOCX clean, EICAR and EICAR-in-ZIP detected (`Eicar-Test-Signature`), 10 MB accepted, 13 MB refused (fail closed);
`kubectl apply --dry-run=server` of the rendered ClamAV objects was accepted by Pod Security `restricted` (a `runAsNonRoot: false` variant was flagged).

To re-verify after changing the image (local Docker only, loopback port, throwaway volume):

```powershell
docker build -t talent-hiring/clamav:1.4.6-th1 services/clamav
docker volume create clamav-verify
docker run --rm --user 100:101 --read-only --cap-drop ALL --security-opt no-new-privileges --tmpfs /tmp -v clamav-verify:/var/lib/clamav talent-hiring/clamav:1.4.6-th1 update-signatures
docker run -d --name clamav-verify --user 100:101 --read-only --cap-drop ALL --security-opt no-new-privileges --tmpfs /tmp -v clamav-verify:/var/lib/clamav -p 127.0.0.1:13310:3310 talent-hiring/clamav:1.4.6-th1
$env:CLAMAV_IT_PORT = '13310'; cd services/document-service; ./mvnw test -Dtest=ClamAvRealScannerTest; Remove-Item Env:CLAMAV_IT_PORT; cd ../..
docker rm -f clamav-verify; docker volume rm clamav-verify
```

Never point `ClamAvRealScannerTest` (it submits the EICAR test file) at a shared or production scanner. Deploying (not done yet) needs the image in the cluster's image store first, like every `talent-hiring/*` image, then `kubectl apply -k k8s/overlays/local`.

## Rules for the steps ahead

### PostgreSQL data: a separate volume, never the Compose one

PostgreSQL in Kubernetes has its **own** PersistentVolumeClaim. It never
mounts, copies or points at the Compose volume `talent-hiring_postgres-data`,
or any other Compose volume (no `hostPath` to Docker's data, no connection to the
Compose database on `127.0.0.1:15432`). The Kubernetes database starts empty and
is initialised with its own, separately generated passwords, so even a
misconfigured connection could not log in to the Compose database. The same
applies to document storage: a new volume, never `talent-hiring_document-storage`.

Data in a local cluster's volumes is lost when that cluster is reset or
disabled. Until backup and restore are in place, treat Kubernetes data as
disposable.

### Images: built from R1, never the stale `:local` tags

The `talent-hiring/*:local` images used by Compose were built before the R1
commit `a54d09c562f2c5bd66911bdebfa7243e58daae99` and do not contain its
changes (including restricting candidate access to internal staff data).
Kubernetes must **never** use the `:local` tags. Its images are built from a
recorded commit: R1, or a later commit that contains it (for example once the
auth-service trusted-proxy change is committed, which the API gateway step
requires). They are tagged with that commit's SHA, so the running code can
always be traced back to a commit.

### Secrets and the R1 service-token boundary

No secret is stored in this directory or anywhere in the repository. When
secrets are added, each service gets only its own keys, exactly as in Compose:
only **application-service** receives the application-service token's private
key; the services that verify its tokens (auth-service, candidate-service,
job-service) receive only the public key. The development keys committed under
`services/*/src/main/resources/keys/` are publicly known and must never be
mounted.

### Service discovery (proposed, to be confirmed)

The proposal is for services to find each other through Kubernetes Services
that keep the Compose names (`auth-service`, `job-service`, ...), so the
existing `*_SERVICE_URL` values stay valid, with Eureka discovery switched off
(its code default). The Eureka discovery server stays part of the Compose
stack either way. This is decided in the services step.
