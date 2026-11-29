#!/bin/sh
set -e

# Start Docker daemon in the background (requires privileged: true in K8s pod)
dockerd \
  --host=unix:///var/run/docker.sock \
  --host=tcp://127.0.0.1:2376 \
  > /var/log/dockerd.log 2>&1 &

# Wait for Docker daemon to be ready
i=0
until docker info >/dev/null 2>&1; do
  i=$((i + 1))
  if [ "$i" -ge 30 ]; then
    echo "ERROR: dockerd failed to start within 30s. Logs:" >&2
    cat /var/log/dockerd.log >&2 || true
    exit 1
  fi
  sleep 1
done

chmod 666 /var/run/docker.sock

# Drop privileges to jenkins (uid 1000) while preserving Jenkins env vars,
# ensure HOME points to /home/jenkins (not /root), and hand off to inbound-agent.
export HOME=/home/jenkins
exec setpriv --reuid=1000 --regid=1000 --init-groups /usr/local/bin/jenkins-agent "$@"

