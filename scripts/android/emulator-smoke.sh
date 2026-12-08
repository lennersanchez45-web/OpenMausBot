#!/usr/bin/env bash
# Install the x86_64 test APK in the CI emulator, launch it, and capture
# screenshot + UI dump + logcat + dumpsys evidence either way.
# Usage: emulator-smoke.sh <apk> <evidence-dir>
set -uo pipefail

APK="${1:?usage: emulator-smoke.sh <apk> <evidence-dir>}"
OUT="${2:?usage: emulator-smoke.sh <apk> <evidence-dir>}"
PKG="com.lennersanchez.mausbotandroid"
mkdir -p "$OUT"

capture() {
  local label="$1"
  adb exec-out screencap -p > "$OUT/screenshot-$label.png" 2>/dev/null || true
  adb shell uiautomator dump /sdcard/window_dump.xml >/dev/null 2>&1 || true
  adb pull /sdcard/window_dump.xml "$OUT/window-$label.xml" >/dev/null 2>&1 || true
}

finish() {
  local code="$1"
  capture final
  adb logcat -d > "$OUT/logcat.txt" 2>&1 || true
  adb shell dumpsys activity activities > "$OUT/dumpsys-activity.txt" 2>&1 || true
  adb shell dumpsys package "$PKG" > "$OUT/dumpsys-package.txt" 2>&1 || true
  adb shell pidof "$PKG" > "$OUT/pid.txt" 2>&1 || true
  echo "emulator smoke exit=$code" | tee "$OUT/result.txt"
  ls -lh "$OUT"
  exit "$code"
}

adb wait-for-device
adb shell getprop ro.build.version.release | tee "$OUT/android-version.txt"
adb shell getprop ro.product.cpu.abi | tee "$OUT/abi.txt"
adb install -r "$APK" 2>&1 | tee "$OUT/install.txt" || finish 1
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb logcat -c || true
adb forward tcp:8799 tcp:8799 || true
adb shell am start -W -n "$PKG/.MainActivity" 2>&1 | tee "$OUT/launch.txt" || finish 1

ready=0
for i in $(seq 1 24); do
  sleep 5
  if curl -fsS --max-time 3 http://127.0.0.1:8799/ -o "$OUT/panel.html" 2>/dev/null; then
    ready=1
    echo "panel HTTP ready after $((i * 5))s" | tee "$OUT/health.txt"
    break
  fi
  if [ "$i" -eq 3 ] || [ "$i" -eq 12 ]; then
    capture "t$((i * 5))s"
  fi
done

if [ "$ready" -ne 1 ]; then
  echo "panel did not answer HTTP within 120s" | tee "$OUT/health.txt"
  finish 1
fi

# Give the WebView a moment to render the panel before the final shot.
sleep 5
finish 0
