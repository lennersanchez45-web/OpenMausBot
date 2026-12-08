#!/usr/bin/env node
// Deterministic runtime.zip for android-app: bundled server (no
// node_modules, no enterprise/) + built UI + skills. See
// docs/APK_TODO_ADENTRO.md for the payload contract.

import { createHash } from "node:crypto";
import {
  existsSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  statSync,
  writeFileSync,
} from "node:fs";
import { dirname, join, relative, resolve, sep } from "node:path";
import { fileURLToPath } from "node:url";
import { deflateRawSync } from "node:zlib";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..", "..");

function arg(name, fallback) {
  const index = process.argv.indexOf(name);
  return index >= 0 && process.argv[index + 1] ? process.argv[index + 1] : fallback;
}

const serverDir = resolve(arg("--server-dir", join(root, "dist-server")));
const uiDir = resolve(arg("--ui-dir", join(root, "dist")));
const skillsDir = resolve(arg("--skills-dir", join(root, "skills")));
const outZip = resolve(
  arg("--out", join(root, "android-app/app/src/main/assets/runtime/runtime.zip")),
);
const outManifest = resolve(
  arg(
    "--manifest",
    join(root, "android-app/app/src/main/assets/runtime/runtime-manifest.json"),
  ),
);
const version =
  arg("--version", process.env.OMB_RUNTIME_VERSION || "") ||
  `${JSON.parse(readFileSync(join(root, "package.json"), "utf8")).version}+${
    process.env.GITHUB_SHA?.slice(0, 12) || "local"
  }`;

const REQUIRED = [
  [join(serverDir, "openmausbot.js"), "dist-server/openmausbot.js (run pnpm build:server)"],
  [join(serverDir, "index.js"), "dist-server/index.js (run pnpm build:server)"],
  [join(uiDir, "index.html"), "dist/index.html (run pnpm exec vite build)"],
];
for (const [path, label] of REQUIRED) {
  if (!existsSync(path)) {
    console.error(`missing ${label}: ${path}`);
    process.exit(1);
  }
}

const EXCLUDED = [
  // enterprise/ is proprietary-licensed; excluded from the Android OSS profile.
  /^enterprise(\/|$)/,
  /\.map$/,
  /\.(test|spec)\.[cm]?[jt]s$/,
];

function collect(sourceDir, prefix) {
  const entries = [];
  const walk = (dir) => {
    for (const name of readdirSync(dir).sort()) {
      const full = join(dir, name);
      const rel = relative(sourceDir, full).split(sep).join("/");
      if (EXCLUDED.some((pattern) => pattern.test(rel))) continue;
      if (statSync(full).isDirectory()) walk(full);
      else entries.push({ name: `${prefix}/${rel}`, full });
    }
  };
  walk(sourceDir);
  return entries;
}

const files = [
  ...collect(serverDir, "server"),
  ...collect(uiDir, "ui"),
  ...(existsSync(skillsDir) ? collect(skillsDir, "skills") : []),
];
for (const extra of ["LICENSE", "NOTICE"]) {
  const full = join(root, extra);
  if (existsSync(full)) files.push({ name: extra, full });
}
files.sort((a, b) => (a.name < b.name ? -1 : a.name > b.name ? 1 : 0));

const CRC_TABLE = (() => {
  const table = new Int32Array(256);
  for (let n = 0; n < 256; n += 1) {
    let c = n;
    for (let k = 0; k < 8; k += 1) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    table[n] = c;
  }
  return table;
})();

function crc32(buffer) {
  let crc = 0xffffffff;
  for (let i = 0; i < buffer.length; i += 1) {
    crc = CRC_TABLE[(crc ^ buffer[i]) & 0xff] ^ (crc >>> 8);
  }
  return (crc ^ 0xffffffff) >>> 0;
}

const DOS_TIME = 0; // 00:00:00
const DOS_DATE = ((1980 - 1980) << 9) | (1 << 5) | 1; // 1980-01-01

function zipBuffer(entries) {
  const chunks = [];
  const central = [];
  let offset = 0;
  for (const { name, data } of entries) {
    const nameBytes = Buffer.from(name, "utf8");
    const compressed = deflateRawSync(data, { level: 9 });
    const crc = crc32(data);
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4); // version needed
    local.writeUInt16LE(0x0800, 6); // UTF-8 names
    local.writeUInt16LE(8, 8); // deflate
    local.writeUInt16LE(DOS_TIME, 10);
    local.writeUInt16LE(DOS_DATE, 12);
    local.writeUInt32LE(crc, 14);
    local.writeUInt32LE(compressed.length, 18);
    local.writeUInt32LE(data.length, 22);
    local.writeUInt16LE(nameBytes.length, 26);
    local.writeUInt16LE(0, 28);
    chunks.push(local, nameBytes, compressed);

    const header = Buffer.alloc(46);
    header.writeUInt32LE(0x02014b50, 0);
    header.writeUInt16LE(20, 4); // version made by
    header.writeUInt16LE(20, 6); // version needed
    header.writeUInt16LE(0x0800, 8);
    header.writeUInt16LE(8, 10);
    header.writeUInt16LE(DOS_TIME, 12);
    header.writeUInt16LE(DOS_DATE, 14);
    header.writeUInt32LE(crc, 16);
    header.writeUInt32LE(compressed.length, 20);
    header.writeUInt32LE(data.length, 24);
    header.writeUInt16LE(nameBytes.length, 28);
    header.writeUInt32LE((0o100644 << 16) >>> 0, 38); // external attrs: regular file 0644
    header.writeUInt32LE(offset, 42);
    central.push(header, nameBytes);

    offset += local.length + nameBytes.length + compressed.length;
  }
  const centralSize = central.reduce((sum, chunk) => sum + chunk.length, 0);
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0);
  end.writeUInt16LE(entries.length, 8);
  end.writeUInt16LE(entries.length, 10);
  end.writeUInt32LE(centralSize, 12);
  end.writeUInt32LE(offset, 16);
  return Buffer.concat([...chunks, ...central, end]);
}

const entries = files.map(({ name, full }) => ({ name, data: readFileSync(full) }));
const payloadSha256 = createHash("sha256")
  .update(entries.map((e) => `${e.name}\0${createHash("sha256").update(e.data).digest("hex")}\n`).join(""))
  .digest("hex");

const manifest = {
  version,
  entry: "server/openmausbot.js",
  args: ["serve", "--local"],
  staticDir: "ui",
  skillsDir: "skills",
  files: entries.length,
  payloadSha256,
  excludes: ["enterprise/", "electron/", "node_modules/ (server is bundled)"],
};
const manifestJson = `${JSON.stringify(manifest, null, 2)}\n`;
entries.push({ name: "runtime-manifest.json", data: Buffer.from(manifestJson, "utf8") });
entries.sort((a, b) => (a.name < b.name ? -1 : a.name > b.name ? 1 : 0));

const zip = zipBuffer(entries);
mkdirSync(dirname(outZip), { recursive: true });
mkdirSync(dirname(outManifest), { recursive: true });
writeFileSync(outZip, zip);
writeFileSync(outManifest, manifestJson);

const zipSha256 = createHash("sha256").update(zip).digest("hex");
console.log(`runtime.zip: ${outZip}`);
console.log(`  files: ${entries.length}`);
console.log(`  bytes: ${zip.length}`);
console.log(`  sha256: ${zipSha256}`);
console.log(`  version: ${version}`);
console.log(`manifest: ${outManifest}`);
