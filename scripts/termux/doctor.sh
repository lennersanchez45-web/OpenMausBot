#!/bin/sh
set -u
. "$(dirname -- "$0")/_common.sh"

fail=0
say() { printf '%s\n' "$*"; }

if omb_is_termux; then
  say "OK   Termux detected"
else
  say "WARN Not running inside Termux; this only checks the current environment"
fi

arch=$(uname -m 2>/dev/null || echo unknown)
case "$arch" in
  aarch64|arm64) say "OK   Architecture: $arch" ;;
  *) say "WARN Architecture is $arch, not ARM64 (aarch64/arm64)" ;;
esac

if major=$(omb_node_major); then
  if [ "$major" -ge 24 ] 2>/dev/null; then
    say "OK   Node $(node --version) (>= 24)"
  else
    say "FAIL Node $(node --version) is too old; Node >= 24 is required"
    fail=1
  fi
else
  say "FAIL Node not found; Node >= 24 is required"
  fail=1
fi

if command -v pnpm >/dev/null 2>&1; then
  say "OK   pnpm $(pnpm --version 2>/dev/null)"
elif command -v corepack >/dev/null 2>&1; then
  say "WARN pnpm not found, but corepack is available"
else
  say "WARN Neither pnpm nor corepack found"
fi

if [ -r /proc/meminfo ]; then
  mem_kb=$(awk '/^MemTotal:/ {print $2}' /proc/meminfo)
  [ -n "${mem_kb:-}" ] && say "INFO RAM total: $((mem_kb / 1024)) MiB"
fi

df -k "$OMB_TERMUX_ROOT" 2>/dev/null | awk 'NR==2 {printf "INFO Free space on repo filesystem: %d MiB\n", $4/1024}'

say "INFO Profile: OMB_PROFILE=$OMB_PROFILE bind=$OMB_HOST:$OMB_PORT data=$OMB_DATA_DIR"
say "INFO Disabled in profile: electron browser cua duckdb enterprise"
[ -d "$OMB_TERMUX_ROOT/node_modules" ] || say "WARN node_modules missing; run scripts/termux/install.sh"

exit "$fail"
