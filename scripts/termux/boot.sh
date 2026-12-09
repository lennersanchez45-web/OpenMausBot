#!/data/data/com.termux/files/usr/bin/bash
# Arranque automático al encender el teléfono.
#
# Termux:Boot ejecuta los scripts de ~/.termux/boot/ al iniciar Android (no al
# reiniciar Termux). El instalador copia este archivo ahí; también se puede
# ejecutar a mano para probarlo.
set -uo pipefail

sleep 10  # dejar que Android termine de arrancar y que el sistema de archivos esté listo

if command -v termux-wake-lock >/dev/null 2>&1; then
  termux-wake-lock
fi

LOG_DIR="${OMB_DATA_DIR:-$HOME/.openmausbot}/logs"
mkdir -p "$LOG_DIR"
echo "$(date '+%Y-%m-%d %H:%M:%S') arranque automático" >>"$LOG_DIR/boot.log"

# nohup + disown: el script de Termux:Boot termina, el servidor sigue vivo.
nohup bash "${PREFIX:-/data/data/com.termux/files/usr}/bin/omb-termux-start" \
  >>"$LOG_DIR/boot.log" 2>&1 &
disown
