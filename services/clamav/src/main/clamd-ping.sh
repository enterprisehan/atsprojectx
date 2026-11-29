#!/bin/sh
# Health check: clamd answers PING with PONG. 127.0.0.1, not localhost: in this
# image localhost resolves to ::1 while clamd listens on IPv4 (TCPAddr 0.0.0.0).
# Used by the image HEALTHCHECK, Compose and the Kubernetes probes.
set -eu
[ "$(printf 'zPING\0' | nc -w 5 127.0.0.1 3310 | tr -d '\000')" = "PONG" ]
