#!/bin/sh
set -eu
. "$(dirname -- "$0")/_common.sh"

confirm() {
  if [ "${OMB_TERMUX_ASSUME_YES:-}" = "1" ]; then return 0; fi
  printf '%s [y/N] ' "$1"
  read -r answer || return 1
  case "$answer" in y|Y|yes|YES) return 0 ;; *) return 1 ;; esac
}

sh "$(dirname -- "$0")/doctor.sh" || true

if omb_is_termux && ! command -v node >/dev/null 2>&1; then
  if confirm "Install Node.js and git with Termux pkg?"; then
    pkg install -y nodejs-lts git
  else
    echo "Skipped package installation. Node >= 24 is required." >&2
    exit 1
  fi
fi

major=$(omb_node_major || echo 0)
if [ "$major" -lt 24 ] 2>/dev/null; then
  echo "Node >= 24 is required (found: $(node --version 2>/dev/null || echo none))." >&2
  echo "Update Node in Termux first; this script will not force an unsupported runtime." >&2
  exit 1
fi

if ! command -v pnpm >/dev/null 2>&1; then
  if command -v corepack >/dev/null 2>&1 && confirm "Enable pnpm 10.33.0 through corepack?"; then
    corepack enable
    corepack prepare pnpm@10.33.0 --activate
  else
    echo "pnpm is required. Install it, then re-run this script." >&2
    exit 1
  fi
fi

mkdir -p "$OMB_DATA_DIR"
chmod 700 "$OMB_DATA_DIR" 2>/dev/null || true

cd "$OMB_TERMUX_ROOT"
if confirm "Install project dependencies with pnpm (desktop/native postinstall scripts skipped)?"; then
  pnpm install --frozen-lockfile --ignore-scripts
else
  echo "Skipped dependency installation."
fi

echo "Done. Start with: sh scripts/termux/start.sh"
echo "Then open http://127.0.0.1:$OMB_PORT on the phone."
