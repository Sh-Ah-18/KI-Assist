#!/usr/bin/env bash
set -euo pipefail
# Usage: ANDROID_HOME=... ./scripts/sign-apk.sh /secure/key.p12 /secure/password-file output.apk
cd "$(dirname "$0")/.."
[[ $# == 3 ]] || { echo 'Usage: sign-apk.sh keystore password-file output.apk' >&2; exit 2; }
BUILD_TOOLS="$ANDROID_HOME/build-tools/35.0.0"
"$BUILD_TOOLS/zipalign" -P 16 -f 4 app/build/outputs/apk/release/app-release-unsigned.apk app/build/outputs/apk/release/aligned.apk
"$BUILD_TOOLS/apksigner" sign --ks "$1" --ks-key-alias jarvis --ks-pass "file:$2" --out "$3" app/build/outputs/apk/release/aligned.apk
"$BUILD_TOOLS/apksigner" verify --verbose --print-certs "$3"
"$BUILD_TOOLS/zipalign" -c -P 16 4 "$3"
