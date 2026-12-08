#!/bin/sh
set -eu
. "$(dirname -- "$0")/_common.sh"

if omb_server_pid >/dev/null; then
  echo "Server is running; stop it first for a consistent backup:" >&2
  echo "  sh scripts/termux/stop.sh" >&2
  exit 1
fi
[ -d "$OMB_DATA_DIR" ] || { echo "Data directory not found: $OMB_DATA_DIR" >&2; exit 1; }

stamp=$(date +%Y%m%d-%H%M%S)
out=${1:-"$HOME/openmausbot-backup-$stamp.tar.gz"}
parent=$(dirname -- "$OMB_DATA_DIR")
base=$(basename -- "$OMB_DATA_DIR")
tar -czf "$out" -C "$parent" "$base"
chmod 600 "$out" 2>/dev/null || true
echo "Backup written: $out"
echo "It may contain credentials/memory. Keep it private."
