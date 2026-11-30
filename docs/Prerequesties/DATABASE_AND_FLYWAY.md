# PostgreSQL Databases & Flyway Migrations

PostgreSQL (`10.10.9.212:5000/postgres:16-alpine`) runs in the `projectx` namespace via [04-deployment.yaml](../../k8s-new/postgres/04-deployment.yaml) and [05-service.yaml](../../k8s-new/postgres/05-service.yaml) (`postgres:5432`).

- **Databases** must exist before the Java services start.
- **Tables & indexes** are created and migrated **automatically on startup** by each service using **Flyway** (`services/<service>/src/main/resources/db/migration/`).

---

## 1. Service Databases & Flyway Migrations

| Service | Database Name | Migration Directory | Migrations |
|---|---|---|---|
| `auth-service` | `auth_db` | `services/auth-service/src/main/resources/db/migration` | 10 |
| `job-service` | `job_db` | `services/job-service/src/main/resources/db/migration` | 21 |
| `candidate-service` | `candidate_db` | `services/candidate-service/src/main/resources/db/migration` | 7 |
| `application-service` | `application_db` | `services/application-service/src/main/resources/db/migration` | 15 |
| `document-service` | `document_db` | `services/document-service/src/main/resources/db/migration` | 3 |
| `interview-service` | `interview_db` | `services/interview-service/src/main/resources/db/migration` | 7 |
| `offer-service` | `offer_db` | `services/offer-service/src/main/resources/db/migration` | 14 |
| `notification-service` | `notification_db` | `services/notification-service/src/main/resources/db/migration` | 3 |
| `audit-service` | `audit_db` | `services/audit-service/src/main/resources/db/migration` | 1 |

*(Note: `discovery-server` and `api-gateway` are stateless and do not use a database.)*

---

## 2. Create All 9 Databases (Idempotent)

Run this once after `postgres` is `1/1 Running` in `projectx`:

```bash
kubectl -n projectx exec deploy/postgres -- sh -c '
  for db in auth_db job_db candidate_db application_db document_db interview_db offer_db notification_db audit_db; do
    psql -U postgres -d postgres -tc "SELECT 1 FROM pg_database WHERE datname = '\''$db'\''" | grep -q 1 || psql -U postgres -d postgres -c "CREATE DATABASE $db ENCODING '\''UTF8'\'';"
  done
'
```

Verify databases exist:
```bash
kubectl -n projectx exec deploy/postgres -- psql -U postgres -l
```

---

## 3. Adminer Database UI (`postgres-ui`)

[07-adminer-ui.yaml](../../k8s-new/postgres/07-adminer-ui.yaml) deploys Adminer in `projectx` (`http://pg.hd.lan` or `http://<node-ip>:30808`):
- **System:** `PostgreSQL`
- **Server:** `postgres`
- **Username:** `postgres`
- **Password:**
  ```bash
  kubectl -n projectx get secret postgres-credentials -o jsonpath='{.data.postgres_password}' | base64 -d; echo
  ```
