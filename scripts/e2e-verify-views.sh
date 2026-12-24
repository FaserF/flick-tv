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

echo "=== Default HOME Launcher & Logcat Baseline ==="
adb -s "$ADB_TARGET" shell logcat -c || true
adb -s "$ADB_TARGET" shell cmd package set-home-activity "${PKG}/app.flick.tv.MainActivity" >/dev/null 2>&1 || true
HOME_RESOLVED="$(adb -s "$ADB_TARGET" shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tail -n 1 | tr -d '\r\n' || true)"
echo "Resolved HOME: ${HOME_RESOLVED:-unknown}"

echo "=== TV Mode E2E ==="
set_setting form_factor_override tv
adb -s "$ADB_TARGET" shell am force-stop "$PKG" || true
adb -s "$ADB_TARGET" shell am start -W -n "${PKG}/app.flick.tv.MainActivity" || true
sleep 5
snap tv_for_you

# Walk top tabs: Movies & TV, Home Assistant, Hermes, Apps
adb -s "$ADB_TARGET" shell input keyevent KEYCODE_DPAD_UP || true
sleep 1
for tab in tv_movies_tv tv_home_assistant tv_hermes tv_apps; do
  adb -s "$ADB_TARGET" shell input keyevent KEYCODE_DPAD_RIGHT || true
  adb -s "$ADB_TARGET" shell input keyevent KEYCODE_DPAD_CENTER || true
  sleep 2
  snap "$tab"
done

# Overlays
for overlay in settings qr_login phone_link; do
  open_overlay "$overlay"
  sleep 2
  snap "tv_${overlay}"
done
open_overlay close
sleep 1

echo "=== Bridge & Phone Link Services Soak Check (20s) ==="
adb -s "$ADB_TARGET" shell am start-foreground-service -n "${PKG}/de.faserf.hamqtt.HaMqttBridgeService" >/dev/null 2>&1 || \
  adb -s "$ADB_TARGET" shell am startservice -n "${PKG}/de.faserf.hamqtt.HaMqttBridgeService" >/dev/null 2>&1 || true
adb -s "$ADB_TARGET" shell am start-foreground-service -n "${PKG}/de.faserf.hamqtt.phonelink.PhoneLinkService" >/dev/null 2>&1 || \
  adb -s "$ADB_TARGET" shell am startservice -n "${PKG}/de.faserf.hamqtt.phonelink.PhoneLinkService" >/dev/null 2>&1 || true
sleep 20

COMP_JSON="$(adb -s "$ADB_TARGET" shell am broadcast \
  -a "${PKG}.CONFIG_CMD" \
  -n "${PKG}/app.flick.tv.FaserfConfigReceiver" \
  --es cmd companion_info 2>/dev/null || true)"
echo "$COMP_JSON" > "${OUT_DIR}/companion_info.txt"
adb -s "$ADB_TARGET" shell "toybox nc -w 2 127.0.0.1 8766 <<'EOF'
GET /api/v1/info HTTP/1.0
Host: 127.0.0.1:8766

EOF" > "${OUT_DIR}/phonelink_http.txt" 2>/dev/null || true
if grep -q "faserf-link-v1" "${OUT_DIR}/phonelink_http.txt"; then
  echo "PhoneLink LAN :8766 OK"
else
  echo "WARN: PhoneLink LAN :8766 did not return faserf-link-v1"
fi

echo "=== Phone Mode E2E ==="
set_setting form_factor_override phone
adb -s "$ADB_TARGET" shell am force-stop "$PKG" || true
adb -s "$ADB_TARGET" shell input keyevent KEYCODE_HOME || true
sleep 5
snap phone_home

open_overlay tv_remote
sleep 2
snap phone_remote
open_overlay phone_link
sleep 2
snap phone_link
open_overlay close
sleep 1

# Restore auto mode cleanly
set_setting form_factor_override auto

echo "=== Crash, SecurityException & Error Ring Buffer Gate ==="
ERR_JSON="$(adb -s "$ADB_TARGET" shell am broadcast \
  -a "${PKG}.CONFIG_CMD" \
  -n "${PKG}/app.flick.tv.FaserfConfigReceiver" \
  --es cmd dump_errors 2>/dev/null || true)"
echo "$ERR_JSON" > "${OUT_DIR}/dump_errors.txt"

CRASH_LOG="$(adb -s "$ADB_TARGET" shell logcat -d -b crash 2>/dev/null || true)"
echo "$CRASH_LOG" > "${OUT_DIR}/logcat_crash.txt"
RUNTIME_ERR="$(adb -s "$ADB_TARGET" shell logcat -d -s AndroidRuntime:E DatabaseUtils:E 2>/dev/null || true)"
echo "$RUNTIME_ERR" > "${OUT_DIR}/logcat_errors.txt"

FAIL=0
if echo "$CRASH_LOG" | grep -qE "Process: ${PKG}|${PKG}/"; then
  echo "FAIL: Fatal crash detected in logcat crash buffer for ${PKG}!"
  echo "$CRASH_LOG" | grep -A 12 "${PKG}" | head -n 40
  FAIL=1
fi
if echo "$RUNTIME_ERR" | grep -q "COLUMN_BROWSABLE"; then
  echo "FAIL: Channels.COLUMN_BROWSABLE SecurityException detected!"
  FAIL=1
fi

APP_PID="$(adb -s "$ADB_TARGET" shell pidof "$PKG" 2>/dev/null | tr -d '\r\n' || true)"
echo "Final PID: ${APP_PID:-not-running}"
test -n "$APP_PID" || FAIL=1
exit "$FAIL"
