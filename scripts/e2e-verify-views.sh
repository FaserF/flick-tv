#!/usr/bin/env bash
set -euo pipefail

ADB_TARGET="${1:?usage: e2e-verify-views.sh <adb-target> <package> <out-dir>}"
PKG="${2:-de.fabiseitz.launcher}"
OUT_DIR="${3:-.e2e-out}"
FLOWS_DIR="${FASERF_ANDROID_FLOWS_DIR:-e2e/flows/android}"
mkdir -p "$OUT_DIR"

export FASERF_ANDROID_SERIAL="$ADB_TARGET"
export FASERF_ANDROID_PACKAGE="$PKG"

if command -v faserf-ctl >/dev/null 2>&1; then
  echo "=== Running Android E2E via faserf-ctl (${FLOWS_DIR}, package=${PKG}) ==="
  exec faserf-ctl --target adb --serial "$ADB_TARGET" --package "$PKG" run "$FLOWS_DIR" \
    --out "$OUT_DIR" \
    --junit "${OUT_DIR}/junit-android.xml"
fi

echo "ERROR: faserf-ctl not found on PATH. Install packages/faserf-ctl from FaserF/repo-template." >&2
exit 127
