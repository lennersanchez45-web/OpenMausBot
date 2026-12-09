#!/data/data/com.termux/files/usr/bin/bash
# Diagnóstico del entorno Termux para OpenMausBot.
#
#   omb-termux-doctor
#
# Comprueba lo que el servidor necesita de verdad en Android: versión de Node,
# SQLite integrado, la fuente de imágenes (resvg), DuckDB (que en Android no
# existe y solo afecta al análisis de datos) y espacio en disco.
set -uo pipefail

ok() { printf '  \033[32mok\033[0m    %s\n' "$*"; }
warn() { printf '  \033[33maviso\033[0m %s\n' "$*"; }
bad() { printf '  \033[31mfalla\033[0m %s\n' "$*"; }
FAILS=0

echo "OpenMausBot · diagnóstico para Termux"
echo

echo "Sistema"
if [ -n "${PREFIX:-}" ] && [ "${PREFIX#*com.termux}" != "$PREFIX" ]; then
  ok "Termux en $(uname -m), Android $(getprop ro.build.version.release 2>/dev/null || echo '?')"
else
  warn "no parece Termux; este diagnóstico está pensado para Android"
fi

echo
echo "Node.js"
if command -v node >/dev/null 2>&1; then
  MAJOR="$(node -p 'process.versions.node.split(".")[0]')"
  if [ "$MAJOR" -ge 24 ]; then ok "Node.js $(node -v) (se necesita 24 o más)"
  else bad "Node.js $(node -v): se necesita 24 o más (pkg install nodejs)"; FAILS=$((FAILS+1)); fi
else
  bad "Node.js no está instalado (pkg install nodejs)"; FAILS=$((FAILS+1))
fi

echo
echo "Paquete del servidor"
if command -v openmausbot >/dev/null 2>&1; then
  ok "openmausbot $(openmausbot --version 2>/dev/null)"
else
  bad "no encuentro 'openmausbot' en el PATH"; FAILS=$((FAILS+1))
fi

echo
echo "Componentes internos"
GLOBAL_ROOT="$(npm root -g 2>/dev/null || echo "")"
COMPONENTS="$(OMB_GLOBAL_ROOT="$GLOBAL_ROOT" node -e '
const { createRequire } = require("node:module");
const { join } = require("node:path");
// resolve from the installed package, not from the folder the person happens to be in
const from = process.env.OMB_GLOBAL_ROOT ? join(process.env.OMB_GLOBAL_ROOT, "openmausbot", "package.json") : __filename;
const need = createRequire(from);
const results = [];
const probe = (name, fn) => { try { fn(); results.push([name, true, ""]); } catch (e) { results.push([name, false, e.code || e.message]); } };
probe("sqlite", () => { const { DatabaseSync } = require("node:sqlite"); const db = new DatabaseSync(":memory:"); db.exec("create table t (a)"); db.close(); });
probe("resvg", () => { need("@resvg/resvg-js"); });
probe("duckdb", () => { need("@duckdb/node-api"); });
for (const [name, fine, why] of results) console.log(`${name}\t${fine ? "ok" : "no"}\t${why}`);
' 2>/dev/null)"
while IFS=$'\t' read -r name status why; do
  [ -n "$name" ] || continue
  case "$name:$status" in
    sqlite:ok) ok "SQLite integrado de Node (base de datos de chats y registro)" ;;
    sqlite:no) bad "SQLite integrado no disponible: el servidor no puede guardar datos"; FAILS=$((FAILS+1)) ;;
    resvg:ok) ok "resvg (miniaturas e imágenes) presente" ;;
    resvg:no) warn "resvg no carga ($why): las miniaturas de imágenes fallarán" ;;
    duckdb:ok) ok "DuckDB presente (análisis de datos disponible)" ;;
    duckdb:no) warn "DuckDB no está (normal en Android): las herramientas de análisis de datos quedan desactivadas, el resto funciona" ;;
  esac
done <<< "$COMPONENTS"

echo
echo "Disco"
FREE_MB=$(df -Pm "$HOME" | awk 'NR==2{print $4}')
if [ "${FREE_MB:-0}" -ge 1024 ]; then ok "${FREE_MB} MB libres en \$HOME"
else warn "solo ${FREE_MB} MB libres; los chats y las descargas de modelos necesitan espacio"; fi

echo
echo "Segundo plano"
if command -v termux-wake-lock >/dev/null 2>&1; then ok "termux-api presente (wake lock disponible)"
else warn "termux-api no instalado: sin wake lock Android puede suspender el servidor (pkg install termux-api)"; fi
if [ -d "$HOME/.termux/boot" ]; then ok "carpeta de Termux:Boot lista ($HOME/.termux/boot)"
else warn "sin $HOME/.termux/boot: el autoarranque necesita la app Termux:Boot"; fi

echo
if [ "$FAILS" -eq 0 ]; then echo "Todo lo imprescindible está en orden."; else echo "$FAILS comprobación(es) imprescindible(s) fallaron."; fi
exit "$FAILS"
