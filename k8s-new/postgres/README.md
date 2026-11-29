# PostgreSQL – Kubernetes Manifests

Generated from `compose.yaml` (`postgres` service). Apply them in order:

```
k8s-new/postgres/
├── 00-namespace.yaml              # Namespace: projectx
├── 01-secret.yaml                 # Reference only – Secret is auto-generated (see below)
├── 01-secret-generator-rbac.yaml  # ServiceAccount + Role + RoleBinding for the generator Job
├── 01-secret-generator-job.yaml   # One-shot Job: generates & stores the random password
├── 02-pvc.yaml                    # PersistentVolumeClaim: 10 Gi for postgres data
├── 03-configmap.yaml              # ConfigMap: notes on max_connections & initdb
├── 04-deployment.yaml             # Deployment: postgres:16-alpine, strategy Recreate
├── 05-service.yaml                # Service (ClusterIP): internal access on port 5432
└── 06-service-nodeport.yaml       # Service (NodePort): optional dev-only external access
```

## How password generation works

This mirrors the `dev-secrets` one-shot service in `compose.yaml`:

```
┌──────────────────────────────────┐
│  Job: postgres-secret-generator  │  (01-secret-generator-job.yaml)
│                                  │
│  /dev/urandom → 32-char password │
│  kubectl create secret generic   │──► Secret "postgres-credentials"
│  postgres-credentials            │        └── postgres_password (file)
└──────────────────────────────────┘                    │
                                                        │ volumeMount (read-only)
┌──────────────────────────────────┐                    │
│  Deployment: postgres            │  (04-deployment.yaml)
│                                  │◄───────────────────┘
│  initContainer: wait-for-secret  │  waits until Secret exists
│  POSTGRES_PASSWORD_FILE=         │
│    /run/secrets/postgres/        │
│    postgres_password             │
└──────────────────────────────────┘
```

**Key properties:**
- 🔐 Password is **never written to any file on disk or any manifest** — generated entirely in memory inside the Job pod
- ♻️ **Idempotent**: re-running the Job skips generation if the Secret already exists (password is NOT rotated)
- 📂 Secret is **mounted as a file** (`/run/secrets/postgres/postgres_password`, mode `0400`), exactly like `POSTGRES_PASSWORD_FILE` in compose

## Quick start

```bash
# 1. Create namespace
kubectl apply -f k8s-new/postgres/00-namespace.yaml

# 2. Create RBAC for the generator Job
kubectl apply -f k8s-new/postgres/01-secret-generator-rbac.yaml

# 3. Run the one-shot secret generator Job (creates "postgres-credentials" Secret)
kubectl apply -f k8s-new/postgres/01-secret-generator-job.yaml

# 4. Wait for the Job to complete
kubectl -n projectx wait --for=condition=complete job/postgres-secret-generator --timeout=60s

# 5. Apply remaining resources
kubectl apply -f k8s-new/postgres/02-pvc.yaml
kubectl apply -f k8s-new/postgres/03-configmap.yaml
kubectl apply -f k8s-new/postgres/04-deployment.yaml
kubectl apply -f k8s-new/postgres/05-service.yaml

# 6. Verify
kubectl -n projectx get pods,pvc,svc,secret -l app.kubernetes.io/name=postgres
```

Or apply everything at once (Kubernetes will handle ordering via the initContainer):

```bash
kubectl apply -f k8s-new/postgres/
```

## Key differences from docker-compose

| docker-compose | Kubernetes |
|---|---|
| `dev-secrets` one-shot service generates passwords | `postgres-secret-generator` Job generates password |
| `POSTGRES_PASSWORD_FILE` → file from volume mount | Same: `POSTGRES_PASSWORD_FILE=/run/secrets/postgres/postgres_password` |
| `postgres-data` named volume | PersistentVolumeClaim `postgres-data-pvc` |
| `initdb` scripts at `/docker-entrypoint-initdb.d` | Mount a ConfigMap of SQL files at the same path |
| `127.0.0.1:15432:5432` host port | NodePort `30432` (optional, dev only) |
| `data` + `db-host` Docker networks | ClusterIP Service (`postgres:5432`) |

## Notes

- **Storage**: The PVC uses the cluster's default StorageClass. Set `storageClassName` in `02-pvc.yaml` if your cluster requires a specific class.
- **InitDB scripts**: The compose stack mounts `./local-dev/docker/postgres/initdb` to seed databases (`auth_db`, `job_db`, etc.). In Kubernetes, create a ConfigMap from those SQL files and mount it at `/docker-entrypoint-initdb.d`.
- **NodePort service** (`06-service-nodeport.yaml`) is provided for developer convenience only — do **not** apply it in production.
- **initContainer RBAC**: The `wait-for-secret` initContainer also uses `postgres-secret-generator` ServiceAccount so it can query the Secret API. If you prefer not to give the Deployment pod any RBAC permissions, replace the initContainer with a simple `sleep` or remove it entirely.
