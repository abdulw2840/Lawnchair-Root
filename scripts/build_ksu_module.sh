#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -lt 2 ]; then
  echo "Usage: $0 <nightly-apk-path> <output-zip-path>" >&2
  exit 1
fi

APK_PATH="$1"
OUTPUT_ZIP="$2"
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
MODULE_SRC="$ROOT_DIR/ksu-module"

if [ ! -f "$APK_PATH" ]; then
  echo "Missing APK: $APK_PATH" >&2
  exit 1
fi

SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
if [ ! -d "$SDK_DIR" ]; then
  echo "Android SDK not found at: $SDK_DIR" >&2
  exit 1
fi

BUILD_TOOLS_DIR="$(ls -d "$SDK_DIR/build-tools/"* 2>/dev/null | sort -V | tail -n 1)"
PLATFORM_JAR="$(ls -d "$SDK_DIR/platforms/android-"*/android.jar 2>/dev/null | sort -V | tail -n 1)"

if [ -z "$BUILD_TOOLS_DIR" ] || [ -z "$PLATFORM_JAR" ]; then
  echo "Missing build-tools ($BUILD_TOOLS_DIR) or android.jar ($PLATFORM_JAR)" >&2
  exit 1
fi

AAPT2="$BUILD_TOOLS_DIR/aapt2"
ZIPALIGN="$BUILD_TOOLS_DIR/zipalign"
APKSIGNER="$BUILD_TOOLS_DIR/apksigner"

WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

STAGE_DIR="$WORK_DIR/module"
OVERLAY_BUILD="$WORK_DIR/overlay"
mkdir -p "$STAGE_DIR/system/system_ext/priv-app/LawnchairRoot"
mkdir -p "$STAGE_DIR/system/system_ext/overlay/LawnchairQuickstepOverlay"
mkdir -p "$OVERLAY_BUILD"

# Copy static module template files
cp "$MODULE_SRC/module.prop" "$STAGE_DIR/module.prop"
cp "$MODULE_SRC/customize.sh" "$STAGE_DIR/customize.sh"
cp -R "$MODULE_SRC/META-INF" "$STAGE_DIR/META-INF"
cp -R "$MODULE_SRC/system/." "$STAGE_DIR/system/"
cp "$APK_PATH" "$STAGE_DIR/system/system_ext/priv-app/LawnchairRoot/LawnchairRoot.apk"

# Compile & link static RRO overlay setting config_recentsComponentName
"$AAPT2" compile --dir "$MODULE_SRC/overlay/res" -o "$OVERLAY_BUILD/compiled.zip"
"$AAPT2" link \
  -o "$OVERLAY_BUILD/overlay-unsigned.apk" \
  -I "$PLATFORM_JAR" \
  --manifest "$MODULE_SRC/overlay/AndroidManifest.xml" \
  --min-sdk-version 35 \
  --target-sdk-version 37 \
  "$OVERLAY_BUILD/compiled.zip"

"$ZIPALIGN" -p -f 4 \
  "$OVERLAY_BUILD/overlay-unsigned.apk" \
  "$OVERLAY_BUILD/overlay-aligned.apk"

OVERLAY_OUT="$STAGE_DIR/system/system_ext/overlay/LawnchairQuickstepOverlay/LawnchairQuickstepOverlay.apk"

if [ -f "$ROOT_DIR/keystore.properties" ] && [ -f "$ROOT_DIR/key.jks" ]; then
  KEY_ALIAS="$(sed -n "s/^keyAlias='\(.*\)'/\1/p" "$ROOT_DIR/keystore.properties")"
  KEY_PASS="$(sed -n "s/^keyPassword='\(.*\)'/\1/p" "$ROOT_DIR/keystore.properties")"
  STORE_PASS="$(sed -n "s/^storePassword='\(.*\)'/\1/p" "$ROOT_DIR/keystore.properties")"
  "$APKSIGNER" sign \
    --ks "$ROOT_DIR/key.jks" \
    --ks-key-alias "$KEY_ALIAS" \
    --ks-pass "pass:$STORE_PASS" \
    --key-pass "pass:$KEY_PASS" \
    --out "$OVERLAY_OUT" \
    "$OVERLAY_BUILD/overlay-aligned.apk"
else
  KEYSTORE_TMP="$WORK_DIR/overlay.p12"
  keytool -genkeypair \
    -v \
    -keystore "$KEYSTORE_TMP" \
    -storetype PKCS12 \
    -storepass android \
    -alias overlay \
    -keypass android \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=LawnchairQuickstepOverlay" >/dev/null 2>&1
  "$APKSIGNER" sign \
    --ks "$KEYSTORE_TMP" \
    --ks-pass pass:android \
    --key-pass pass:android \
    --out "$OVERLAY_OUT" \
    "$OVERLAY_BUILD/overlay-aligned.apk"
fi

mkdir -p "$(dirname "$OUTPUT_ZIP")"
rm -f "$OUTPUT_ZIP"
OUTPUT_ABS="$(cd "$(dirname "$OUTPUT_ZIP")" && pwd)/$(basename "$OUTPUT_ZIP")"

if command -v zip >/dev/null 2>&1; then
  (cd "$STAGE_DIR" && zip -r -9 "$OUTPUT_ABS" .)
else
  python3 -c '
import os, sys, zipfile
src, out = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(out, "w", compression=zipfile.ZIP_DEFLATED) as zf:
    for root, _, files in os.walk(src):
        for f in sorted(files):
            full = os.path.join(root, f)
            zf.write(full, os.path.relpath(full, src))
' "$STAGE_DIR" "$OUTPUT_ABS"
fi

echo "Built KSU/Magisk module: $OUTPUT_ABS"
