#!/usr/bin/env bash
# Copies the Docker Compose development data (PostgreSQL databases and
# document-service files) into the local Kubernetes stack, once, in a
# controlled and verifiable way. LOCAL DEVELOPMENT ONLY.
#
#   k8s/scripts/migrate-compose-data.sh check                   read-only report (default)
#   k8s/scripts/migrate-compose-data.sh stage   [--keep-sessions] [--work-dir DIR]
#   k8s/scripts/migrate-compose-data.sh apply    --work-dir DIR --confirm docker-desktop
#   k8s/scripts/migrate-compose-data.sh rollback --work-dir DIR --confirm docker-desktop
#
# check    Compares both servers (row counts, Flyway histories, pending
#          migrations, document files) and verifies the dumps in backups/.
#          Changes nothing.
# stage    Restores the Compose databases into a throwaway, network-less
#          PostgreSQL container, applies the repository migrations the Compose
#          stack has not run yet (Compose images can be older than the cluster's),
#          proves each staged schema is identical to the cluster's, and writes
#          data-only dumps to the work directory. Unless --keep-sessions is
#          given, every refresh token is marked revoked first: Compose sessions
#          must not become valid cluster sessions (users log in again).
#          Changes neither real database.
# apply    Refuses unless every target table is empty and every schema still
#          matches the staged one. Backs up each target database, then loads
#          each one in a single transaction that also checks every foreign key
#          and identity sequence (any failure rolls that database back), copies
#          the document files and verifies row counts, data fingerprints and
#          file checksums. Flyway history, schemas, roles, grants and
#          passwords are never touched.
# rollback Empties the migrated tables again (TRUNCATE ... RESTART IDENTITY,
#          Flyway history kept) and deletes the copied document files listed in
#          the work directory. Also removes anything created in the cluster
#          after apply.
#
# Secrets: none are read or printed. Both servers are reached as "postgres"
# over the container's local socket (docker exec / kubectl exec). The work
# directory holds password and token hashes: keep it under backups/ (ignored
# by Git) and delete it when done.
#
# Testing without a cluster: TARGET_DOCKER=<container> (and TARGET_DOCS_DOCKER)
# replace the kubectl targets with Docker containers; --confirm is then "test".
set -euo pipefail
export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL='*'   # Git Bash: never rewrite /paths

REPO=$(cd "$(dirname "$0")/../.." && pwd)
KUBE_CONTEXT=${KUBE_CONTEXT:-docker-desktop}
NAMESPACE=talent-hiring
SOURCE_PG=${SOURCE_PG:-talent-hiring-postgres-1}
SOURCE_DOCS=${SOURCE_DOCS:-talent-hiring-document-service-1}
DOCS_ROOT=/app/storage
STAGING=talent-hiring-migration-staging
# The image and digest of k8s/base/postgres/statefulset.yaml.
PG_IMAGE=postgres:16.15-alpine@sha256:721873c34ceb9f8d8fc265984940dc982404c105f19ad51be9fdc5970a6080ea
DATABASES="auth_db job_db candidate_db application_db document_db interview_db offer_db notification_db"

MODE=${1:-check}
[ $# -gt 0 ] && shift
CONFIRM="" KEEP_SESSIONS=0 WORK=""
while [ $# -gt 0 ]; do
    case "$1" in
        --confirm) CONFIRM=${2:-}; shift 2 ;;
        --keep-sessions) KEEP_SESSIONS=1; shift ;;
        --work-dir) WORK=${2:-}; shift 2 ;;
        *) echo "unknown argument: $1" >&2; exit 2 ;;
    esac
done

log() { printf '%s\n' "$*"; }
die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

src() { docker exec -i "$SOURCE_PG" "$@"; }
src_docs() { docker exec -i "$SOURCE_DOCS" "$@"; }
stg() { docker exec -i "$STAGING" "$@"; }
if [ -n "${TARGET_DOCKER:-}" ]; then
    EXPECTED_CONFIRM=test
    tgt() { docker exec -i "$TARGET_DOCKER" "$@"; }
    tgt_docs() { docker exec -i "${TARGET_DOCS_DOCKER:?set TARGET_DOCS_DOCKER too}" "$@"; }
else
    EXPECTED_CONFIRM=$KUBE_CONTEXT
    tgt() { kubectl --context "$KUBE_CONTEXT" -n "$NAMESPACE" exec -i postgres-0 -c postgres -- "$@"; }
    tgt_docs() { kubectl --context "$KUBE_CONTEXT" -n "$NAMESPACE" exec -i deploy/document-service -- "$@"; }
fi

# psql through one of the functions above: $1 = function, $2 = database.
q() { local via=$1 db=$2; shift 2; "$via" psql -X -q -A -t -v ON_ERROR_STOP=1 -U postgres -d "$db" "$@"; }

USER_TABLES="from pg_stat_user_tables where relname <> 'flyway_schema_history'"
COUNTS_SQL="select coalesce(string_agg(relname || '=' || (xpath('/row/c/text()', query_to_xml(format('select count(*) c from %I.%I', schemaname, relname), false, true, '')))[1]::text, ' ' order by relname), '') $USER_TABLES"
TOTAL_SQL="select coalesce(sum((xpath('/row/c/text()', query_to_xml(format('select count(*) c from %I.%I', schemaname, relname), false, true, '')))[1]::text::bigint), 0) $USER_TABLES"
FINGERPRINT_SQL="select relname || ' ' || (xpath('/row/h/text()', query_to_xml(format('select md5(coalesce(string_agg(t::text, ''|'' order by t::text), '''')) h from %I.%I t', schemaname, relname), false, true, '')))[1]::text $USER_TABLES order by relname"
FLYWAY_SQL="select version || ':' || checksum from flyway_schema_history where success and version is not null order by installed_rank"

schema() { "$1" pg_dump -U postgres -d "$2" --schema-only --no-owner --no-privileges --no-comments | grep -vE '^(--|\\(un)?restrict )|^$' || true; }
# The schema after one dump/restore round trip through a scratch staging
# database: PostgreSQL prints some restored expressions differently (e.g.
# CHECK ... = ANY (ARRAY[...])), so only round-tripped schemas compare as text.
normalized_schema() {
    local via=$1 db=$2 scratch=norm_$3
    stg dropdb --if-exists -U postgres "$scratch" 2>/dev/null
    stg createdb -U postgres "$scratch"
    "$via" pg_dump -U postgres -d "$db" --schema-only --no-owner --no-privileges \
        | stg psql -X -q -v ON_ERROR_STOP=1 -U postgres -d "$scratch" >/dev/null
    schema stg "$scratch"
}
versions() { cut -d: -f1; }
docs_manifest() { "$1" sh -c "cd $DOCS_ROOT && find . -type f -exec sha256sum {} + | sort -k2"; }

# Runs in the same transaction as the data: refuses dangling foreign keys and
# identity sequences behind the data (the next insert would collide).
read -r -d '' INTEGRITY_SQL <<'SQL' || true
DO $integrity$
DECLARE r record; n bigint; maxv bigint; lastv bigint; called boolean;
BEGIN
  FOR r IN
    SELECT c.conname, c.conrelid::regclass AS child, c.confrelid::regclass AS parent,
           (SELECT string_agg(format('c.%I', a.attname), ',' ORDER BY k.n) FROM unnest(c.conkey) WITH ORDINALITY k(att, n)
              JOIN pg_catalog.pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = k.att) AS ccols,
           (SELECT string_agg(format('p.%I', a.attname), ',' ORDER BY k.n) FROM unnest(c.confkey) WITH ORDINALITY k(att, n)
              JOIN pg_catalog.pg_attribute a ON a.attrelid = c.confrelid AND a.attnum = k.att) AS pcols
    FROM pg_catalog.pg_constraint c WHERE c.contype = 'f'
  LOOP
    EXECUTE format('SELECT count(*) FROM %s c WHERE (%s) IS NOT NULL AND NOT EXISTS (SELECT 1 FROM %s p WHERE (%s) = (%s))',
                   r.child, r.ccols, r.parent, r.pcols, r.ccols) INTO n;
    IF n > 0 THEN RAISE EXCEPTION 'foreign key % on %: % row(s) without a parent', r.conname, r.child, n; END IF;
  END LOOP;
  FOR r IN
    SELECT d.refobjid::regclass AS tbl, a.attname, s.oid::regclass AS seq
    FROM pg_catalog.pg_depend d
    JOIN pg_catalog.pg_class s ON s.oid = d.objid AND s.relkind = 'S'
    JOIN pg_catalog.pg_attribute a ON a.attrelid = d.refobjid AND a.attnum = d.refobjsubid
    WHERE d.classid = 'pg_catalog.pg_class'::regclass AND d.refclassid = 'pg_catalog.pg_class'::regclass
      AND d.deptype IN ('a', 'i')
  LOOP
    EXECUTE format('SELECT max(%I)::bigint FROM %s', r.attname, r.tbl) INTO maxv;
    EXECUTE format('SELECT last_value, is_called FROM %s', r.seq) INTO lastv, called;
    IF maxv IS NOT NULL AND (lastv < maxv OR (lastv = maxv AND NOT called)) THEN
      RAISE EXCEPTION 'sequence % (at %) is behind %.% (max %)', r.seq, lastv, r.tbl, r.attname, maxv;
    END IF;
  END LOOP;
END
$integrity$;
SQL

read -r -d '' TRUNCATE_SQL <<'SQL' || true
DO $rollback$
DECLARE tables text;
BEGIN
  SELECT string_agg(format('%I.%I', schemaname, relname), ', ') INTO tables
  FROM pg_catalog.pg_stat_user_tables WHERE relname <> 'flyway_schema_history';
  IF tables IS NOT NULL THEN EXECUTE 'TRUNCATE ' || tables || ' RESTART IDENTITY'; END IF;
END
$rollback$;
SQL

require_confirm() {
    [ "$CONFIRM" = "$EXPECTED_CONFIRM" ] || die "$MODE changes the target: pass --confirm $EXPECTED_CONFIRM"
    [ -n "$WORK" ] && [ -f "$WORK/staged.ok" ] || die "--work-dir must be a directory written by 'stage'"
}

preflight() {
    docker inspect -f '{{.State.Running}}' "$SOURCE_PG" 2>/dev/null | grep -qx true || die "source container $SOURCE_PG is not running"
    if [ -z "${TARGET_DOCKER:-}" ]; then
        kubectl --context "$KUBE_CONTEXT" -n "$NAMESPACE" get pod postgres-0 >/dev/null || die "cannot reach postgres-0 in $KUBE_CONTEXT/$NAMESPACE"
    fi
}

cmd_check() {
    preflight
    local failed=0
    log "== Backups (pg_restore --list, in a throwaway container without network)"
    for f in "$REPO"/backups/*.dump; do
        [ -e "$f" ] || { log "   none found"; break; }
        if docker run --rm -i --network none "$PG_IMAGE" pg_restore --list < "$f" >/dev/null 2>&1; then
            log "   OK   $(basename "$f") ($(wc -c < "$f") bytes)"
        else
            log "   FAIL $(basename "$f") is not a readable custom-format dump"; failed=1
        fi
    done
    log "== Databases (rows outside flyway_schema_history)"
    for db in $DATABASES; do
        local s t sv tv pending common
        s=$(q src "$db" -c "$TOTAL_SQL"); t=$(q tgt "$db" -c "$TOTAL_SQL")
        sv=$(q src "$db" -c "$FLYWAY_SQL"); tv=$(q tgt "$db" -c "$FLYWAY_SQL")
        pending=$(comm -13 <(versions <<<"$sv" | sort) <(versions <<<"$tv" | sort) | sort -n | tr '\n' ' ')
        common=$(comm -12 <(sort <<<"$sv") <(sort <<<"$tv") | wc -l)
        log "   $db: compose rows=$s, cluster rows=$t, flyway compose=$(wc -l <<<"$sv") cluster=$(wc -l <<<"$tv") same-checksum=$common, pending for staging: ${pending:-none}"
        [ -n "$(comm -23 <(versions <<<"$sv" | sort) <(versions <<<"$tv" | sort))" ] && { log "      FAIL compose has migrations the cluster lacks"; failed=1; }
        [ "$t" != 0 ] && log "      NOTE cluster database is not empty: apply will refuse"
    done
    local sl tl
    sl=$(q src legacy_db -c "$FINGERPRINT_SQL" 2>/dev/null || true); tl=$(q tgt legacy_db -c "$FINGERPRINT_SQL" 2>/dev/null || true)
    if [ "$sl" = "$tl" ]; then log "   legacy_db: identical in both (Alembic seed only), not migrated"
    else log "   legacy_db: DIFFERS, not handled by this script"; fi
    log "== Document files"
    log "   compose: $(docs_manifest src_docs | grep -c . || true) file(s), cluster: $(docs_manifest tgt_docs | grep -c . || true) file(s)"
    [ $failed = 0 ] && log "check: OK" || die "check found problems (see above)"
}

cmd_stage() {
    preflight
    WORK=${WORK:-$REPO/backups/migration-$(date +%Y%m%d-%H%M%S)}
    mkdir -p "$WORK"; chmod 700 "$WORK" 2>/dev/null || true
    rm -f "$WORK/staged.ok"
    if docker inspect "$STAGING" >/dev/null 2>&1; then
        docker inspect -f '{{index .Config.Labels "talent-hiring.purpose"}}' "$STAGING" | grep -qx migration-staging \
            || die "a container named $STAGING exists that this script did not create"
        docker rm -f "$STAGING" >/dev/null
    fi
    log "== Staging container $STAGING (no network, removed at the end)"
    docker run -d --name "$STAGING" --label talent-hiring.purpose=migration-staging --network none \
        -e POSTGRES_HOST_AUTH_METHOD=trust "$PG_IMAGE" >/dev/null
    trap 'docker rm -f "$STAGING" >/dev/null 2>&1 || true' EXIT
    for _ in $(seq 60); do stg pg_isready -q -h 127.0.0.1 -U postgres && break; sleep 1; done
    stg pg_isready -q -h 127.0.0.1 -U postgres || die "staging PostgreSQL did not start"

    for db in $DATABASES; do
        local svc=${db%_db}-service sv tv
        log "-- $db"
        stg createdb -U postgres "$db"
        src pg_dump -U postgres -d "$db" -Fc | stg pg_restore -U postgres -d "$db" --no-owner --no-privileges --exit-on-error
        sv=$(q stg "$db" -c "$FLYWAY_SQL"); tv=$(q tgt "$db" -c "$FLYWAY_SQL")
        [ -z "$(comm -23 <(versions <<<"$sv" | sort) <(versions <<<"$tv" | sort))" ] || die "$db: compose has migrations the cluster lacks"
        for v in $(comm -13 <(versions <<<"$sv" | sort) <(versions <<<"$tv" | sort) | sort -n); do
            local file
            file=$(ls "$REPO/services/$svc/src/main/resources/db/migration/V${v}__"*.sql 2>/dev/null | head -1)
            [ -n "$file" ] || die "$db: migration V$v not found in services/$svc"
            log "   applying $(basename "$file")"
            stg psql -X -q -v ON_ERROR_STOP=1 --single-transaction -U postgres -d "$db" < "$file" >/dev/null
        done
        if [ "$db" = auth_db ] && [ $KEEP_SESSIONS = 0 ]; then
            log "   revoking $(q stg "$db" -c 'update refresh_tokens set revoked_at = now() where revoked_at is null returning 1' | grep -c . || true) live refresh token(s)"
        fi
        normalized_schema stg "$db" staged > "$WORK/$db.staged-schema.sql"
        normalized_schema tgt "$db" cluster > "$WORK/$db.cluster-normalized-schema.sql"
        if ! diff -q "$WORK/$db.staged-schema.sql" "$WORK/$db.cluster-normalized-schema.sql" >/dev/null; then
            diff "$WORK/$db.staged-schema.sql" "$WORK/$db.cluster-normalized-schema.sql" | head -40 >&2 || true
            die "$db: staged schema differs from the cluster's (see above); nothing was written to the cluster"
        fi
        # What apply compares the cluster against: unchanged since this check.
        schema tgt "$db" > "$WORK/$db.schema.sql"
        stg pg_dump -U postgres -d "$db" --data-only --disable-triggers --no-owner --no-privileges \
            --exclude-table=public.flyway_schema_history > "$WORK/$db.data.sql"
        q stg "$db" -c "$FINGERPRINT_SQL" > "$WORK/$db.fingerprint"
        q stg "$db" -c "$COUNTS_SQL" > "$WORK/$db.counts"
        log "   schema identical to the cluster; rows: $(cat "$WORK/$db.counts")"
    done
    docs_manifest src_docs > "$WORK/documents.sha256"
    log "-- documents: $(grep -c . "$WORK/documents.sha256" || true) file(s) listed"
    touch "$WORK/staged.ok"
    log "stage: OK. Review, then: $0 apply --work-dir \"$WORK\" --confirm $EXPECTED_CONFIRM"
}

cmd_apply() {
    require_confirm; preflight
    log "== Preconditions"
    for db in $DATABASES; do
        [ "$(q tgt "$db" -c "$TOTAL_SQL")" = 0 ] || die "$db: cluster tables are not empty; nothing was changed"
        diff -q "$WORK/$db.schema.sql" <(schema tgt "$db") >/dev/null || die "$db: cluster schema changed since stage; run stage again"
    done
    [ -z "$(docs_manifest tgt_docs)" ] || die "cluster document storage is not empty; nothing was changed"
    log "   all target tables and document storage empty; schemas match"

    log "== Backup of the cluster databases before loading: $WORK/cluster-before/"
    mkdir -p "$WORK/cluster-before"
    for db in $DATABASES; do
        tgt pg_dump -U postgres -d "$db" -Fc > "$WORK/cluster-before/$db.dump"
        docker run --rm -i --network none "$PG_IMAGE" pg_restore --list < "$WORK/cluster-before/$db.dump" >/dev/null \
            || die "$db: backup is not readable; stopped before loading anything"
    done

    log "== Load (one transaction per database, with integrity checks)"
    for db in $DATABASES; do
        { cat "$WORK/$db.data.sql"; printf '\n%s\n' "$INTEGRITY_SQL"; } \
            | tgt psql -X -q -v ON_ERROR_STOP=1 --single-transaction -U postgres -d "$db" >/dev/null \
            || die "$db: load failed and was rolled back; databases loaded before it stay loaded (use rollback)"
        [ "$(q tgt "$db" -c "$FINGERPRINT_SQL")" = "$(cat "$WORK/$db.fingerprint")" ] || die "$db: data fingerprint differs after load"
        log "   $db: $(q tgt "$db" -c "$COUNTS_SQL")"
    done

    log "== Document files"
    if [ -s "$WORK/documents.sha256" ]; then
        src_docs tar -C "$DOCS_ROOT" -cf - . | tgt_docs tar -C "$DOCS_ROOT" -xf - --no-same-owner --no-same-permissions
        diff -q "$WORK/documents.sha256" <(docs_manifest tgt_docs) >/dev/null || die "document checksums differ after copy"
    fi
    log "   $(grep -c . "$WORK/documents.sha256" || true) file(s) copied, checksums identical"
    log "apply: OK"
}

cmd_rollback() {
    require_confirm; preflight
    for db in $DATABASES; do
        printf '%s\n' "$TRUNCATE_SQL" | tgt psql -X -q -v ON_ERROR_STOP=1 --single-transaction -U postgres -d "$db" >/dev/null
        log "   $db: emptied ($(q tgt "$db" -c "$TOTAL_SQL") rows left)"
    done
    if [ -s "$WORK/documents.sha256" ]; then
        awk '{ sub(/^[0-9a-f]+  /, ""); printf "%s%c", $0, 0 }' "$WORK/documents.sha256" \
            | tgt_docs sh -c "cd $DOCS_ROOT && xargs -0 -r rm -f --"
        log "   copied document files removed"
    fi
    log "rollback: OK"
}

case "$MODE" in
    check) cmd_check ;;
    stage) cmd_stage ;;
    apply) cmd_apply ;;
    rollback) cmd_rollback ;;
    *) sed -n '2,12p' "$0"; exit 2 ;;
esac
