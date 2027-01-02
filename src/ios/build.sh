#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
if [[ -n "${GITHUB_ACTIONS:-}" ]]; then
  export DEVELOPER_DIR="$(python3 -c 'import glob; print(sorted(glob.glob("/Applications/Xcode_26*.app"))[-1])')/Contents/Developer"
  xcodebuild -version
fi
rustup target add aarch64-apple-ios
if [[ "${DEVICE_ONLY:-0}" != 1 ]]; then
  rustup target add aarch64-apple-ios-sim x86_64-apple-ios
fi
python3 ../../scripts/build-messaging.py ios
xcodegen generate
if [[ "${GENERATE_ONLY:-0}" == 1 ]]; then exit 0; fi
out="$PWD/artifacts"
mkdir -p "$out"
sign=(CODE_SIGNING_ALLOWED=NO)
if [[ "${SIGN_BUILD:-0}" == 1 ]]; then
  sign=("STREAK_TEAM=${DEVELOPMENT_TEAM:?Provide DEVELOPMENT_TEAM for signing}")
  if [[ -n "${IOS_MAIN_PROFILE_NAME:-}" ]]; then
    sign+=(CODE_SIGN_STYLE=Manual "CODE_SIGN_IDENTITY=Apple Distribution"
      "STREAK_MAIN_PROFILE=$IOS_MAIN_PROFILE_NAME"
      "STREAK_WIDGET_PROFILE=${IOS_EXTENSION_PROFILE_NAME:?Missing widget profile}")
  fi
fi
xcodebuild -project StreakNative.xcodeproj -scheme StreakSaver -configuration Release \
  -destination 'generic/platform=iOS' -derivedDataPath "$out/build" \
  "MARKETING_VERSION=${VERSION:-1.0.0}" "CURRENT_PROJECT_VERSION=${VERSION_CODE:-1}" \
  "${sign[@]}" build
app="$out/build/Build/Products/Release-iphoneos/StreakSaver.app"
test -f "$app/StreakSaver"
test -f "$app/PlugIns/StreakSaverExtension.appex/StreakSaverExtension"
test -f "$app/PRIVACY.md"
test "$(/usr/libexec/PlistBuddy -c 'Print :NSSupportsLiveActivities' "$app/Info.plist")" = true
stage="$(mktemp -d "$out/package.XXXXXXXX")"
trap 'rm -rf "$stage"' EXIT
mkdir -p "$stage/Payload"
ditto "$app" "$stage/Payload/StreakSaver.app"
cd "$stage"
ditto -c -k --keepParent Payload StreakSaver.ipa
unzip -tq StreakSaver.ipa
mv StreakSaver.ipa "$out/StreakSaver.ipa"
