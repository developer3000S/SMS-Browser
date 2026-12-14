#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

MODE="${1:-debug}"
OUT_DIR="$SCRIPT_DIR/dist"
mkdir -p "$OUT_DIR"

# Ensure debug.keystore exists on fresh exports if debug.keystore.base64 is available
if [[ ! -f "$SCRIPT_DIR/debug.keystore" && -f "$SCRIPT_DIR/debug.keystore.base64" ]]; then
  echo "[build.sh] Decoding debug.keystore from debug.keystore.base64..."
  base64 -d "$SCRIPT_DIR/debug.keystore.base64" > "$SCRIPT_DIR/debug.keystore"
fi

chmod +x "$SCRIPT_DIR/gradlew"

if [[ "$MODE" == "release" ]]; then
  if [[ -z "${STORE_PASSWORD:-}" || -z "${KEY_PASSWORD:-}" ]]; then
    echo "Error: For release builds set KEYSTORE_PATH, STORE_PASSWORD, and KEY_PASSWORD." >&2
    exit 1
  fi
  echo "[build.sh] Building RELEASE APKs (:app and :client)..."
  "$SCRIPT_DIR/gradlew" :app:assembleRelease :client:assembleRelease
  SERVER_SRC="$SCRIPT_DIR/app/build/outputs/apk/release/app-release.apk"
  CLIENT_SRC="$SCRIPT_DIR/client/build/outputs/apk/release/client-release-unsigned.apk"
  if [[ -f "$SCRIPT_DIR/client/build/outputs/apk/release/client-release.apk" ]]; then
    CLIENT_SRC="$SCRIPT_DIR/client/build/outputs/apk/release/client-release.apk"
  fi
  SERVER_DST="$OUT_DIR/sms-browser-server-release.apk"
  CLIENT_DST="$OUT_DIR/sms-browser-client-release.apk"
else
  echo "[build.sh] Building DEBUG (installable, debug-signed) APKs (:app and :client)..."
  "$SCRIPT_DIR/gradlew" :app:assembleDebug :client:assembleDebug
  SERVER_SRC="$SCRIPT_DIR/app/build/outputs/apk/debug/app-debug.apk"
  CLIENT_SRC="$SCRIPT_DIR/client/build/outputs/apk/debug/client-debug.apk"
  SERVER_DST="$OUT_DIR/sms-browser-server-debug.apk"
  CLIENT_DST="$OUT_DIR/sms-browser-client-debug.apk"
fi

if [[ ! -f "$SERVER_SRC" ]]; then
  echo "Error: Server APK not found at $SERVER_SRC" >&2
  exit 1
fi
if [[ ! -f "$CLIENT_SRC" ]]; then
  echo "Error: Client APK not found at $CLIENT_SRC" >&2
  exit 1
fi

cp -f "$SERVER_SRC" "$SERVER_DST"
cp -f "$CLIENT_SRC" "$CLIENT_DST"

echo ""
echo "=================================================="
echo "APKs built successfully:"
echo "  Server APK: $SERVER_DST ($(du -h "$SERVER_DST" | cut -f1))"
echo "  Client APK: $CLIENT_DST ($(du -h "$CLIENT_DST" | cut -f1))"
echo ""
echo "Install on Android phones via USB (ADB):"
echo "  adb install -r \"$SERVER_DST\""
echo "  adb install -r \"$CLIENT_DST\""
echo "=================================================="
