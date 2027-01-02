#!/usr/bin/env bash
# Build WB Check-in APK without Gradle.
# Requirements: JDK 17+, Android SDK platform android-34, build-tools (d8, zipalign),
# aapt2, apksigner, python3.
#
# Release signing is opt-in via environment variables (never commit keystores):
#   WB_KEYSTORE=/path/to/release.jks \
#   WB_KEYSTORE_PASS=... WB_KEY_ALIAS=... WB_KEY_PASS=... ./build.sh
# Without WB_KEYSTORE, a local debug keystore (~/.android/debug.keystore) is used
# so the output can be installed directly with `adb install -r` for testing.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

# Locate Android SDK.
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ]; then
  for candidate in "$HOME/Android/Sdk" "$HOME/Library/Android/sdk" "/opt/android-sdk"; do
    if [ -d "$candidate" ]; then SDK="$candidate"; break; fi
  done
fi
if [ -z "$SDK" ] || [ ! -d "$SDK" ]; then
  echo "error: Android SDK not found. Set ANDROID_HOME=/path/to/android-sdk" >&2
  exit 1
fi

BT_VERSION="${BUILD_TOOLS_VERSION:-34.0.0}"
BT="${BUILD_TOOLS:-$SDK/build-tools/$BT_VERSION}"

# Platform jar: android-34 works with both modern and Debian-packaged aapt2.
PLATFORM_JAR="${ANDROID_JAR:-$SDK/platforms/android-34/android.jar}"
if [ ! -f "$PLATFORM_JAR" ]; then
  echo "error: missing $PLATFORM_JAR (install Android platform android-34)" >&2
  exit 1
fi

# Tool discovery with PATH fallbacks. Preferred binaries are verified by
# running them once, because Google build-tools native binaries are x86_64
# and cannot execute on ARM64 hosts without a native (e.g. Debian) fallback.
pick_tool() {
  local preferred="$1" name="$2" probe_arg="$3"
  if [ -n "$preferred" ] && [ -x "$preferred" ]; then
    if timeout 20 "$preferred" "$probe_arg" >/dev/null 2>&1; then
      printf '%s\n' "$preferred"
      return 0
    fi
  fi
  if command -v "$name" >/dev/null 2>&1; then
    command -v "$name"
  else
    echo "error: working $name not found; set ${name^^}=/path/to/$name" >&2
    exit 1
  fi
}

AAPT2_BIN="${AAPT2:-}"
if [ -n "$AAPT2_BIN" ] && [ -x "$AAPT2_BIN" ]; then
  :
elif [ -x "$BT/aapt2" ] && timeout 20 "$BT/aapt2" version >/dev/null 2>&1; then
  AAPT2_BIN="$BT/aapt2"
else
  AAPT2_BIN="$(command -v aapt2 || true)"
fi
if [ -z "$AAPT2_BIN" ] || ! timeout 20 "$AAPT2_BIN" version >/dev/null 2>&1; then
  echo "error: working aapt2 not found. Set AAPT2=/path/to/aapt2" >&2
  exit 1
fi

D8_BIN="$(pick_tool "${D8:-$BT/d8}" d8 --version)"
ZIPALIGN_BIN="$(pick_tool "${ZIPALIGN:-$BT/zipalign}" zipalign --help)"
APKSIGNER_BIN="$(pick_tool "${APKSIGNER:-$BT/apksigner}" apksigner --version)"

VERSION_CODE="${VERSION_CODE:-3}"
VERSION_NAME="${VERSION_NAME:-1.1.1}"
MIN_SDK=26
TARGET_SDK=34

OUT="$ROOT/build"
rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "[1/6] aapt2 compile"
"$AAPT2_BIN" compile --dir res -o "$OUT/res.zip"

echo "[2/6] aapt2 link"
"$AAPT2_BIN" link \
  -o "$OUT/base.apk" \
  -I "$PLATFORM_JAR" \
  --manifest AndroidManifest.xml \
  -R "$OUT/res.zip" \
  --java "$OUT/gen" \
  --min-sdk-version "$MIN_SDK" \
  --target-sdk-version "$TARGET_SDK" \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  --auto-add-overlay

echo "[3/6] javac"
find src "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac --release 17 -encoding UTF-8 -Xlint:-options \
  -classpath "$PLATFORM_JAR" -d "$OUT/classes" @"$OUT/sources.txt"

echo "[4/6] d8"
jar --create --file "$OUT/classes.jar" -C "$OUT/classes" .
"$D8_BIN" --release --min-api "$MIN_SDK" --lib "$PLATFORM_JAR" \
  --output "$OUT/dex" "$OUT/classes.jar"

echo "[5/6] package & align"
if command -v python3 >/dev/null 2>&1; then
  python3 - "$OUT" <<'PYZIP'
import os
import sys
import zipfile

out = sys.argv[1]
src_apk = os.path.join(out, "base.apk")
dst_apk = os.path.join(out, "unaligned.apk")
with zipfile.ZipFile(src_apk, "r") as base, \
     zipfile.ZipFile(dst_apk, "w") as dst:
    for info in base.infolist():
        dst.writestr(info, base.read(info.filename))
    dst.write(os.path.join(out, "dex", "classes.dex"), "classes.dex",
              compress_type=zipfile.ZIP_DEFLATED)
PYZIP
elif command -v zip >/dev/null 2>&1; then
  cp "$OUT/base.apk" "$OUT/unaligned.apk"
  (cd "$OUT/dex" && zip -q "$OUT/unaligned.apk" classes.dex)
else
  # Pure JDK fallback (works in Android shell environments without python3/zip).
  cp "$OUT/base.apk" "$OUT/unaligned.apk"
  (cd "$OUT/dex" && jar uf "$OUT/unaligned.apk" classes.dex)
fi

"$ZIPALIGN_BIN" -f -p 4 "$OUT/unaligned.apk" "$OUT/aligned.apk"

echo "[6/6] sign"
if [ -n "${WB_KEYSTORE:-}" ]; then
  if [ ! -f "$WB_KEYSTORE" ]; then
    echo "error: WB_KEYSTORE file does not exist: $WB_KEYSTORE" >&2
    exit 1
  fi
  : "${WB_KEYSTORE_PASS:?Set WB_KEYSTORE_PASS for release signing}"
  : "${WB_KEY_ALIAS:?Set WB_KEY_ALIAS for release signing}"
  KEY_PASS="${WB_KEY_PASS:-$WB_KEYSTORE_PASS}"
  "$APKSIGNER_BIN" sign \
    --ks "$WB_KEYSTORE" \
    --ks-key-alias "$WB_KEY_ALIAS" \
    --ks-pass "pass:$WB_KEYSTORE_PASS" \
    --key-pass "pass:$KEY_PASS" \
    --min-sdk-version "$MIN_SDK" \
    --out "$OUT/WBCheckin.apk" "$OUT/aligned.apk"
  SIGN_MODE="release (custom keystore)"
else
  # Standard local Android debug keystore (public debug-only credentials).
  DEBUG_KS="${DEBUG_KEYSTORE:-${HOME:-$OUT}/.android/debug.keystore}"
  mkdir -p "$(dirname "$DEBUG_KS")"
  if [ ! -f "$DEBUG_KS" ]; then
    keytool -genkeypair -keystore "$DEBUG_KS" -alias androiddebugkey \
      -keyalg RSA -keysize 2048 -validity 10000 \
      -storepass android -keypass android \
      -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
  fi
  "$APKSIGNER_BIN" sign \
    --ks "$DEBUG_KS" --ks-key-alias androiddebugkey \
    --ks-pass pass:android --key-pass pass:android \
    --min-sdk-version "$MIN_SDK" \
    --out "$OUT/WBCheckin.apk" "$OUT/aligned.apk"
  SIGN_MODE="local debug key (testing only)"
fi

"$APKSIGNER_BIN" verify "$OUT/WBCheckin.apk"
echo "OK: $OUT/WBCheckin.apk"
echo "Signing mode: $SIGN_MODE"
ls -lh "$OUT/WBCheckin.apk"
