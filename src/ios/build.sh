#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
rustup target add aarch64-apple-ios
if [[ "${DEVICE_ONLY:-0}" != 1 ]]; then
  rustup target add aarch64-apple-ios-sim x86_64-apple-ios
fi
python3 ../../scripts/build-messaging.py ios
xcodegen generate
if [[ "${GENERATE_ONLY:-0}" == 1 ]]; then exit 0; fi
out="$PWD/artifacts"
mkdir -p "$out/Payload"
sign=(CODE_SIGNING_ALLOWED=NO)
if [[ "${SIGN_BUILD:-0}" == 1 ]]; then
  sign=("STREAK_TEAM=${DEVELOPMENT_TEAM:?Provide DEVELOPMENT_TEAM for signing}")
fi
xcodebuild -project StreakNative.xcodeproj -scheme StreakSaver -configuration Release \
  -destination 'generic/platform=iOS' -derivedDataPath "$out/build" \
  "MARKETING_VERSION=${VERSION:-1.0.0}" "CURRENT_PROJECT_VERSION=${VERSION_CODE:-1}" \
  "${sign[@]}" build
app="$out/build/Build/Products/Release-iphoneos/StreakSaver.app"
test -f "$app/StreakSaver"
test -f "$app/PlugIns/StreakSaverExtension.appex/StreakSaverExtension"
test -f "$app/PRIVACY.md"
ditto "$app" "$out/Payload/StreakSaver.app"
cd "$out"
ditto -c -k --keepParent Payload StreakSaver.ipa
unzip -tq StreakSaver.ipa
