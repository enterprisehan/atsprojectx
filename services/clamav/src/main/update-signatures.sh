#!/bin/sh
# One-shot signature initialisation: the Compose "clamav-signatures" service and
# the Kubernetes init container. Runs as clamav (never root).
#
#   1. An empty signature volume is seeded from the signatures bundled in the
#      image at build time, so clamd can always start.
#   2. One freshclam run brings them up to date over HTTPS.
#   3. If that update fails (no egress, mirror rate limit, outage) the run still
#      succeeds as long as a complete database is present: clamd starts with it
#      and the freshclam sidecar keeps retrying. With no database at all it fails,
#      and clamd never starts.
set -eu

DB=/var/lib/clamav
SEED=/opt/clamav-seed

has() {
    [ -f "$DB/$1.cvd" ] || [ -f "$DB/$1.cld" ]
}

if ! has main || ! has daily; then
    echo "update-signatures: seeding $DB from the signatures bundled in the image"
    cp "$SEED"/*.cvd "$DB"/
fi

if freshclam --foreground --stdout --config-file=/etc/clamav/freshclam.conf; then
    echo "update-signatures: signatures are up to date"
else
    echo "update-signatures: WARNING: update failed; clamd will start with the signatures already present" >&2
fi

has main && has daily && has bytecode
echo "update-signatures: database complete"
