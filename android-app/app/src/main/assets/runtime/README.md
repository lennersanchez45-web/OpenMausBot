# Runtime payload (not committed)

Place the built server/UI payload here before packaging a release APK:

- `runtime.zip` — extracted on first launch into the app's private
  `files/runtime/` directory. Expected layout at zip root:
  `server/openmausbot.ts`, the rest of the server build, `node_modules/`
  (production deps for Android ARM64), and the built web UI assets the
  harness serves.
- `runtime-manifest.json` — `{"version": "...", "entry": "server/openmausbot.ts"}`.
  The version is compared with the extracted marker; a new version triggers
  re-extraction while `files/data/` (user data) is preserved.

The Node executable itself does **not** go here: Android W^X forbids
executing files from writable app storage at targetSdk >= 29. It ships as
`jniLibs/arm64-v8a/libnode.so` instead. See `docs/APK_TODO_ADENTRO.md`.

Do not commit the payload zip, models, or secrets to git.
