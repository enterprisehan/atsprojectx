# Kubernetes Production Readiness and GitHub Actions CI Audit

**Repository:** Talent Hiring (`enterprisehan/talenthiring-java`)  
**Branch:** `feature/set-up-Kubernetes`  
**Date:** 2026-10-20  
**Inspection Type:** Read-Only Audit (Source, Manifests, CI Workflows, Tests, Dockerfiles)  
**Executive Verdict:** **LOCAL-ONLY**

---

## 1. Executive Summary & Verdict

### Verdict: LOCAL-ONLY

The current Kubernetes manifests (`k8s/`) and GitHub Actions workflow (`.github/workflows/ci.yml`) represent a meticulously secured, well-architected **local development environment** for Docker Desktop Kubernetes on Windows, but are **not production-ready** and **not staging-ready**.

#### Core Justification & Evidence
1. **Zero Deployment or Publishing Pipeline:** The single GitHub Actions workflow (`.github/workflows/ci.yml`) runs unit/integration tests and Gitleaks secret scanning. It **does not build container images**, **does not push to any container registry**, and **does not deploy or validate manifests against any cluster**.
2. **Missing Production Overlay & Hardcoded Local Assumptions:** Only `k8s/overlays/local` exists. The manifests contain local host bindings (`http://localhost:8080`), local dev CORS origins, local cluster CIDR ranges (`10.244.0.0/16`), local single-node storage classes (`rancher.io/local-path` with `ReclaimPolicy: Delete`), single-replica deployments (`replicas: 1`), and local test images (including `-dirty` tags).
3. **Single Point of Failure (SPOF) Database Architecture:** A single PostgreSQL 16 `StatefulSet` with 1 replica hosts nine separate logical databases on a non-expandable, local disk claim with no automated backups, no replication, no WAL archiving, and no disaster recovery.
4. **No External Ingress, TLS, or Network Isolation:** Every service (including `api-gateway`) is defined purely as an internal `ClusterIP`. There is no `Ingress` resource, no TLS termination, no API gateway edge routing, no DNS definition, and zero `NetworkPolicy` objects (the entire pod network is wide open flat within the cluster).
5. **Local-Only Secret Generation:** Secrets are generated exclusively via an interactive PowerShell script (`k8s/scripts/New-LocalSecrets.ps1`) targeting local Docker Desktop Kubernetes UID checks. There is no integration with a production secrets manager (e.g. HashiCorp Vault, AWS Secrets Manager, or External Secrets Operator).

---

## 2. Production Readiness Audit Matrix

| Audit Check | Status | Exact File Path / Resource / Evidence | Analysis & Impact |
| :--- | :---: | :--- | :--- |
| **CI: Secret Scanning** | **PASS** | `.github/workflows/ci.yml` (`secret-scan`) | Gitleaks v8.30.1 scans full git history with fail-closed non-zero check. |
| **CI: Java Service Tests** | **PASS** | `.github/workflows/ci.yml` (`test-services`, `test-api-gateway`) | Tests 8 microservices, discovery server, and API gateway with Testcontainers. |
| **CI: Frontend Build & Test** | **PASS** | `.github/workflows/ci.yml` (`test-frontend`) | Tests Vitest suite and builds production frontend bundle. |
| **CI: Container Image Build** | **FAIL** | `.github/workflows/ci.yml` (absent) | No workflow builds Docker images for services or gateway. |
| **CI: Image Registry Publication** | **FAIL** | `.github/workflows/ci.yml` (absent) | No container images are tagged, signed, or published to any registry. |
| **CI: Manifest Validation in CI** | **FAIL** | `.github/workflows/ci.yml` (absent) | PowerShell manifest tests (`k8s/tests/*.ps1`) do NOT run in GitHub Actions. |
| **CI: Automated Deployment** | **FAIL** | `.github/workflows/ci.yml` (absent) | No CD mechanism (ArgoCD, Flux, or Actions deploy step) exists. |
| **K8s: Pod Security Standards** | **PASS** | `k8s/base/namespace.yaml` | Strictly enforces Pod Security Standard `restricted` (`enforce: restricted`). |
| **K8s: Container Security Context** | **PASS** | `k8s/base/*/deployment.yaml` | Non-root UID 10001, `allowPrivilegeEscalation: false`, read-only root FS, drop ALL capabilities, `RuntimeDefault` seccomp. |
| **K8s: ServiceAccount Hardening** | **PASS** | `k8s/base/*/deployment.yaml` | `automountServiceAccountToken: false` on all pods; no unnecessary RBAC bindings. |
| **K8s: Resource Requests & Limits** | **PARTIAL** | `k8s/overlays/local/*-sizing.yaml` | Configured only for local dev (e.g., 100m CPU, 256Mi RAM). Sizing is inadequate for production load. |
| **K8s: Production Overlays** | **FAIL** | `k8s/overlays/` | Only `local` overlay exists. No staging or production overlays. |
| **K8s: High Availability / Replicas** | **FAIL** | `k8s/base/*/deployment.yaml` | Every deployment is hardcoded to `replicas: 1`. No horizontal pod autoscaling (HPA). |
| **K8s: Deployment Rollout Strategy** | **PARTIAL** | `k8s/base/*/deployment.yaml` | No explicit `strategy` block (defaults to Kubernetes `RollingUpdate`), but single replicas cause brief unavailability on update. |
| **K8s: Ingress & TLS Termination** | **FAIL** | `k8s/base/api-gateway/service.yaml` | Pure `ClusterIP`. No `Ingress`, TLS certificates, or public edge exposure defined. |
| **K8s: Network Policies** | **FAIL** | `k8s/` | Zero `NetworkPolicy` objects. Any pod can connect to any port in the namespace, including direct PostgreSQL port 5432. |
| **K8s: Database High Availability** | **FAIL** | `k8s/base/postgres/statefulset.yaml` | Single container PostgreSQL. No HA, primary-replica replication, or failover. |
| **K8s: Database Backup & Recovery** | **FAIL** | `k8s/base/postgres/` | No automated volume snapshotting, WAL archiving (pgBackRest/WAL-G), or disaster recovery. |
| **K8s: Persistent Storage Safety** | **FAIL** | `k8s/overlays/local/postgres-sizing.yaml` | Bound to default local storage (`rancher.io/local-path`) with reclaim policy `Delete`. Data loss on PVC deletion. |
| **K8s: Document Storage HA** | **FAIL** | `k8s/base/document-service/pvc.yaml` | `ReadWriteOnce` filesystem claim. Document service cannot scale beyond 1 replica without `ReadWriteMany` (NFS/Ceph/EFS) or Object Storage (S3). |
| **K8s: Observability & Logging** | **PARTIAL** | `k8s/base/*/deployment.yaml` | Actuator probes configured. No centralized log shipper, Prometheus scraping annotations, or distributed tracing (OTel). |
| **Security: Secret Management** | **PARTIAL** | `k8s/scripts/New-LocalSecrets.ps1` | Excellent local isolation, but relies on manual PowerShell script on developer machine. No KMS/Vault/SOPS/ExternalSecrets. |
| **Images: Naming & Immutability** | **PARTIAL** | `k8s/base/*/deployment.yaml` | Manifests reference commit SHAs, but also reference `-dirty` tags (`auth-service`, `document-service`). No registry host prefix. |

---

## 3. GitHub Actions CI Deep-Dive

### Current Workflow Analysis: `.github/workflows/ci.yml`

The repository has exactly one workflow: `Continuous Integration & Security Enforcement`.

#### Trigger Rules
```yaml
on:
  push:
    branches:
      - '**'
  pull_request:
    branches:
      - '**'
```
Triggers on every commit and PR across all branches.

#### Current Jobs
1. `secret-scan` (Job: `Secret Scanning (Gitleaks)`):
   - Uses `zricethezav/gitleaks@sha256:...` (v8.30.1 pinned by digest).
   - Scans full history using `.gitleaks.toml` and `.gitleaksignore`.
   - Fails if 0 commits are scanned (prevents dubious ownership bypass).
2. `test-api-gateway` (Job: `Test Spring Boot API Gateway`):
   - JDK 21 Temurin, caches Maven.
   - Executes `./mvnw -B test` in `services/api-gateway`.
3. `test-services` (Job: `Test ${{ matrix.service }}`):
   - Matrix across 9 services: `auth-service`, `job-service`, `candidate-service`, `application-service`, `document-service`, `interview-service`, `offer-service`, `notification-service`, `discovery-server`.
   - Executes `./mvnw -B test` with Testcontainers starting Dockerized PostgreSQL.
4. `test-frontend` (Job: `Test React Frontend`):
   - Node 20, runs `npm ci`, `npm test` (Vitest), and `npm run build`.

#### What is Completely Missing from GitHub Actions
- **No Container Builds:** Docker images are not built in CI. A broken Dockerfile or missing dependency in layer extraction will not be caught in CI.
- **No Image Security Scans:** No vulnerability scanning (Trivy, Grype, Snyk) on OS packages or base images (`eclipse-temurin`, `node:20-alpine`, `postgres:16.15-alpine`).
- **No Manifest Linting or Kustomize Validation:** The PowerShell test suite (`k8s/tests/Test-SecretMatrix.ps1`, `Test-ApiGatewayManifests.ps1`, etc.) is completely skipped in CI because GitHub Actions runners are Linux and do not run these scripts. `kubectl kustomize` is never validated in CI.
- **No Artifact Publishing or Staging Deployment:** No build artifacts (JARs, container images, Helm charts, rendered manifests) are published.

---

## 4. Dockerfiles & Container Image Packaging

All Java services and the API Gateway use multi-stage Dockerfiles based on `eclipse-temurin:21-jdk-noble` (build) and `eclipse-temurin:21-jre-noble` (runtime).

### Strengths
- **Non-root enforcement:** Images create system user `app` (UID/GID 10001) with `/usr/sbin/nologin`.
- **Secret exclusion guards:** Build steps strictly verify no key material is included:
  ```dockerfile
  if find target/classes -name '*.pem' | grep -q .; then exit 1; fi
  ```
- **Layer extraction:** Uses Spring Boot `JarLauncher` with extracted layers (`dependencies`, `spring-boot-loader`, `snapshot-dependencies`, `application`) for optimal caching.
- **Memory flags:** Pinned JVM flags `-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError`.

### Production Gaps
- **Image Names Lack Registry Host:** Images are named `talent-hiring/<service>:<sha>`, which assumes a local daemon. Production requires `<registry-host>/<project>/<service>:<tag>`.
- **Dirty Commit Tags Committed to Manifests:**
  - `auth-service:a54d09c562f2c5bd66911bdebfa7243e58daae99-dirty`
  - `document-service:a54d09c562f2c5bd66911bdebfa7243e58daae99-dirty`
  Production manifests must reference immutable, clean release builds.
- **Gateway Frontend Build Context Dependency:** `services/api-gateway/Dockerfile` requires `--build-context frontend-src=frontend`. This non-standard multi-context build requires BuildKit and must be explicitly configured in CI/CD build actions.

---

## 5. Kubernetes Architecture & Infrastructure Analysis

### 5.1 Storage & Database Persistence
- **PostgreSQL StatefulSet (`k8s/base/postgres/statefulset.yaml`):**
  - Manages all 9 microservice databases in a single instance.
  - Data volume claim `postgres-k8s-data` (5Gi in local overlay).
  - Uses `rancher.io/local-path` with `reclaimPolicy: Delete`. If the claim is removed or node reset, all data is permanently lost.
  - **Production Requirement:** PostgreSQL must either be migrated to a managed cloud database (e.g. AWS RDS Aurora PostgreSQL, GCP Cloud SQL, Azure Database for PostgreSQL) with automated PITR (Point-In-Time Recovery) and multi-AZ failover, or managed via a production-grade Kubernetes operator (e.g., CloudNativePG, Zalando Postgres Operator) with continuous WAL archiving to S3/GCS.
- **Document Service PVC (`k8s/base/document-service/pvc.yaml`):**
  - Uses `ReadWriteOnce` block storage mounted at `/app/storage`.
  - **Production Blocker:** A `ReadWriteOnce` volume cannot be mounted across multiple nodes simultaneously. Consequently, `document-service` cannot scale horizontally to 2+ replicas.
  - **Production Requirement:** Document storage must transition to an S3-compatible Object Storage service (AWS S3, MinIO, Google Cloud Storage, Azure Blob) via SDK/Spring Resource, or use a distributed `ReadWriteMany` filesystem (EFS, CephFS, Azure Files).

### 5.2 Network & Edge Exposure
- **No Ingress Controller:** All services and `api-gateway` expose only `ClusterIP`. No public traffic can enter the cluster.
- **No TLS Termination:** There is no `cert-manager` configuration or Let's Encrypt / custom CA certificates.
- **Zero Network Policies:** While Pod Security Standards are strict (`restricted`), network isolation is absent. Any compromised pod in `talent-hiring` can initiate arbitrary TCP connections to `postgres:5432` or scrape management ports `8091` / `actuator`.
  - **Production Requirement:** Implement default-deny `NetworkPolicy` objects permitting traffic only:
    1. Ingress -> `api-gateway` (ports 8080).
    2. `api-gateway` -> backend services.
    3. Backend services -> `postgres:5432`.
    4. Explicit inter-service communication (e.g., `offer-service` -> `notification-service:8089`).

### 5.3 High Availability & Scaling
- **Single Replicas:** Every deployment has `replicas: 1`. Any pod restart or node draining results in downtime.
- **No Horizontal Pod Autoscalers (HPA):** No autoscaling based on CPU/memory or request rates.
- **Rollout Strategy:** Defaults to standard rolling update, but with `replicas: 1`, rolling update behavior can cause scheduling bottlenecks if node capacity is constrained.

---

## 6. Secret Management & Cryptographic Boundaries

### Current Architecture (`k8s/scripts/New-LocalSecrets.ps1` & `k8s/tests/Test-SecretMatrix.ps1`)
- **Excellent Local Isolation:** The project enforces strict zero-trust boundary isolation:
  - `auth-service` gets JWT private key and service token private key.
  - Downstream services receive only public keys (`auth_jwt_public_key.pem`, etc.).
  - `application-service` and `offer-service` get their specific token private keys.
  - Passwords are provided via individual files mounted into `/run/secrets/talent-hiring/config/`.
- **Operational Reality:**
  - `New-LocalSecrets.ps1` runs interactively on Windows PowerShell and executes `generate.sh` in a temporary Docker container, verifying the local cluster UID.
  - This cannot run in a cloud CI/CD or production cluster pipeline.

### Production Secret Strategy
Production cannot use developer-generated local secrets. Recommended alternatives:
1. **External Secrets Operator (ESO):** Syncs Kubernetes Secrets from AWS Secrets Manager, HashiCorp Vault, Azure Key Vault, or GCP Secret Manager.
2. **Sealed Secrets / SOPS:** Encrypted secrets stored in git and decrypted by an in-cluster controller.
3. **KMS-backed Key Management:** Private RSA keys generated and stored in a secure KMS/HSM rather than filesystem volumes.

---

## 7. Required Differences: Local vs. Production Overlay

To transition from the current local setup to production, a dedicated `k8s/overlays/production/` must be introduced with the following structural differences:

| Dimension | Current Local Overlay (`k8s/overlays/local`) | Required Production Overlay (`k8s/overlays/production`) |
| :--- | :--- | :--- |
| **Image References** | Local daemon tags (`talent-hiring/auth-service:...-dirty`) | Pinned container registry (`cr.example.com/talent-hiring/auth-service:<immutable-semver-or-sha>`) |
| **Image Pull Policy** | `IfNotPresent` | `IfNotPresent` with `imagePullSecrets` configured |
| **Replicas** | `replicas: 1` across all workloads | Minimum `replicas: 2` (or 3) with PodDisruptionBudgets (PDB) |
| **Autoscaling** | None | `HorizontalPodAutoscaler` (HPA) targeting 70% CPU/Memory |
| **Resources** | 100m CPU / 256Mi RAM requests (minimal laptop footprint) | Production-sized sizing (e.g. 500m–1000m CPU, 1Gi–2Gi RAM) |
| **PostgreSQL** | In-cluster single-replica container on local disk | External managed RDS/CloudSQL or CloudNativePG HA cluster |
| **Document Storage** | Local-path `ReadWriteOnce` PVC | S3 Object Storage or Cloud-managed RWX filesystem (AWS EFS / Azure Files) |
| **Edge Ingress & TLS** | None (port-forward / localhost) | Ingress Controller (Ingress-Nginx / AWS ALB) with TLS certificate via `cert-manager` |
| **Network Security** | No `NetworkPolicy` (flat networking) | Zero-trust default-deny `NetworkPolicy` per microservice |
| **Secrets Provisioning** | Manual PowerShell script (`New-LocalSecrets.ps1`) | External Secrets Operator (ESO) syncing from cloud KMS / Vault |
| **Frontend Location** | Bound to gateway internal filesystem | Served via CDN (CloudFront/Cloudflare) or Gateway with aggressive caching |
| **CORS & Base URLs** | Hardcoded `http://localhost:8080` | Production domain (e.g., `https://hiring.company.com`) |
| **Spring Profiles** | Non-prod profiles allowing local fallback HMAC keys | Strictly enforced `SPRING_PROFILES_ACTIVE=prod` (activates production key guards) |
| **Logging & Metrics** | Local stdout / console logging | OpenTelemetry collector / Prometheus annotations / JSON log shipper |

---

## 8. Prioritized Remediation Plan

### Phase 1: Immediate CI Pipeline Enhancements (Zero Infrastructure Required)
1. **Add Manifest & Policy Testing to GitHub Actions:**
   - Add a Linux-compatible validation step in `.github/workflows/ci.yml` that runs `kubectl kustomize k8s/overlays/local` and fails on syntax or structural errors.
   - Port key checks from `Test-SecretMatrix.ps1` to bash/python or run PowerShell Core (`pwsh`) on `ubuntu-latest`.
2. **Add Multi-Stage Dockerfile Validation:**
   - Add a CI job that runs `docker build --check` or builds images using `docker/build-push-action` without pushing, verifying that every Dockerfile compiles cleanly and that secret-exclusion checks pass.
3. **Automate Container Vulnerability Scans:**
   - Integrate Trivy in GitHub Actions to scan Dockerfile base images and application dependencies for known CVEs.
4. **Clean Dirty Commit Tags:**
   - Commit the uncommitted changes in `auth-service` and `document-service` to remove `-dirty` tags from manifests.

### Phase 2: Production Kubernetes Manifest Preparation
1. **Create `k8s/overlays/production`:**
   - Define multi-replica specifications and realistic resource sizing.
   - Configure parameterized image registry prefixes using Kustomize `images`.
2. **Implement Network Policies:**
   - Create baseline `NetworkPolicy` manifests restricting database access exclusively to authorized backend services and isolating management endpoints.
3. **Add Ingress & Ingress TLS Resources:**
   - Define production `Ingress` routing external traffic to `api-gateway:8080` with automatic TLS provisioning.
4. **Transition Document Storage to S3/Blob API:**
   - Refactor `document-service` to support S3-compatible cloud object storage to eliminate `ReadWriteOnce` volume scaling bottlenecks.

### Phase 3: Production Platform & Secrets Architecture (Platform Decisions)
1. **Select Production Secrets Mechanism:**
   - Deploy `external-secrets-operator` to sync production RSA keys and database credentials from the chosen cloud provider's Secret Manager.
2. **Select Database Hosting Strategy:**
   - Finalize decision between cloud-managed PostgreSQL (AWS RDS / GCP Cloud SQL) vs. in-cluster HA operator (CloudNativePG).
3. **Establish CD & Promotion Workflow:**
   - Introduce GitOps (ArgoCD or Flux) or an automated GitHub Actions deployment workflow triggered on version tags.

---

## 9. Top Three Production Blockers Summary

Before this repository can be deployed to any production Kubernetes cluster, the following three blockers must be resolved:

1. **Complete Absence of a CI/CD Build and Publishing Pipeline:**  
   GitHub Actions currently runs tests only. It does not build container images, scan for container vulnerabilities, push to a remote registry, validate Kubernetes manifests, or execute deployment steps. There is no automated bridge between code commits and a running cluster.
2. **Single-Point-of-Failure Database and Local Storage Bindings:**  
   The core database is a single container with a local disk claim configured with `reclaimPolicy: Delete`, lacking automated backups, high availability, or point-in-time recovery. Similarly, document storage uses a single-node `ReadWriteOnce` disk volume that prevents `document-service` from scaling horizontally.
3. **No External Ingress, TLS, Network Policies, or Production Secret Provisioning:**  
   All services are internal `ClusterIP` services with zero ingress routing or TLS termination. Network traffic between pods is unconstrained. Secrets currently depend on an interactive developer PowerShell script designed solely for Docker Desktop, with no integration into a secure, automated production secrets manager.
