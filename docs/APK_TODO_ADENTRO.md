# APK todo adentro — arquitectura y límites reales

Objetivo pedido por Lenner (2026-12-08): una APK automática, terminada y
lista para usar. Al abrirla debe encender el entorno tipo Termux **interno**
y mostrar el panel completo con todas las funciones trabajando. Sin depender
de Termux instalado y sin scripts sueltos para el usuario.

Estado honesto de esta etapa: existe el proyecto Android
(`android-app/`) con arranque automático, bootstrap interno, servicio en
primer plano, healthcheck, reintentos, logs y WebView al panel, y el
workflow de GitHub Actions ya compila una APK debug shell. El workflow
también construye el payload server/UI y descarga Node 24 ARM64 verificado
para empaquetarlos dentro; hasta que esa corrida termine bien y se pruebe
en teléfono, **no** afirmar que la APK funcional completa existe.

## Cómo funciona el arranque automático

```text
Usuario abre la APK
  -> MainActivity: pantalla de arranque/estado
  -> RuntimeService (foreground service + wake lock)
       -> BootstrapManager: extrae assets/runtime/runtime.zip a
          files/runtime/ (solo primera vez o si cambia la versión;
          files/data/ del usuario se conserva)
       -> ejecuta nativeLibraryDir/libnode.so
          files/runtime/server/openmausbot.js serve --local
          (OMB_STATIC_DIR=files/runtime/ui, OMB_SKILLS_DIR=files/runtime/skills)
          (127.0.0.1:8799, OMB_PROFILE=termux, OMB_RUNTIME=android-apk,
           flags que desactivan Electron/browser desktop/CUA/DuckDB/enterprise)
       -> healthcheck a http://127.0.0.1:8799/ con reintentos
       -> si el proceso muere: reinicio con backoff, máximo 5 veces
       -> logs en files/logs/runtime.log
  -> WebView muestra el panel local cuando el healthcheck pasa
```

Todo vive en almacenamiento privado de la app (`files/runtime`,
`files/data`, `files/home`, `files/logs`). Nada se expone fuera de loopback.

## Por qué Node va en jniLibs y no en assets (W^X)

Desde Android 10 (API 29), con `targetSdk >= 29`, Android prohíbe ejecutar
archivos desde almacenamiento escribible de la app (W^X/SELinux:
`execve()` sobre `app_data_file` da Permission denied). Extraer un binario
Node a `files/` y ejecutarlo **no funciona**.

La ruta correcta y usada por apps reales:

- Ejecutables nativos se empaquetan como bibliotecas:
  `android-app/app/src/main/jniLibs/arm64-v8a/libnode.so` (y cada `.so` del
  que dependa, renombrada `lib*.so`, con DT_NEEDED/RUNPATH `$ORIGIN`
  corregidos si hace falta).
- `packaging.jniLibs.useLegacyPackaging = true` +
  `android:extractNativeLibs="true"` hacen que el instalador los extraiga a
  `nativeLibraryDir`, único directorio de la app desde el que Android
  permite `execve()`.
- El código JS/TS (server + UI + `node_modules`) sí puede vivir en assets y
  extraerse a `files/runtime/`, porque lo interpreta Node; no se ejecuta
  directamente.
- Node debe ser un build **Android ARM64 (bionic) >= 24**, no el binario
  Linux glibc. Opciones: compilar Node para Android con el NDK, o reutilizar
  binarios de paquetes Termux (revisando licencias y atribución; no copiar
  Termux completo sin revisar su licencia GPLv3 y la de cada paquete).
- Subprocesos futuros (llama.cpp GGUF, git, ripgrep, MCP stdio) siguen la
  misma regla: cada ejecutable como `lib*.so` en `jniLibs`, invocado por ruta
  absoluta desde `nativeLibraryDir`, con `PATH`/`LD_LIBRARY_PATH` apuntando
  ahí. Scripts con shebang en `files/` no son ejecutables directos.

## Qué significa “todas las funciones”

Se conserva el código original completo en el fork. En la APK:

| Función | En la APK |
|---|---|
| Bots, salas, multiagente, delegación | Núcleo Node interno; debe probarse en teléfono |
| Memoria persistente, historial, rutinas | SQLite/archivos en `files/data`; probar tras muerte del proceso |
| Panel web completo | WebView a `127.0.0.1:8799` |
| APIs IA externas / OpenAI-compatible | Igual que upstream; claves en vault/config, nunca en la APK |
| MCP | Solo servidores empaquetables como `lib*.so` o JS ligeros, con permisos/timeouts |
| Correo IMAP/SMTP, archivos, datos | En principio sí; DuckDB nativo queda desactivado hasta tener binding Android |
| Electron | No corre en Android; su equivalente es esta APK + WebView |
| Browser desktop/CDP, CUA, control del host, VM | No corren tal cual; equivalente Android futuro (WebView/accesibilidad con permisos explícitos) |
| GGUF/llama.cpp local | Módulo nuevo: `libllama.so` interno + descarga/gestión de modelos con checksum y límites de RAM |
| WhatsApp | Módulo nuevo: Cloud API oficial necesita webhook HTTPS público (relay seguro); la APK sola no puede recibir webhooks de Meta |
| `enterprise/` | Excluido del perfil Android OSS por su licencia propietaria |

## Empaquetado en CI (GitHub Actions)

`.github/workflows/android-apk.yml` hace todo el empaquetado sin binarios
en git:

1. `pnpm install --frozen-lockfile --ignore-scripts` (sin descargar
   Electron) + rebuild de esbuild.
2. UI: `pnpm exec vite build` -> `dist/`.
3. Servidor: `OMB_SKIP_ENTERPRISE=1 pnpm build:server` -> `dist-server/`
   bundleado con esbuild, sin `node_modules` y sin `enterprise/`.
4. Payload: `node scripts/android/package-runtime.mjs` crea
   `assets/runtime/runtime.zip` reproducible (`server/` + `ui/` +
   `skills/` + LICENSE/NOTICE) y `runtime-manifest.json` con versión,
   entry `server/openmausbot.js` y SHA-256 del payload.
5. Node: `scripts/android/fetch-termux-node.sh` descarga `nodejs-lts`
   (>= 24, aarch64/bionic) y sus dependencias del repositorio oficial de
   Termux, verifica el SHA-256 de cada `.deb` contra el índice Packages,
   renombra librerías versionadas a `lib*.so`, reescribe DT_NEEDED y pone
   RUNPATH `$ORIGIN` con patchelf, y deja `libnode.so` + dependencias en
   `jniLibs/arm64-v8a/` con avisos de licencia. Node no publica binarios
   Android oficiales; compilar Node con el NDK queda como alternativa si
   el binario de Termux falla en el dispositivo (rutas PREFIX compiladas,
   alineación 16 KB y DT_NEEDED deben verificarse en teléfono).
6. Gradle assembleDebug y verificación de que la APK contiene
   `assets/runtime/runtime.zip` y `lib/arm64-v8a/libnode.so`.

Pendiente tras una corrida exitosa: instalar en el teléfono de Lenner y
probar primer arranque, extracción, healthcheck, panel, crear bot, memoria
tras reiniciar app/teléfono, RAM/batería y muerte del proceso por Android.
Nombre propio del derivado (marcas no concedidas), icono, firma release y
SBOM/avisos completos antes de distribuir.

## Permisos y datos

- `INTERNET` (APIs externas), `FOREGROUND_SERVICE` +
  `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS` (se pide al abrir),
  `WAKE_LOCK`. Sin root, sin Termux, sin acceso a archivos compartidos.
- Datos persistentes en `files/data/`; actualizar la APK re-extrae el
  runtime si cambia la versión del manifest y conserva los datos.
- Android puede matar el proceso pese al foreground service; el supervisor
  reinicia con backoff y las rutinas necesitan catch-up. No prometer 24/7
  sin prueba en el dispositivo real.
