#!/usr/bin/env node
/**
 * Arma un runtime de Node utilizable dentro de la app Android partiendo de los
 * paquetes de Termux.
 *
 * Por qué Termux: nodejs.org no publica binarios de Node para Android y
 * nodejs-mobile se quedó en Node 18, que no tiene node:sqlite (el servidor lo
 * usa para guardar mensajes). Termux mantiene Node 26 compilado contra bionic,
 * que es exactamente la libc de Android.
 *
 * El binario de Termux pide sus librerías en /data/data/com.termux/files/usr/lib
 * (DT_RUNPATH), una ruta que no existe dentro de nuestra app. Como LD_LIBRARY_PATH
 * se consulta antes que RUNPATH, alcanza con copiar esas librerías al APK y
 * apuntar la variable al directorio de la app.
 *
 * Uso:
 *   node scripts/android/fetch-termux-node.mjs --out build/android-runtime
 *
 * Requiere `ar` y `tar` (Linux, WSL o macOS con binutils). No necesita Android
 * ni un teléfono: solo descarga y descomprime.
 */
import { spawnSync } from "node:child_process";
import { cpSync, existsSync, lstatSync, mkdirSync, readdirSync, readFileSync, realpathSync, rmSync, statSync, symlinkSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const repo = resolve(here, "..", "..");
const INDEX = "https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages";
const POOL = "https://packages.termux.dev/apt/termux-main/";
const PREFIX = "data/data/com.termux/files/usr";

/** nodejs y las librerías que su ELF declara como NEEDED. */
const PACKAGES = ["nodejs", "libc++", "openssl", "c-ares", "libicu", "libsqlite", "zlib", "libffi"];

function arg(name) {
  const index = process.argv.indexOf(`--${name}`);
  return index === -1 ? undefined : process.argv[index + 1];
}

const out = resolve(arg("out") ?? join(repo, "build", "android-runtime"));
const cache = join(repo, "build", "termux-cache");

function fail(message) {
  console.error(`error: ${message}`);
  process.exit(1);
}

function run(command, args, options = {}) {
  const result = spawnSync(command, args, { encoding: "utf8", ...options });
  if (result.error) fail(`no pude ejecutar ${command}: ${result.error.message}`);
  if (result.status !== 0) fail(`${command} ${args.join(" ")} falló: ${result.stderr || result.stdout}`);
  return result.stdout ?? "";
}

console.log("leyendo el índice de paquetes de Termux…");
const index = await (await fetch(INDEX)).text();

/** Devuelve {version, filename} del último paquete con ese nombre. */
function lookup(name) {
  for (const block of index.split(/\n\n/)) {
    const fields = Object.fromEntries(
      block
        .split("\n")
        .filter((line) => line.includes(": "))
        .map((line) => [line.slice(0, line.indexOf(":")), line.slice(line.indexOf(":") + 2).trim()])
    );
    if (fields.Package === name && fields.Filename) return { version: fields.Version, filename: fields.Filename };
  }
  fail(`no encontré el paquete ${name} en el índice de Termux`);
}

mkdirSync(cache, { recursive: true });
const stage = join(out, "node");
rmSync(stage, { recursive: true, force: true });
mkdirSync(join(stage, "bin"), { recursive: true });
mkdirSync(join(stage, "lib"), { recursive: true });

const versions = {};
for (const name of PACKAGES) {
  const entry = lookup(name);
  versions[name] = entry.version;
  const deb = join(cache, entry.filename.split("/").pop());
  if (!existsSync(deb)) {
    process.stdout.write(`  bajando ${name} ${entry.version}… `);
    const response = await fetch(POOL + entry.filename);
    if (!response.ok) fail(`no pude bajar ${entry.filename}: HTTP ${response.status}`);
    writeFileSync(deb, Buffer.from(await response.arrayBuffer()));
    console.log(`${(statSync(deb).size / 1024 / 1024).toFixed(1)} MB`);
  } else {
    console.log(`  ${name} ${entry.version} ya estaba en caché`);
  }

  const work = join(cache, `x-${name}`);
  rmSync(work, { recursive: true, force: true });
  mkdirSync(work, { recursive: true });
  run("ar", ["x", deb], { cwd: work });
  const payload = readdirSync(work).find((file) => file.startsWith("data.tar"));
  if (!payload) fail(`${deb} no trae data.tar`);
  run("tar", ["-xf", payload], { cwd: work });

  const usr = join(work, PREFIX);
  if (name === "nodejs") {
    const binary = join(usr, "bin", "node");
    if (!existsSync(binary)) fail("el paquete nodejs no trae bin/node");
    cpSync(binary, join(stage, "bin", "node"));
  }
  const lib = join(usr, "lib");
  if (existsSync(lib)) {
    for (const file of readdirSync(lib)) {
      if (!/\.so(\.|$)/.test(file)) continue;
      // Varias entradas son enlaces (libcrypto.so → libcrypto.so.3). Copiamos el
      // destino real una sola vez y dejamos el alias como enlace: si no, el APK
      // crece con copias idénticas de la misma librería.
      const real = realpathSync(join(lib, file));
      if (!statSync(real).isFile()) continue;
      const canonical = real.slice(real.lastIndexOf("/") + 1);
      if (file === canonical) {
        cpSync(real, join(stage, "lib", canonical));
      } else {
        symlinkSync(canonical, join(stage, "lib", file));
      }
    }
  }
  rmSync(work, { recursive: true, force: true });
}

const node = join(stage, "bin", "node");
run("chmod", ["755", node]);

const magic = readFileSync(node).subarray(0, 4).toString("hex");
if (magic !== "7f454c46") fail("bin/node no es un ELF");
const header = readFileSync(node).subarray(18, 20);
if (header.readUInt16LE(0) !== 0xb7) fail(`bin/node no es aarch64 (e_machine=${header.readUInt16LE(0).toString(16)})`);

const libs = readdirSync(join(stage, "lib"));
const total =
  libs.filter((file) => !lstatSync(join(stage, "lib", file)).isSymbolicLink()).reduce((sum, file) => sum + statSync(join(stage, "lib", file)).size, 0) +
  statSync(node).size;
writeFileSync(
  join(out, "runtime.json"),
  JSON.stringify({ node: versions.nodejs, packages: versions, libs, bytes: total }, null, 2) + "\n"
);

console.log(`\nruntime listo en ${stage}`);
console.log(`  Node ${versions.nodejs} (aarch64, bionic)`);
console.log(`  ${libs.length} librerías: ${libs.sort().join(", ")}`);
console.log(`  ${(total / 1024 / 1024).toFixed(1)} MB en total`);
console.log(`\nahora: node scripts/android/stage-runtime.mjs --node ${join(stage, "bin", "node")} --libs ${join(stage, "lib")} --server <bundle>`);
