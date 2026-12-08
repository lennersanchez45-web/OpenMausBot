#!/bin/sh
set -eu
. "$(dirname -- "$0")/_common.sh"

if pid=$(omb_server_pid); then
  echo "Already running (pid $pid) at http://127.0.0.1:$OMB_PORT"
  exit 0
fi
rm -f "$OMB_PID_FILE"

major=$(omb_node_major || echo 0)
if [ "$major" -lt 24 ] 2>/dev/null; then
  echo "Node >= 24 is required (found: $(node --version 2>/dev/null || echo none))." >&2
  exit 1
fi
[ -d "$OMB_TERMUX_ROOT/node_modules" ] || echo "Warning: node_modules missing; run scripts/termux/install.sh first." >&2

mkdir -p "$OMB_DATA_DIR"
chmod 700 "$OMB_DATA_DIR" 2>/dev/null || true
cd "$OMB_TERMUX_ROOT"

nohup node --experimental-strip-types server/openmausbot.ts serve \
  --port "$OMB_PORT" --data-dir "$OMB_DATA_DIR" >>"$OMB_LOG_FILE" 2>&1 &
pid=$!
printf '%s\n' "$pid" >"$OMB_PID_FILE"

sleep 2
if kill -0 "$pid" 2>/dev/null; then
  echo "Started (pid $pid). Open http://127.0.0.1:$OMB_PORT on the phone."
  echo "Log: $OMB_LOG_FILE"
else
  rm -f "$OMB_PID_FILE"
  echo "Server exited during startup. Last log lines:" >&2
  tail -n 30 "$OMB_LOG_FILE" >&2 2>/dev/null || true
  exit 1
fi
