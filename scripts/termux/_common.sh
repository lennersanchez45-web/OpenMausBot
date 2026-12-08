#!/bin/sh
# Shared settings for the Termux profile scripts. Sourced, not executed.

OMB_TERMUX_ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
OMB_DATA_DIR=${OMB_DATA_DIR:-"$HOME/.openmausbot"}
OMB_PORT=${OMB_PORT:-8799}
OMB_HOST=127.0.0.1
OMB_PID_FILE="$OMB_DATA_DIR/termux-server.pid"
OMB_LOG_FILE="$OMB_DATA_DIR/termux-server.log"

export OMB_DATA_DIR OMB_PORT OMB_HOST
export OMB_PROFILE=termux
export OMB_DISABLE_ELECTRON=1
export OMB_DISABLE_BROWSER=1
export OMB_DISABLE_CUA=1
export OMB_DISABLE_DUCKDB=1
export OMB_DISABLE_ENTERPRISE=1

omb_is_termux() {
  [ -n "${TERMUX_VERSION:-}" ] && return 0
  case "${PREFIX:-}" in *com.termux*) return 0 ;; esac
  case "${HOME:-}" in *com.termux*) return 0 ;; esac
  return 1
}

omb_node_major() {
  command -v node >/dev/null 2>&1 || return 1
  node -p 'process.versions.node.split(".")[0]' 2>/dev/null
}

omb_server_pid() {
  [ -f "$OMB_PID_FILE" ] || return 1
  pid=$(cat "$OMB_PID_FILE" 2>/dev/null) || return 1
  case "$pid" in ''|*[!0-9]*) return 1 ;; esac
  kill -0 "$pid" 2>/dev/null || return 1
  printf '%s\n' "$pid"
}
