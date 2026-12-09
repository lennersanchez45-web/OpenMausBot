# La app Android: todo en un solo APK

Esta es la vía que cumple lo que pediste: **una sola app** en el teléfono. No hay
que instalar Termux, ni abrir el navegador, ni mantener un servidor en otra
máquina. El APK lleva dentro Node, el servidor y el panel; la app los arranca,
los mantiene vivos y muestra el panel en su propia pantalla.

La carpeta `android/` es un módulo Gradle independiente. No toca el código del
servidor: lo consume tal como se publica.

## Cómo encaja cada pieza

| Pieza | Dónde vive | Para qué |
| --- | --- | --- |
| `runtime/node/bin/node` | dentro del APK, extraído a `filesDir/runtime` | Node 26 compilado para Android arm64 |
| `runtime/node/lib/*.so` | ídem | librerías que ese binario necesita (ICU, OpenSSL, sqlite, libc++) |
| `runtime/server/` | ídem | el servidor completo (`dist-server`, UI en `dist`, dependencias) |
| `ServerService` | código de la app | servicio en primer plano, wake lock, reinicio con espera creciente |
| `MainActivity` | código de la app | WebView con el panel, sondeo de `/api/health`, emparejamiento |
| `BootReceiver` | código de la app | vuelve a arrancar tras reiniciar el teléfono |

El panel no se reimplementó: es la misma interfaz web del proyecto, servida
desde `127.0.0.1:8799`. Todo lo que existe en la versión de escritorio aparece
igual en el teléfono, y lo que se agregue en el servidor aparece sin tocar la app.

## Por qué el runtime viene de Termux y no de nodejs.org

Node.js no publica binarios para Android y `nodejs-mobile` se quedó en Node 18.
El servidor usa `node:sqlite`, que llegó en Node 22, así que Node 18 no sirve.
Termux mantiene Node 26 compilado contra bionic —la libc de Android—, que es
justo lo que hace falta.

El binario de Termux declara sus librerías en una ruta de su propio sandbox:

```
$ readelf -d node | grep -E "RUNPATH|NEEDED"
RUNPATH  /data/data/com.termux/files/usr/lib
NEEDED   libz.so.1, libcares.so, libsqlite3.so, libffi.so, libcrypto.so.3,
         libssl.so.3, libicui18n.so.79, libicuuc.so.79, libc++_shared.so
```

Esa ruta no existe dentro de nuestra app, pero `LD_LIBRARY_PATH` se consulta
antes que `RUNPATH`, así que basta con copiar esas librerías al APK y apuntar la
variable al directorio privado de la app. Eso hace `ServerService` al lanzar el
proceso. El intérprete que pide el binario es `/system/bin/linker64`, que sí
existe en cualquier Android moderno.

## Compilar el APK

Requisitos: JDK 17 o 21, Android SDK con `platforms;android-35` y
`build-tools;35.0.0`, y Node 22 o más en la máquina que compila.

```bash
# 1. runtime de Node para Android + sus librerías (descarga los paquetes de Termux)
node scripts/android/fetch-termux-node.mjs

# 2. bundle del servidor: o el compilado del repo, o el paquete npm publicado
node scripts/android/stage-runtime.mjs \
  --node build/android-runtime/node/bin/node \
  --libs build/android-runtime/node/lib \
  --server "$(npm root -g)/openmausbot"

# 3. el APK
cd android
ANDROID_HOME=$HOME/android-sdk ./gradlew assembleDebug
# resultado: android/app/build/outputs/apk/debug/app-debug.apk
```

`stage-runtime.mjs` recorta lo que no sirve en Android antes de empaquetar. El
paquete publica binarios nativos de todas las plataformas: el CLI de Claude para
linux-arm64 solo pesa 326 MB y en el teléfono no arranca, y DuckDB no tiene build
de Android. Sin ese recorte el APK pasa de 300 MB; con el recorte queda en unos
75 MB y el contenido se extrae a ~214 MB en el teléfono.

## Qué está probado y qué no

Probado en el sandbox de desarrollo:

- El APK compila (`assembleDebug`) y contiene `assets/runtime.tar` con 5.277
  entradas, incluido el binario de Node.
- El bundle recortado del servidor arranca y responde: con el `runtime.tar`
  extraído y el Node del sistema, `GET /` devuelve 200 (la UI completa) y
  `GET /api/health` devuelve 200.
- `dist/` es imprescindible: sin esa carpeta el servidor responde 404 en `/`,
  porque de ahí sirve la interfaz.
- El binario de Node del APK es ELF aarch64 con intérprete `/system/bin/linker64`.

Sin probar, porque no hay teléfono ni emulador con aceleración en este entorno:

- Que el binario de Termux arranque dentro de otro sandbox de app con
  `LD_LIBRARY_PATH` apuntando a `filesDir`. Es la parte con más riesgo.
- La extracción con `tar` de toybox y el emparejamiento automático del WebView.

Si al instalarlo el panel no carga, el log está en la app y en
`adb logcat -s omb-server`; el archivo es `files/logs/server.log`.

## Licencia y nombre

El proyecto es Apache 2.0 con un carve-out para `enterprise/` y marcas
registradas de Supamaus Software. La app usa el identificador `dev.agente.phone`
y el nombre «Agente» justamente para no apoyarse en esas marcas: si vas a
publicarla, el nombre y el ícono tienen que ser propios.
