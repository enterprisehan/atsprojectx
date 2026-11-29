# Java Services – CI/CD Flow & Jenkins Agent Pod Guide

This document covers the Maven + Docker Jenkins pipelines for all 11 Java services under `services/`, the runtime service dependency flow, and the Docker images/binaries required on Jenkins Kubernetes agent pods.

---

## 1. Java Services & Pipeline Inventory

| Service | Pipeline (`Jenkinsfile`) | Service Port | Database (`postgres`) | Notes |
|---|---|---|---|---|
| `discovery-server` | [`services/discovery-server/Jenkinsfile`](../services/discovery-server/Jenkinsfile) | `8761` | — | Eureka service registry |
| `auth-service` | [`services/auth-service/Jenkinsfile`](../services/auth-service/Jenkinsfile) | `8081` | `auth_db` | Auth, JWT issuance, Mailpit SMTP |
| `job-service` | [`services/job-service/Jenkinsfile`](../services/job-service/Jenkinsfile) | `8082` | `job_db` | Job postings & workflow reference data |
| `candidate-service` | [`services/candidate-service/Jenkinsfile`](../services/candidate-service/Jenkinsfile) | `8083` | `candidate_db` | Candidate profiles |
| `application-service` | [`services/application-service/Jenkinsfile`](../services/application-service/Jenkinsfile) | `8084` | `application_db` | Applications & stage transitions |
| `document-service` | [`services/document-service/Jenkinsfile`](../services/document-service/Jenkinsfile) | `8085` | `document_db` | Resume/document storage (+ ClamAV) |
| `interview-service` | [`services/interview-service/Jenkinsfile`](../services/interview-service/Jenkinsfile) | `8086` | `interview_db` | Interview scheduling & feedback |
| `offer-service` | [`services/offer-service/Jenkinsfile`](../services/offer-service/Jenkinsfile) | `8087` | `offer_db` | Offer generation & approvals |
| `notification-service` | [`services/notification-service/Jenkinsfile`](../services/notification-service/Jenkinsfile) | `8089` | `notification_db` | Email dispatch via SMTP |
| `audit-service` | [`services/audit-service/Jenkinsfile`](../services/audit-service/Jenkinsfile) | `8092` | `audit_db` | Centralized audit event store |
| `api-gateway` | [`services/api-gateway/Jenkinsfile`](../services/api-gateway/Jenkinsfile) | `8080` | — | Public entry point; Docker build also uses `--build-context frontend-src=frontend` |

*(Non-Java services in `services/`: `ai-service` [Python, port `8088`] and `clamav` [malware scanner].)*

---

## 2. Services Flow

### A. Build & Release Flow (Jenkins on `http://jenkins.hd.lan`)

```
Git Push / Manual Trigger
        │
        ▼
Jenkins Controller (jenkins namespace)
        │  spawns Kubernetes Agent Pod
        ▼
┌──────────────────────────────────────────────────────────┐
│ Agent Pod                                                │
│  1. jnlp   → checkout scm                                │
│  2. maven  → ./mvnw -B -ntp clean verify                 │
│              (or -Dmaven.test.skip=true package)         │
│              + publishes surefire JUnit XML reports      │
│  3. docker → DOCKER_BUILDKIT=1 docker build              │
│              (api-gateway adds --build-context           │
│               frontend-src=frontend)                     │
│           → docker push 192.168.1.7:5000/<service>:<tag> │
│                         192.168.1.7:5000/<service>:latest│
└──────────────────────────────────────────────────────────┘
```

### B. Runtime Architecture Flow (`projectx` namespace)

```
Browser (http://atsapp.hd.lan)
        │
        ▼
HAProxy (:80) ──► Nginx Ingress Controller ──► frontend (:80)
                                                    │
                                    /api/* proxy    │
                                                    ▼
                                             api-gateway (:8080)
                                               │           │
                     service lookup (Eureka)   │           │ routes to services
                                               ▼           ▼
                                  discovery-server (:8761) │
                                                           │
        ┌──────────────┬──────────────┬──────────────┬─────┴─────────┬──────────────┐
        ▼              ▼              ▼              ▼               ▼              ▼
  auth-service   job-service   candidate-svc  application-svc  document-svc  interview-svc
     (:8081)       (:8082)        (:8083)         (:8084)         (:8085)       (:8086)
        │              │              │              │               │              │
        └──────────────┴──────────────┴──────────────┴───────┬───────┴──────────────┘
                                                             │
                        ┌────────────────┬───────────────────┤
                        ▼                ▼                   ▼
                  offer-service   notification-svc     audit-service
                     (:8087)          (:8089)             (:8092)
                        │                │                   │
                        └────────────────┴───────────────────┴──► postgres (:5432)
```

---

## 3. Jenkins Agent Pod Docker Image & Required Binaries

All pipelines (`frontend-deploy` + all 11 Java services) use a **single-container** Kubernetes agent pod (`jnlp`) built from [`k8s-new/jenkins/agent-image/Dockerfile`](./jenkins/agent-image/Dockerfile) and pushed to `192.168.1.7:5000/jenkins/custom-agent:latest`.

### Installed Binaries Inside `custom-agent`

| Binary / Tool | Version / Source | Purpose |
|---|---|---|
| `jenkins-agent` + `java` (JDK 21) + `git` | `jenkins/inbound-agent:latest-jdk21` | Connects pod to Jenkins, runs `checkout scm`, compiles Java 21 |
| `mvn` | Apache Maven `3.9.9` | Runs `./mvnw clean verify` / `package` |
| `docker` + `dockerd` + `buildx` | Docker CE + Buildx plugin | Runs background `dockerd` (with `192.168.1.7:5000` in `/etc/docker/daemon.json`), `docker build`, `docker push`, and Testcontainers |
| `helm` | Helm `v3.16.4` | Runs `helm lint` and `helm upgrade --install` into `projectx` |
| `kubectl` | `v1.31.4` | Kubernetes CLI for debugging / rollout checks |

### Build & Push `custom-agent` to Local Registry (`192.168.1.7:5000`)

Run once on a machine with internet access:

```bash
docker build -t 192.168.1.7:5000/jenkins/custom-agent:latest k8s-new/jenkins/agent-image
docker push 192.168.1.7:5000/jenkins/custom-agent:latest
```

> **Note on Service Dockerfiles:** During `docker build`, the service Dockerfiles also pull base images `node:20-alpine` (for `api-gateway`), `eclipse-temurin:21-jdk-noble`, and `eclipse-temurin:21-jre-noble`. If your cluster is air-gapped, mirror those into `192.168.1.7:5000` and pass `--build-arg JDK_IMAGE=... --build-arg JRE_IMAGE=...`.

### Creating Jobs in Jenkins (`http://jenkins.hd.lan`)

All 11 Java services live in the single `talenthiring-java` monorepo on the `development` branch, with each pipeline at `services/<service-name>/Jenkinsfile`.

[`k8s-new/jenkins/04-configmap-casc.yaml`](./jenkins/04-configmap-casc.yaml) auto-provisions all 11 pipeline jobs (`api-gateway`, `application-service`, `audit-service`, `auth-service`, `candidate-service`, `discovery-server`, `document-service`, `interview-service`, `job-service`, `notification-service`, `offer-service`) plus `frontend-deploy`:
- **Repository URL:** `https://github.com/your-org/talenthiring-java.git` *(update `your-org` to your GitHub org/user)*
- **Branch:** `*/development`
- **Script Path:** `services/<service-name>/Jenkinsfile`
- **Path Filtering (`includedRegions`):** `services/<service-name>/.*` (plus `frontend/.*` for `api-gateway`) with `githubPush()` trigger — pushing a change to one service only triggers that service's job.

Each pipeline includes:
- `SKIP_TESTS` (`false` by default) — runs `./mvnw -B -ntp clean verify` inside `services/<service-name>` with `DOCKER_HOST=tcp://localhost:2376` so Testcontainers tests work against the `docker:dind` sidecar.
- `JRE_IMAGE` (`192.168.1.7:5000/eclipse-temurin:21-jre-alpine` by default) — passed as `--build-arg JRE_IMAGE=...` to `docker build` so the runtime container uses a minimal Alpine JRE.

