-- Local development only: creates the Notification Service database and its
-- login role, if they are missing. Safe to run repeatedly against an existing
-- PostgreSQL installation: it never drops, recreates, alters or grants on
-- anything that already exists, and touches no other service's database.
--
-- Names match notification-service's application.yaml defaults
-- (NOTIFICATION_DB_URL / _USERNAME / _PASSWORD):
--   database notification_db, owned by notification_user / notification_password
-- notification_password is the repository's public DEV-ONLY default, not a secret.
-- Tables are created by the service's own Flyway migrations on first start.
--
-- Run with psql as a superuser (or a role with CREATEROLE and CREATEDB),
-- connected to the maintenance database:
--   psql -h localhost -p 5432 -U postgres -d postgres -v ON_ERROR_STOP=1 -f local-dev/postgres/create-databases.sql
--
-- Requires psql (uses \gexec): CREATE DATABASE cannot run inside a DO block or
-- transaction, so the statement is generated only when the database is missing.

\set ON_ERROR_STOP on

-- 1. Login role: created only if missing; an existing role is left unchanged.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'notification_user') THEN
        CREATE ROLE notification_user LOGIN PASSWORD 'notification_password';
        RAISE NOTICE 'Created role notification_user';
    ELSE
        RAISE NOTICE 'Role notification_user already exists - left unchanged';
    END IF;
END
$$;

-- 2. Database: CREATE DATABASE is emitted only when notification_db is missing.
SELECT 'CREATE DATABASE notification_db OWNER notification_user ENCODING ''UTF8'' TEMPLATE template0'
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'notification_db')
\gexec

-- 3. Report the result. An existing notification_db is never modified; if its
--    owner is not notification_user this only warns.
DO $$
DECLARE
    current_owner text;
BEGIN
    SELECT pg_get_userbyid(datdba) INTO current_owner
    FROM pg_database WHERE datname = 'notification_db';

    IF current_owner = 'notification_user' THEN
        RAISE NOTICE 'notification_db is present and owned by notification_user';
    ELSE
        RAISE WARNING 'notification_db exists but is owned by % (expected notification_user) - left unchanged; fix manually if the service cannot migrate', current_owner;
    END IF;
END
$$;
