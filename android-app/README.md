# MausBot Android (APK todo adentro)

Android shell for the OpenMausBot fork: opening the app starts an internal
runtime (no Termux app, no loose scripts for the user) and shows the panel in
a WebView once the local harness answers on `127.0.0.1:8799`.

Status: the GitHub Actions workflow (`.github/workflows/android-apk.yml`)
builds the web UI and server bundle, packages them as
`assets/runtime/runtime.zip` (`scripts/android/package-runtime.mjs`),
fetches Node 24 Android ARM64 from the official Termux repository with
SHA-256 verification (`scripts/android/fetch-termux-node.sh`) and assembles
a debug APK containing both. It is **not** yet a finished, ready-to-use APK
until that workflow run succeeds and the result is tested on a real phone.

See `../docs/APK_TODO_ADENTRO.md` for architecture, packaging steps and
honest limits.
