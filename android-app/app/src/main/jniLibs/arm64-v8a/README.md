# Native executables (not committed)

Place ARM64 Android (bionic) executables here, renamed as native libraries so
Android extracts them to `nativeLibraryDir`, the only location an app may
`execve()` from under W^X at targetSdk >= 29:

- `libnode.so` — Node.js >= 24 built for Android ARM64 (bionic), plus every
  shared library it needs, also renamed `lib*.so`, with matching DT_NEEDED /
  RUNPATH `$ORIGIN` fixups if required.
- Future: `libllama.so` (GGUF inference), `libgit.so`, `librg.so`, etc.

Do not commit these binaries to git. Build or fetch them in the packaging
pipeline, verify SHA-256, and keep their licence notices in the APK.
