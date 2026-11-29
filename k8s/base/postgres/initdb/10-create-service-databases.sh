#!/bin/bash
# Local Docker development only. Run by the postgres image on the FIRST start of
# an empty data volume (never again), as the postgres superuser.
#
# Creates one database and one login role per service, with the role names the
# services' application.yaml files already default to (auth_db / auth_user, ...).
# Passwords come from the files the dev-secrets container generated; no password
# is written here or in compose.yaml. Every database is owned by its own role
# and closed to PUBLIC, so a service can connect to its own database only.
# Tables are created by each service's own Flyway (Java) or Alembic (legacy)
# migrations when the service starts.
set -euo pipefail

SECRETS=/run/secrets/talent-hiring

create_database() {
    local db="$1" role="$2" password_file="$3"
    local password
    password="$(cat "$SECRETS/$password_file")"
    psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
         -v db="$db" -v role="$role" -v password="$password" <<'SQL'
CREATE ROLE :"role" LOGIN PASSWORD :'password';
CREATE DATABASE :"db" OWNER :"role" ENCODING 'UTF8' TEMPLATE template0;
REVOKE ALL ON DATABASE :"db" FROM PUBLIC;
SQL
    echo "initdb: created database $db owned by $role"
}

create_database auth_db         auth_user         auth_db_password
create_database job_db          job_user          job_db_password
create_database candidate_db    candidate_user    candidate_db_password
create_database application_db  application_user  application_db_password
create_database document_db     document_user     document_db_password
create_database interview_db    interview_user    interview_db_password
create_database offer_db        offer_user        offer_db_password
create_database notification_db notification_user notification_db_password
create_database audit_db        audit_user        audit_db_password
# Legacy Python API (compose profile "legacy"). Its Alembic migrations create the
# pg_trgm extension, which PostgreSQL 13+ lets the database owner do.
create_database legacy_db       legacy_user       legacy_db_password
