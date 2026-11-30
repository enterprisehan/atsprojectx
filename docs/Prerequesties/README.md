# Deployment Prerequisites (`projectx` on Kubernetes)

This folder documents every infrastructure, registry, database, secret, JWT keypair, and Jenkins prerequisite required to deploy and run the Talent Hiring (`atsprojectx`) platform on Kubernetes (`k8s-new/`).

## Guides in This Folder
- [SECRETS_AND_JWT_KEYS.md](./SECRETS_AND_JWT_KEYS.md) — All Kubernetes `Secret` objects, environment variables, HMAC secrets, and the 6 RSA 2048-bit keypairs.
- [DATABASE_AND_FLYWAY.md](./DATABASE_AND_FLYWAY.md) — PostgreSQL setup, the 9 service databases, Flyway auto-migrations, and Adminer UI.

---

## End-to-End Prerequisite Checklist

### 1. Cluster, Storage & Node Setup
- **StorageClass `mini-sc`:** `kubernetes.io/no-provisioner`, `reclaimPolicy: Retain`, `volumeBindingMode: Immediate` ([minikube-sc.yaml](../../k8s-new/minikube-sc.yaml)).
- **Node host directories** (on the Kubernetes node scheduling the workloads):
  - `/database` — PostgreSQL data PV ([02-pv.yaml](../../k8s-new/postgres/02-pv.yaml))
  - `/container/jenkins` — Jenkins controller home PV ([01-pv-pvc.yaml](../../k8s-new/jenkins/01-pv-pvc.yaml))
  - `/container/docs` — `document-service` file storage PV ([document-storage-pv-pvc.yaml](../../k8s-new/document-storage-pv-pvc.yaml)), owned by non-root `app` (`uid 100`, `gid 101`, mode `750`):
    ```bash
    sudo mkdir -p /container/docs && sudo chown 100:101 /container/docs && sudo chmod 750 /container/docs
    ```
- **Insecure private registry (`10.10.9.212:5000`):** Configured in containerd on every Kubernetes node (and in `/etc/docker/daemon.json` inside `jenkins/custom-agent:latest`).
- **DNS, HAProxy & Wildcard TLS (`*.hd.lan`):**
  - `dnsmasq` resolves `*.hd.lan` → `10.10.9.212`.
  - HAProxy (`10.10.9.212`) terminates TLS on `:443` with `/etc/haproxy/certs/hd-lan.pem` (`*.hd.lan` signed by your local Root CA `hd-lan-ca.crt`), redirects `:80` → `:443`, and forwards to Kubernetes NGINX Ingress (`:80`) with `X-Forwarded-Proto: https`.
  - Client machines trust `hd-lan-ca.crt` in `Trusted Root Certification Authorities` so `Secure` auth cookies work over `https://atsapp.hd.lan`.

### 2. Images Required in Private Registry (`10.10.9.212:5000`)
| Image | Used By |
|---|---|
| `10.10.9.212:5000/jenkins:2.580.3` | Jenkins controller ([05-deployment.yaml](../../k8s-new/jenkins/05-deployment.yaml)) |
| `10.10.9.212:5000/jenkins/custom-agent:latest` | All 12 Jenkins pipelines ([agent-image/Dockerfile](../../k8s-new/jenkins/agent-image/Dockerfile)) & `services-secret-generator` |
| `10.10.9.212:5000/eclipse-temurin:21-jre-alpine` | All 11 Java service Dockerfiles |
| `10.10.9.212:5000/node:20-alpine` | Frontend build stage ([frontend/Dockerfile](../../frontend/Dockerfile)) |
| `nginx:alpine` | Frontend runtime image ([frontend/Dockerfile](../../frontend/Dockerfile)) |
| `10.10.9.212:5000/postgres:16-alpine` | PostgreSQL ([04-deployment.yaml](../../k8s-new/postgres/04-deployment.yaml)) |
| `10.10.9.212:5000/kubectl:v1` | Secret generator Jobs & Postgres `wait-for-secret` initContainer |
| `10.10.9.212:5000/adminer:latest` | Optional Postgres UI ([07-adminer-ui.yaml](../../k8s-new/postgres/07-adminer-ui.yaml)) |

### 3. PostgreSQL & Databases (`projectx` namespace)
1. Apply `k8s-new/postgres/` (`00-namespace.yaml` → `05-service.yaml`, plus `07-adminer-ui.yaml` if needed).
2. Create the 9 service databases (`auth_db`, `job_db`, `candidate_db`, `application_db`, `document_db`, `interview_db`, `offer_db`, `notification_db`, `audit_db`) — see [DATABASE_AND_FLYWAY.md](./DATABASE_AND_FLYWAY.md).

### 4. Secrets & RSA Keypairs (`projectx` namespace)
Run the two idempotent secret-generator Jobs after `postgres-credentials` exists:
```bash
kubectl apply -f k8s-new/discovery-secret-generator-job.yaml
kubectl -n projectx wait --for=condition=complete job/discovery-secret-generator --timeout=60s

kubectl apply -f k8s-new/services-secret-generator-job.yaml
kubectl -n projectx wait --for=condition=complete job/services-secret-generator --timeout=120s
```
See [SECRETS_AND_JWT_KEYS.md](./SECRETS_AND_JWT_KEYS.md) for the full key and environment variable inventory.

### 5. Jenkins Controller, Plugins, Credentials & RBAC (`jenkins` namespace)
- **Manifests:** Apply `k8s-new/jenkins/00-namespace.yaml` through `06-service.yaml` ([02-rbac.yaml](../../k8s-new/jenkins/02-rbac.yaml) grants deploy permissions in `projectx` including PVCs and cluster-level PVs).
- **Required Plugins:** `configuration-as-code`, `kubernetes`, `job-dsl`, `workflow-aggregator`, `git`, `github`, `junit`, `timestamper`.
- **GitHub Credential:** Create `Username with password` credential with ID **`github-pat`** in Jenkins Global Credentials.
- **JCasC:** [04-configmap-casc.yaml](../../k8s-new/jenkins/04-configmap-casc.yaml) auto-provisions `frontend-deploy` and all 11 Java service pipelines from branch `development`.

### 6. Pipeline Deployment Order & Initial User Bootstrap
1. Deploy **`discovery-server`** first and wait until `1/1 Running`.
2. Deploy backend services: `auth-service`, `audit-service`, `notification-service`, `job-service`, `candidate-service`, `application-service`, `document-service`, `interview-service`, `offer-service`.
3. Deploy **`api-gateway`**, then **`frontend-deploy`**.
4. Bootstrap the first `MANAGEMENT` user (there is no hardcoded default user in `auth_db`):
   ```bash
   curl -k -X POST https://atsapp.hd.lan/api/v1/auth/signup-onetime \
     -H "Content-Type: application/json" \
     -d '{"tenantId":"default","username":"admin","password":"ChangeMe@123","name":"Admin User","email":"admin@hd.lan"}'

   # Mark verified if SMTP/Mailpit is not deployed:
   kubectl -n projectx exec deploy/postgres -- psql -U postgres -d auth_db \
     -c "UPDATE users SET is_verified = true WHERE username = 'admin';"
   ```

