# OpenMausBot on Android with Termux

OpenMausBot's server is plain Node.js: it serves the whole web UI, so the desktop
app is not needed to run it. This page covers running it on an Android phone
under [Termux](https://termux.dev): ARM64, no root, no VPS, no computer.

Status: the server boots and serves the panel on Termux. Some desktop-only
features are unavailable, listed below.

## What works, what doesn't

| Area | On Termux | Notes |
|---|---|---|
| Web panel, chats, bots, memory | Works | Served at `http://127.0.0.1:8799` |
| SQLite storage (`node:sqlite`) | Works | Built into Node, no native build |
| Image thumbnails (`@resvg/resvg-js`) | Works | Publishes an `android-arm64` binary |
| Skills, routines, approvals, MCP | Works | Pure Node |
| Agent engines (Claude, Codex, Gemini, ACP…) | Depends | Each engine needs its own CLI installed in Termux |
| Data analysis (DuckDB) | Not available | DuckDB ships no Android binding; the rest of the server runs without it |
| Desktop computer control (screen, mouse) | Not available | Desktop CUA driver |
| Bundled Chrome for browser automation | Untested | The project already maps Android to the statically linked musl build |
| `openmausbot service install` | Not available | Android has no systemd; use the Termux launcher below |
| Tailscale / cloudflared tunnels | Not available | Neither binary runs unrooted on Android; use `--relay` or your own HTTPS |

## Install

```bash
pkg install -y git
git clone https://github.com/lennersanchez45-web/OpenMausBot
cd OpenMausBot
bash scripts/termux/install.sh
```

The installer checks for ARM64, installs Node.js from the Termux repositories
(26.x, the server needs 24 or more), installs the `openmausbot` package, and
puts three launchers in `$PREFIX/bin`:

- `omb-termux-start` — runs the server with a wake lock and restarts it if it stops
- `omb-termux-doctor` — checks Node, SQLite, resvg, DuckDB and disk space
- `~/.termux/boot/omb-boot.sh` — starts the server when the phone boots (Termux:Boot)

## Run

```bash
omb-termux-doctor     # first, to see what the phone has
omb-termux-start      # then open http://127.0.0.1:8799 in the phone's browser
```

Options, all optional:

```bash
OMB_PORT=9000 omb-termux-start        # another port
OMB_LAN=1 omb-termux-start            # also reachable from the local network
OMB_RELAY=1 omb-termux-start          # phones through the MausBot relay
OMB_DATA_DIR=~/omb-data omb-termux-start
```

Logs go to `~/.openmausbot/logs/server.log`.

## Keep it running

Android stops background processes aggressively. Three things help, and the
launcher does the first two for you:

1. **Wake lock** — `termux-wake-lock` (needs `pkg install termux-api`), held while
   the server runs.
2. **Restart on failure** — the launcher restarts the server with a backoff that
   grows from 5 seconds to one minute.
3. **Battery optimisation** — exempt Termux in Android's settings
   (*Settings → Apps → Termux → Battery → Unrestricted*). Without this, Android can
   stop the server after a while even with a wake lock.

At boot, install [Termux:Boot](https://wiki.termux.com/wiki/Termux:Boot), open
Termux once after installing it, and the script the installer placed in
`~/.termux/boot/` starts the server.

## Reach it from another device

- **Same Wi-Fi**: `OMB_LAN=1 omb-termux-start`, then `http://<phone-ip>:8799`.
- **Anywhere**: `OMB_RELAY=1 omb-termux-start` with a MausBot account, or put your
  own HTTPS proxy in front and pass `--public-url`. The relay is end-to-end
  encrypted; the phone still needs internet, because the browser has to reach it.

Pair the browser from the panel; pairing codes are single use.

## Uninstall

```bash
npm uninstall -g openmausbot
rm -f "$PREFIX/bin/omb-termux-start" "$PREFIX/bin/omb-termux-doctor" ~/.termux/boot/omb-boot.sh
rm -rf ~/.openmausbot          # chats, settings and logs
```

## Troubleshooting

- **`openmausbot: not found`** — `npm config get prefix` must be `$PREFIX`; reinstall
  with the script.
- **The server dies when the screen turns off** — install `termux-api`, keep the
  wake lock, and exempt Termux from battery optimisation.
- **Data analysis tools fail** — expected: DuckDB has no Android build. Everything
  else keeps working.
- **An engine is missing** — the engines are separate CLIs. Install the one you want
  inside Termux and sign in from a terminal, then pick it in Settings → AI.
