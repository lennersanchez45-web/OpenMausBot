#!/data/data/com.termux/files/usr/bin/bash
# Instalador de OpenMausBot para Termux (Android, ARM64, sin root).
#
#   bash scripts/termux/install.sh
#
# Instala Node.js desde los repositorios de Termux, el paquete openmausbot y los
# lanzadores de este repositorio en $PREFIX/bin, para que el servidor se pueda
# arrancar, parar y diagnosticar desde el propio teléfono.
set -euo pipefail

OMB_PACKAGE="${OMB_PACKAGE:-openmausbot}"
OMB_VERSION="${OMB_VERSION:-latest}"
MIN_NODE_MAJOR=24

say() { printf '\033[1m%s\033[0m\n' "$*"; }
die() { printf '\033[31merror:\033[0m %s\n' "$*" >&2; exit 1; }

# 1. Comprobar que corremos dentro de Termux y no en un Linux de escritorio.
if [ -z "${PREFIX:-}" ] || [ "${PREFIX#*com.termux}" = "$PREFIX" ]; then
  die "esto es el instalador para Termux; en Linux/macOS usa: npm install -g $OMB_PACKAGE"
fi

ARCH="$(uname -m)"
case "$ARCH" in
  aarch64|arm64) : ;;
  *) die "arquitectura $ARCH no soportada; OpenMausBot en Android se probó en ARM64 (aarch64)" ;;
esac

say "OpenMausBot en Termux · $ARCH"

# 2. Node.js >= 24 (Termux publica 26.x; el servidor exige 24 o más).
if ! command -v node >/dev/null 2>&1; then
  say "Instalando Node.js desde los repositorios de Termux…"
  pkg install -y nodejs
fi

NODE_MAJOR="$(node -p 'process.versions.node.split(".")[0]')"
if [ "$NODE_MAJOR" -lt "$MIN_NODE_MAJOR" ]; then
  die "Node.js $NODE_MAJOR es demasiado antiguo; se necesita $MIN_NODE_MAJOR o más (pkg install nodejs)"
fi
say "Node.js $(node -v) · npm $(npm -v)"

# 3. El paquete del servidor. Se instala global porque el lanzador lo llama desde cualquier carpeta.
say "Instalando $OMB_PACKAGE@$OMB_VERSION (unos 70 MB)…"
npm install -g "$OMB_PACKAGE@$OMB_VERSION"

if ! command -v openmausbot >/dev/null 2>&1; then
  die "npm no dejó 'openmausbot' en el PATH; revisa: npm config get prefix"
fi
say "Instalado: $(openmausbot --version)"

# 4. Lanzadores en $PREFIX/bin (ya está en el PATH de Termux).
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
for script in start.sh doctor.sh; do
  install -m 755 "$HERE/$script" "$PREFIX/bin/omb-termux-${script%.sh}"
done
mkdir -p "$HOME/.openmausbot/logs"
say "Lanzadores: omb-termux-start, omb-termux-doctor"

# 5. Recordar el autoarranque: Termux:Boot ejecuta ~/.termux/boot/* al encender.
mkdir -p "$HOME/.termux/boot"
install -m 755 "$HERE/boot.sh" "$HOME/.termux/boot/omb-boot.sh"

cat <<EOF

Listo. Para arrancar el servidor:

  omb-termux-start

Y abrir en el navegador del teléfono:

  http://127.0.0.1:8799

El autoarranque (${HOME}/.termux/boot/omb-boot.sh) funciona si tenés instalada la
app Termux:Boot y abriste una vez Termux después de instalarla.

Antes de usarlo en serio, comprobá el entorno:

  omb-termux-doctor
EOF
