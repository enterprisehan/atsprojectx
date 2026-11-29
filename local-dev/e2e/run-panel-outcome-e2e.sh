#!/usr/bin/env bash
# The real interview-service relay against a really running application-service.
# Disposable only: Testcontainers PostgreSQL for both services, and a local
# application-service process on a loopback port. It connects to no shared database,
# and needs Docker. See docs/deployment/P1_PANELIST_FEEDBACK_RUNBOOK.md, section 8.8.
set -u

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
LOGS=$(mktemp -d)
echo "Logs: $LOGS"

echo "Building application-service..."
(cd "$ROOT/services/application-service" && ./mvnw -o -q -DskipTests package) > "$LOGS/build.log" 2>&1 \
    || { echo "Build failed; see $LOGS/build.log"; exit 1; }
JAR=$(ls "$ROOT"/services/application-service/target/*.jar | grep -v original | head -1)
if command -v cygpath >/dev/null 2>&1; then
    JAR=$(cygpath -m "$JAR")
fi

echo "Running the end-to-end tests..."
(cd "$ROOT/services/interview-service" && ./mvnw -o test '-Dtest=PanelOutcomeRelay*EndToEndTest' \
    "-Dpanel-outcome.e2e.application-jar=$JAR") > "$LOGS/e2e.log" 2>&1
STATUS=$?
grep -E '^\[(INFO|ERROR|WARNING)\] Tests run: [0-9]+, F[^T]*$|^\[ERROR\]   |BUILD' "$LOGS/e2e.log"
echo "Application-service output: services/interview-service/target/e2e-application-service.log"
exit $STATUS
