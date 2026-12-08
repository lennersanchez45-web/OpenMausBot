#!/bin/sh
set -u
. "$(dirname -- "$0")/_common.sh"

if pid=$(omb_server_pid); then
  echo "Running (pid $pid) at http://127.0.0.1:$OMB_PORT"
  echo "Data: $OMB_DATA_DIR"
  echo "Log: $OMB_LOG_FILE"
else
  echo "Not running. Start with: sh scripts/termux/start.sh"
  exit 1
fi
