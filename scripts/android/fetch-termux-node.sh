#!/usr/bin/env bash
# Fetch Node.js >= 24 (Android ARM64, bionic) from the official Termux apt
# repository and stage it as jniLibs payload for the all-in-one APK.
#
# Why Termux packages: Node.js publishes no official Android binaries and
# Android is not a supported Node platform. Termux builds nodejs-lts for
# aarch64/bionic. The .deb and every dependency .deb are verified against
# the SHA256 in the repository Packages index before use. Nothing is
# committed to git; this runs in CI (or locally) at packaging time.
#
# Termux binaries hardcode PREFIX=/data/data/com.termux/files/usr in
# RUNPATH, and shared libraries carry versioned SONAMEs (libicuuc.so.78)
# that Android's jniLibs packaging will not extract. This script renames
# libraries to lib*.so, rewrites DT_NEEDED to the renamed files and sets
# RUNPATH=$ORIGIN with patchelf, so the loader finds them beside libnode.so
# in nativeLibraryDir.
#
# Usage: fetch-termux-node.sh [output-jniLibs-dir]
# Env:   TERMUX_REPO (default https://packages.termux.dev/apt/termux-main)
#        NODE_PACKAGE (default nodejs-lts)
#        TERMUX_ARCH (default aarch64; x86_64 builds the emulator test APK)
set -euo pipefail

OUT_DIR="${1:-android-app/app/src/main/jniLibs/arm64-v8a}"
REPO="${TERMUX_REPO:-https://packages.termux.dev/apt/termux-main}"
PACKAGE="${NODE_PACKAGE:-nodejs-lts}"
ARCH="${TERMUX_ARCH:-aarch64}"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

for tool in curl python3 ar tar patchelf readelf sha256sum; do
  command -v "$tool" >/dev/null 2>&1 || { echo "missing tool: $tool" >&2; exit 1; }
done

echo "Fetching Termux Packages index ($ARCH) from $REPO"
curl -fsSL "$REPO/dists/stable/main/binary-$ARCH/Packages.gz" -o "$WORK/Packages.gz"
gzip -dc "$WORK/Packages.gz" > "$WORK/Packages"

# Resolve the package plus its recursive Depends, emitting one
# "name version filename sha256" line per .deb.
python3 - "$WORK/Packages" "$PACKAGE" > "$WORK/debs.txt" <<'PY'
import re
import sys

index_path, wanted = sys.argv[1], sys.argv[2]
stanzas = {}
current = {}
key = None
for line in open(index_path, encoding="utf-8", errors="replace"):
    if not line.strip():
        if current.get("Package"):
            stanzas[current["Package"]] = current
        current, key = {}, None
        continue
    if line[0] in " \t" and key:
        current[key] += "\n" + line.strip()
        continue
    key, _, value = line.partition(":")
    current[key.strip()] = value.strip()
if current.get("Package"):
    stanzas[current["Package"]] = current

if wanted not in stanzas:
    sys.exit(f"package {wanted} not in Termux index")

seen = []
queue = [wanted]
while queue:
    name = queue.pop(0)
    if name in seen:
        continue
    stanza = stanzas.get(name)
    if stanza is None:
        sys.exit(f"dependency {name} not in Termux index")
    seen.append(name)
    for dep in stanza.get("Depends", "").split(","):
        dep = dep.strip()
        if not dep:
            continue
        dep = dep.split("|")[0].strip()          # first alternative
        dep = re.sub(r"\(.*?\)", "", dep).strip()  # drop version constraint
        dep = dep.split(":")[0].strip()            # drop :any / arch qualifier
        if dep:
            queue.append(dep)

for name in seen:
    s = stanzas[name]
    print(name, s["Version"], s["Filename"], s["SHA256"])
PY

echo "Packages to fetch:"
cat "$WORK/debs.txt"

mkdir -p "$WORK/root" "$OUT_DIR"
: > "$WORK/NOTICE-termux-node.txt"
{
  echo "Node.js runtime for Android ARM64, built by the Termux project"
  echo "Source repository: $REPO (official Termux apt repository)"
  echo "Node.js is MIT-licensed; bundled libraries keep their own licences."
  echo "Packages (name version sha256):"
} >> "$WORK/NOTICE-termux-node.txt"

while read -r name version filename sha256; do
  deb="$WORK/$(basename "$filename")"
  echo "Downloading $name $version"
  curl -fsSL "$REPO/$filename" -o "$deb"
  echo "$sha256  $deb" | sha256sum -c - >/dev/null
  echo "$name $version $sha256" >> "$WORK/NOTICE-termux-node.txt"
  # A .deb is an ar archive holding data.tar.*; extract without dpkg.
  (cd "$WORK" && ar x "$deb")
  data_tar="$(ls "$WORK"/data.tar.* | head -n 1)"
  tar -xf "$data_tar" -C "$WORK/root"
  rm -f "$WORK"/data.tar.* "$WORK"/control.tar.* "$WORK/debian-binary"
done < "$WORK/debs.txt"

PREFIX_DIR="$WORK/root/data/data/com.termux/files/usr"
NODE_BIN="$PREFIX_DIR/bin/node"
[ -f "$NODE_BIN" ] || { echo "usr/bin/node not found in $PACKAGE" >&2; exit 1; }

NODE_VERSION="$("$NODE_BIN" --version 2>/dev/null || true)"
echo "Termux node binary present (arch=$ARCH, version probe='${NODE_VERSION:-n/a}')"

# Stage node as libnode.so and every shared library it may need, renamed to
# lib*.so so Android extracts them into nativeLibraryDir.
cp "$NODE_BIN" "$OUT_DIR/libnode.so"
declare -A RENAMED=()
for lib in "$PREFIX_DIR"/lib/*.so*; do
  [ -f "$lib" ] || continue
  base="$(basename "$lib")"
  # libicuuc.so.78 -> libicuuc.so ; libfoo.so stays libfoo.so
  renamed="$(echo "$base" | sed -E 's/(\.so)(\..*)?$/\1/')"
  case "$renamed" in lib*.so) ;; *) renamed="lib$renamed" ;; esac
  if [ -e "$OUT_DIR/$renamed" ] && ! cmp -s "$lib" "$OUT_DIR/$renamed"; then
    echo "library name collision after rename: $base -> $renamed" >&2
    exit 1
  fi
  cp -L "$lib" "$OUT_DIR/$renamed"
  RENAMED["$base"]="$renamed"
done

# Rewrite DT_NEEDED entries that point at renamed libraries and force
# RUNPATH=$ORIGIN on every staged ELF.
for elf in "$OUT_DIR"/*.so; do
  for needed in $(readelf -d "$elf" 2>/dev/null | sed -n 's/.*(NEEDED).*\[\(.*\)\].*/\1/p'); do
    target="${RENAMED[$needed]:-}"
    if [ -n "$target" ] && [ "$target" != "$needed" ]; then
      patchelf --replace-needed "$needed" "$target" "$elf"
    fi
  done
  patchelf --set-rpath '$ORIGIN' "$elf" 2>/dev/null || true
  chmod 755 "$elf"
done

cp "$WORK/NOTICE-termux-node.txt" "$OUT_DIR/NOTICE-termux-node.txt"
# Licence texts shipped inside the .debs, when present.
for doc in "$PREFIX_DIR"/share/doc/*/copyright "$PREFIX_DIR"/share/doc/*/LICENSE*; do
  [ -f "$doc" ] && cp "$doc" "$OUT_DIR/NOTICE-$(basename "$(dirname "$doc")")-$(basename "$doc")" || true
done

echo "Staged jniLibs payload:"
ls -lh "$OUT_DIR"
echo "libnode.so DT_NEEDED / RUNPATH:"
readelf -d "$OUT_DIR/libnode.so" | grep -E 'NEEDED|RUNPATH|RPATH' || true
echo "Interpreter:"
readelf -l "$OUT_DIR/libnode.so" | grep -A1 INTERP || true

# Fail if libnode.so needs a non-system library we did not stage.
missing=0
for needed in $(readelf -d "$OUT_DIR/libnode.so" | sed -n 's/.*(NEEDED).*\[\(.*\)\].*/\1/p'); do
  case "$needed" in
    libc.so|libm.so|libdl.so|liblog.so|libandroid.so|libstdc++.so) ;;
    *) [ -f "$OUT_DIR/$needed" ] || { echo "missing staged library: $needed" >&2; missing=1; } ;;
  esac
done
[ "$missing" -eq 0 ] || exit 1
echo "All non-system DT_NEEDED libraries are staged beside libnode.so"
