#!/usr/bin/env bash
set -euo pipefail

ADB_TARGET="${1:?usage: e2e-verify-views.sh <adb-target> <package> <out-dir>}"
PKG="${2:-de.fabiseitz.launcher}"
OUT_DIR="${3:-.e2e-out}"
mkdir -p "$OUT_DIR"

set_setting() {
  adb -s "$ADB_TARGET" shell am broadcast \
    -a "${PKG}.CONFIG_CMD" \
    -n "${PKG}/app.flick.tv.FaserfConfigReceiver" \
    --es cmd set --es key "$1" --es value "$2" >/dev/null 2>&1 || true
}

open_overlay() {
  adb -s "$ADB_TARGET" shell am broadcast \
    -a "${PKG}.CONFIG_CMD" \
    -n "${PKG}/app.flick.tv.FaserfConfigReceiver" \
    --es cmd open_overlay --es target "$1" >/dev/null 2>&1 || true
}

snap() {
  local name="$1"
  adb -s "$ADB_TARGET" exec-out screencap -p > "${OUT_DIR}/${name}.png" || true
  echo "Captured ${OUT_DIR}/${name}.png"
}

echo "=== TV Mode E2E ==="
set_setting form_factor_override tv
adb -s "$ADB_TARGET" shell am force-stop "$PKG" || true
adb -s "$ADB_TARGET" shell am start -W -n "${PKG}/app.flick.tv.MainActivity" || true
sleep 5
snap tv_for_you

# Walk top tabs: Movies & TV, Home Assistant, Hermes, Apps
adb -s "$ADB_TARGET" shell input keyevent KEYCODE_DPAD_UP || true
sleep 1
adb -s "$ADB_TARGET" shell input keyevent KEYCODE_DPAD_RIGHT || true
adb -s "$ADB_TARGET" shell input keyevent KEYCODE_DPAD_CENTER || true
sleep 2
snap tv_movies_tv

adb -s "$ADB_TARGET" shell input keyevent KEYCODE_DPAD_RIGHT || true
adb -s "$ADB_TARGET" shell input keyevent KEYCODE_DPAD_CENTER || true
sleep 2
snap tv_home_assistant

adb -s "$ADB_TARGET" shell input keyevent KEYCODE_DPAD_RIGHT || true
adb -s "$ADB_TARGET" shell input keyevent KEYCODE_DPAD_CENTER || true
sleep 2
snap tv_hermes

adb -s "$ADB_TARGET" shell input keyevent KEYCODE_DPAD_RIGHT || true
adb -s "$ADB_TARGET" shell input keyevent KEYCODE_DPAD_CENTER || true
sleep 2
snap tv_apps

# Overlays
open_overlay settings
sleep 2
snap tv_settings
open_overlay qr_login
sleep 2
snap tv_qr_login
open_overlay close
sleep 1

echo "=== Companion Server Check ==="
COMP_JSON="$(adb -s "$ADB_TARGET" shell am broadcast \
  -a "${PKG}.CONFIG_CMD" \
  -n "${PKG}/app.flick.tv.FaserfConfigReceiver" \
  --es cmd companion_info 2>/dev/null || true)"
echo "$COMP_JSON" > "${OUT_DIR}/companion_info.txt"
adb -s "$ADB_TARGET" shell "curl -sf http://127.0.0.1:8765/api/v1/info || wget -qO- http://127.0.0.1:8765/api/v1/info || true" > "${OUT_DIR}/companion_http.txt" || true

echo "=== Phone Mode E2E ==="
set_setting form_factor_override phone
adb -s "$ADB_TARGET" shell am force-stop "$PKG" || true
adb -s "$ADB_TARGET" shell am start -W -n "${PKG}/app.flick.tv.MainActivity" || true
sleep 5
snap phone_home

open_overlay tv_remote
sleep 2
snap phone_remote
open_overlay close
sleep 1

# Restore auto mode cleanly
set_setting form_factor_override auto

echo "=== Error Ring Buffer Check ==="
ERR_JSON="$(adb -s "$ADB_TARGET" shell am broadcast \
  -a "${PKG}.CONFIG_CMD" \
  -n "${PKG}/app.flick.tv.FaserfConfigReceiver" \
  --es cmd dump_errors 2>/dev/null || true)"
echo "$ERR_JSON" > "${OUT_DIR}/dump_errors.txt"

APP_PID="$(adb -s "$ADB_TARGET" shell pidof "$PKG" 2>/dev/null | tr -d '\r\n' || true)"
echo "Final PID: ${APP_PID:-not-running}"
test -n "$APP_PID"
