#!/bin/sh
set -eu
. "$(dirname -- "$0")/_common.sh"

if ! pid=$(omb_server_pid); then
  rm -f "$OMB_PID_FILE"
  echo "Not running."
  exit 0
fi

kill "$pid" 2>/dev/null || true
i=0
while kill -0 "$pid" 2>/dev/null && [ "$i" -lt 10 ]; do
  sleep 1
  i=$((i + 1))
done
if kill -0 "$pid" 2>/dev/null; then
  echo "Still running after 10s (pid $pid); not force-killing. Check $OMB_LOG_FILE" >&2
  exit 1
fi
rm -f "$OMB_PID_FILE"
echo "Stopped (pid $pid)."
