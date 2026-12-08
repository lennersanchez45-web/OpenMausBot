# Android + Termux profile (phase 1)

This document describes the first, deliberately small step toward running this
fork headlessly on Android through Termux (ARM64, no root). It does **not**
claim that the full application already works on a phone: phase 1 adds a
documented profile, operator scripts, and platform detection with tests. A
real-device run is still required.

Upstream: `milind-soni/OpenMausBot`. This fork keeps the original code and
features; desktop-only subsystems are disabled by profile flags rather than
deleted.

## Architecture

```text
Android browser
  | http://127.0.0.1:8799  (loopback only)
  v
Node harness (server/, OMB_PROFILE=termux)
  |- bots / rooms / memory / routines / MCP / permitted tools
  |- SQLite + files under OMB_DATA_DIR (default ~/.openmausbot)
  |- AI providers: existing external APIs / OpenAI-compatible endpoints
  `- supervisor scripts in scripts/termux/
```

The harness must not be exposed directly to the internet. Any future remote
access or WhatsApp webhook needs an authenticated relay/HTTPS endpoint in
front of it.

## Compatibility matrix (summary)

| Area | Phase-1 status | Notes |
|---|---|---|
| Node harness / TypeScript | Adapt | Requires Node >= 24; verify `node:sqlite` on device |
| React web UI | Adapt | Serve locally; mobile layout/weight still to verify |
| Bots, rooms, multi-agent | Keep | Start with low concurrency on a phone |
| Memory (SQLite/files) | Keep | Must test persistence across Termux/Android kills |
| Routines/cron | Adapt | Recovery/catch-up needed; no 24/7 promise |
| MCP | Adapt | Only lightweight ARM64-compatible servers, with permissions/timeouts |
| External AI APIs | Keep | Keys stay in the existing vault/config; never commit secrets |
| Local GGUF / llama.cpp | **Not in upstream** | Future work: external process + OpenAI-compatible endpoint, model download/checksum/RAM limits |
| WhatsApp Cloud API | **Not in upstream** | Future work: official webhook via secure HTTPS relay, queue, human takeover |
| Desktop browser/CDP, CUA/host control, VM | Disable in profile | Code retained; equivalent Android capability is future work |
| DuckDB native | Disable in profile | No Android binding verified; SQLite/JS fallback needed |
| Electron | Disable in profile | Web UI replaces the desktop shell on Termux |
| `enterprise/` | Excluded from Android OSS profile | Separate proprietary/source-available licence; code is not deleted in this phase |

## Profile flags

The Termux scripts export:

```sh
OMB_PROFILE=termux
OMB_HOST=127.0.0.1
OMB_PORT=8799
OMB_DISABLE_ELECTRON=1
OMB_DISABLE_BROWSER=1
OMB_DISABLE_CUA=1
OMB_DISABLE_DUCKDB=1
OMB_DISABLE_ENTERPRISE=1
```

These flags define the intended profile. Wiring every subsystem to honour
them is incremental work; do not assume a flag already disables a subsystem
until its code path is tested.

## Scripts

```sh
sh scripts/termux/doctor.sh    # read-only checks
sh scripts/termux/install.sh   # asks before installing anything
sh scripts/termux/start.sh     # loopback server, PID/log in data dir
sh scripts/termux/status.sh
sh scripts/termux/stop.sh
sh scripts/termux/backup.sh    # tar.gz of OMB_DATA_DIR (stop server first for consistency)
```

`install.sh` is idempotent and asks for explicit confirmation before running
package-manager or dependency installs. Dependency installation uses
`--ignore-scripts` to avoid desktop/native postinstall steps (for example
Electron); some optional native features may therefore be unavailable until
they get an Android-compatible replacement.

## Licensing and naming

- Main code: Apache License 2.0 (see `LICENSE` and `NOTICE`). Keep licence
  and attribution notices when redistributing.
- `enterprise/` is **not** Apache 2.0; it is excluded from the Android OSS
  profile and must not be redistributed/hosted for third parties under the
  terms in `enterprise/LICENSE`.
- OpenMausBot/MausBot names and mascot are trademarks of their owner. A
  distributed derivative needs its own name; that naming decision is pending.
  Internal branch/profile names in this phase are descriptive only.

## Honest limits

- Node >= 24 is required by `package.json`; if Termux on the device offers an
  older Node, this profile will not run until that is resolved.
- Android can kill Termux/background processes. Wake locks, boot recovery and
  routine catch-up need on-device testing; permanent 24/7 operation is not
  promised.
- GGUF local inference and WhatsApp Business Cloud API do not exist in
  upstream today. They are planned modules, not current features.
- Phase 1 was tested on Linux x86_64 for script syntax, doctor reporting and
  platform-detection unit tests only. That does not certify Android/Termux.
