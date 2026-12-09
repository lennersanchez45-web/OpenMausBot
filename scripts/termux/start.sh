#!/data/data/com.termux/files/usr/bin/bash
# Arranca el servidor de OpenMausBot en Termux con wake lock y reinicio ante fallos.
#
#   omb-termux-start                 # escucha solo en 127.0.0.1 (recomendado)
#   OMB_LAN=1 omb-termux-start       # además en la red local, para abrirlo desde otro dispositivo
#   OMB_PORT=9000 omb-termux-start   # otro puerto
#
# Android puede detener procesos en segundo plano: el wake lock reduce las
# probabilidades y el bucle de abajo vuelve a arrancar el servidor si se cae.
set -uo pipefail

OMB_PORT="${OMB_PORT:-8799}"
OMB_DATA_DIR="${OMB_DATA_DIR:-$HOME/.openmausbot}"
LOG_DIR="$OMB_DATA_DIR/logs"
LOG="$LOG_DIR/server.log"
BACKOFF=5
MAX_BACKOFF=60

mkdir -p "$LOG_DIR"
exec >>"$LOG" 2>&1

log() { printf '%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$*"; }

if ! command -v openmausbot >/dev/null 2>&1; then
  log "no encuentro 'openmausbot' en el PATH; ejecutá scripts/termux/install.sh"
  exit 1
fi

# Sin el wake lock Android suspende el proceso al apagar la pantalla.
WAKE=0
if command -v termux-wake-lock >/dev/null 2>&1; then
  termux-wake-lock && WAKE=1
else
  log "termux-api no está instalado: sin wake lock Android puede suspender el servidor (pkg install termux-api)"
fi

cleanup() {
  log "deteniendo (señal recibida)"
  [ "$WAKE" = 1 ] && termux-wake-unlock
  exit 0
}
trap cleanup INT TERM

ARGS=(serve --port "$OMB_PORT" --data-dir "$OMB_DATA_DIR")
[ "${OMB_LAN:-0}" = "1" ] && ARGS+=(--lan)
[ "${OMB_RELAY:-0}" = "1" ] && ARGS+=(--relay)
ARGS+=("$@")

log "iniciando en el puerto $OMB_PORT (datos en $OMB_DATA_DIR, LAN=${OMB_LAN:-0})"
while :; do
  START=$(date +%s)
  openmausbot "${ARGS[@]}"
  CODE=$?
  RAN=$(( $(date +%s) - START ))
  if [ "$CODE" -eq 0 ]; then
    log "el servidor terminó correctamente; no se reinicia"
    break
  fi
  # Un servidor que duró minutos vuelve a arrancar enseguida; uno que muere al
  # instante espera cada vez más, para no consumir batería en un bucle roto.
  if [ "$RAN" -ge 120 ]; then BACKOFF=5; fi
  log "el servidor salió con código $CODE tras ${RAN}s; reintento en ${BACKOFF}s"
  sleep "$BACKOFF"
  BACKOFF=$(( BACKOFF * 2 > MAX_BACKOFF ? MAX_BACKOFF : BACKOFF * 2 ))
done

[ "$WAKE" = 1 ] && termux-wake-unlock
exit 0
