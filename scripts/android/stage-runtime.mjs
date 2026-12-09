#!/usr/bin/env node
/**
 * Empaqueta el runtime que la app Android lleva dentro del APK.
 *
 * Resultado: android/app/src/main/assets/runtime.tar con esta forma
 *
 *   runtime/node/bin/node          binario de Node para Android (aarch64)
 *   runtime/node/lib/*.so          librerías que ese binario necesita
 *   runtime/server/openmausbot.js  punto de entrada del servidor
 *   runtime/server/...             resto del bundle (dist-server, node_modules)
 *
 * Uso:
 *   node scripts/android/stage-runtime.mjs --node <bin/node> --libs <lib> --server <paquete>
 *
 * `<paquete>` es el directorio del servidor: sirve el del repositorio después de
 * compilar, o el del paquete npm instalado (que es el mismo que se publica).
 */
import { spawnSync } from "node:child_process";
import { cpSync, existsSync, lstatSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, statSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const repo = resolve(here, "..", "..");
const assets = join(repo, "android", "app", "src", "main", "assets");
const target = join(assets, "runtime.tar");

function arg(name) {
  const index = process.argv.indexOf(`--${name}`);
  return index === -1 ? undefined : process.argv[index + 1];
}

const nodeBinary = arg("node");
const serverDir = arg("server") ?? join(repo, "dist");
const libsDir = arg("libs");

function fail(message) {
  console.error(`error: ${message}`);
  process.exit(1);
}

if (!nodeBinary) {
  fail(
    "falta --node. Pasá el binario de Node para Android (aarch64).\n" +
      "  Opción rápida: `node scripts/android/fetch-termux-node.mjs`, que arma el\n" +
      "  runtime completo con Node 26 y sus librerías (ver docs/android-app.md).\n" +
      "  La app necesita Node 22 o superior: node:sqlite no existe antes."
  );
}
if (!existsSync(nodeBinary)) fail(`no existe el binario indicado: ${nodeBinary}`);
if (!existsSync(serverDir)) {
  fail(`no existe el bundle del servidor: ${serverDir}\nCompilalo antes con \`pnpm build\` o pasá el paquete npm instalado.`);
}

const file = spawnSync("file", ["-b", nodeBinary], { encoding: "utf8" });
const description = (file.stdout ?? "").trim();
if (!/aarch64|arm64/i.test(description)) {
  fail(
    `el binario no parece de Android arm64: ${description || "tipo desconocido"}\n` +
      "Los teléfonos actuales son arm64; un binario x86_64 o de escritorio no sirve."
  );
}

// Un binario de Android no se puede ejecutar en la máquina que compila (pide
// /system/bin/linker64), así que la versión se lee del runtime.json que dejó
// fetch-termux-node.mjs cuando la ejecución no es posible.
const version = spawnSync(nodeBinary, ["--version"], { encoding: "utf8" });
let reported = (version.stdout ?? "").trim();
if (version.status !== 0 || !/^v\d+/.test(reported)) {
  const metadata = join(dirname(nodeBinary), "..", "..", "runtime.json");
  if (!existsSync(metadata)) {
    fail(
      `no pude ejecutar el binario para leer su versión (${version.error?.message ?? "falló"}) y no hay runtime.json al lado.\n` +
        "Un binario de otra arquitectura falla con «Exec format error»: verificá que sea el de Android."
    );
  }
  reported = `v${JSON.parse(readFileSync(metadata, "utf8")).node}`;
  console.log(`nota: no puedo ejecutar el binario en esta máquina; uso la versión declarada en runtime.json (${reported})`);
}
const major = Number(reported.replace(/^v/, "").split(".")[0]);
if (Number.isFinite(major) && major < 22) {
  fail(`Node ${reported} es demasiado viejo: el servidor usa node:sqlite y necesita 22 o más.`);
}

/**
 * Qué no viaja al teléfono.
 *
 * El paquete publica binarios nativos para todas las plataformas: el CLI de
 * Claude para linux-arm64 solo pesa 326 MB y en Android no arranca, igual que
 * DuckDB (no tiene build de Android). Sin este recorte el APK pasa de 200 MB.
 */
const SKIP_DIRS = [
  /^@duckdb/,
  /-linux-(x64|arm64|arm)(-gnu|-musl)?$/,
  /-darwin-(x64|arm64)$/,
  /-win32-(x64|arm64|ia32)$/,
  /-android-(x64|arm|ia32)$/,
  /^(test|tests|__tests__|examples?|docs?)$/,
  /^src$/
];
const SKIP_FILES = [/\.map$/, /\.d\.ts$/, /\.d\.mts$/, /^\.DS_Store$/];

function skipDir(name) {
  return SKIP_DIRS.some((rule) => rule.test(name));
}

/** Copia el servidor aplicando el recorte y devuelve los bytes que ocupará. */
function copyServer(from, to) {
  mkdirSync(to, { recursive: true });
  let bytes = 0;
  const skipped = [];
  for (const entry of readdirSync(from, { withFileTypes: true })) {
    const source = join(from, entry.name);
    const destination = join(to, entry.name);
    if (entry.isDirectory()) {
      if (skipDir(entry.name)) {
        skipped.push(entry.name);
        continue;
      }
      bytes += copyServer(source, destination);
    } else if (entry.isFile()) {
      if (SKIP_FILES.some((rule) => rule.test(entry.name))) continue;
      cpSync(source, destination);
      bytes += statSync(destination).size;
    }
  }
  return bytes;
}

/** Punto de entrada real del servidor dentro del paquete. */
function entryPoint(dir) {
  const candidates = ["dist-server/openmausbot.js", "openmausbot.js", "dist-server/index.js", "dist/openmausbot.js"];
  for (const candidate of candidates) {
    if (existsSync(join(dir, candidate))) return candidate;
  }
  fail(`no encontré el punto de entrada del servidor en ${dir} (probé ${candidates.join(", ")})`);
}

const work = mkdtempSync(join(tmpdir(), "omb-android-"));
const stage = join(work, "runtime");
mkdirSync(join(stage, "node", "bin"), { recursive: true });
mkdirSync(join(stage, "server"), { recursive: true });

cpSync(nodeBinary, join(stage, "node", "bin", "node"));
if (libsDir) {
  if (!existsSync(libsDir)) fail(`no existe el directorio de librerías: ${libsDir}`);
  cpSync(libsDir, join(stage, "node", "lib"), { recursive: true, verbatimSymlinks: true });
}

const entry = entryPoint(serverDir);
const serverBytes = copyServer(serverDir, join(stage, "server"));
// El nombre del archivo de entrada cambia entre versiones; la app siempre
// arranca runtime/server/openmausbot.js, así que dejamos un envoltorio fijo.
writeFileSync(join(stage, "server", "openmausbot.js"), `import "./${entry}";\n`);

const libsBytes = lstatSync(join(stage, "node", "lib")).isDirectory()
  ? readdirSync(join(stage, "node", "lib")).reduce((sum, name) => {
      const path = join(stage, "node", "lib", name);
      return sum + (lstatSync(path).isSymbolicLink() ? 0 : statSync(path).size);
    }, 0)
  : 0;

writeFileSync(
  join(stage, "runtime.json"),
  JSON.stringify({ node: reported, entry, bytes: { node: statSync(nodeBinary).size, libs: libsBytes, server: serverBytes } }, null, 2) + "\n"
);

mkdirSync(assets, { recursive: true });
rmSync(target, { force: true });

const tar = spawnSync("tar", ["-cf", target, "-C", work, "runtime"], { encoding: "utf8" });
if (tar.status !== 0) {
  rmSync(work, { recursive: true, force: true });
  fail(`tar falló: ${tar.stderr || tar.error?.message}`);
}
rmSync(work, { recursive: true, force: true });

const size = statSync(target).size;
console.log(`runtime.tar listo: ${target}`);
console.log(`  Node ${reported} (${description})`);
console.log(`  entrada del servidor: ${entry}`);
console.log(`  servidor: ${(serverBytes / 1024 / 1024).toFixed(1)} MB · librerías: ${(libsBytes / 1024 / 1024).toFixed(1)} MB`);
console.log(`  tamaño final: ${(size / 1024 / 1024).toFixed(1)} MB`);
