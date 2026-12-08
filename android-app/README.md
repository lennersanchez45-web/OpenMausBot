# MausBot Android (APK todo adentro)

Android shell for the OpenMausBot fork: opening the app starts an internal
runtime (no Termux app, no loose scripts for the user) and shows the panel in
a WebView once the local harness answers on `127.0.0.1:8799`.

Status: project scaffold + bootstrap/supervisor code. It is **not** yet a
finished, ready-to-use APK: the Node ARM64 binary (`libnode.so`) and the
built server/UI payload (`assets/runtime/runtime.zip`) still have to be
packaged, and nothing here has been compiled or tested on a phone in the
environment where this scaffold was written (no Java/Android SDK there).

See `../docs/APK_TODO_ADENTRO.md` for architecture, packaging steps and
honest limits.
