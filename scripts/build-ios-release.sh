#!/usr/bin/env bash
# Build a signed StreakSaver.ipa for AltStore + refresh dist/altstore/source.json
#
# Prerequisites:
#   - macOS, full Xcode, Apple ID signed in (Xcode → Settings → Accounts)
#   - At least one "Apple Development" certificate in Keychain (create via Xcode if missing)
#   - App Group enabled for com.samuelnotfound.tiktokstreaksaver (+ extension) in developer.apple.com
#
# Usage:
#   export DEVELOPMENT_TEAM=XXXXXXXXXX
#   ./scripts/build-ios-release.sh [version] [git-tag]
#
# Examples:
#   ./scripts/build-ios-release.sh 1.0.0 ios-v1.0.0
#   ./scripts/build-ios-release.sh 2.2.0 ios-v2.2.0
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION="${1:-1.0.0}"
TAG="${2:-ios-v$VERSION}"
OUT="$ROOT/release-out"

if ! command -v xcodebuild >/dev/null 2>&1; then
  echo "Full Xcode is required." >&2
  exit 1
fi

if [ -z "${DEVELOPMENT_TEAM:-}" ]; then
  echo "DEVELOPMENT_TEAM is not set." >&2
  echo "" >&2
  echo "Find it in https://developer.apple.com/account → Membership (Team ID)," >&2
  echo "or Xcode → Settings → Accounts → [your team] → Team ID." >&2
  echo "" >&2
  echo "  export DEVELOPMENT_TEAM=XXXXXXXXXX" >&2
  exit 1
fi

if ! security find-identity -v -p codesigning 2>/dev/null | grep -q "Apple Development\|Apple Distribution\|iPhone Developer"; then
  echo "No iOS code signing certificate in Keychain." >&2
  echo "Open Xcode → Settings → Accounts → your Apple ID → Manage Certificates…" >&2
  echo "→ + → Apple Development. Then run this script again." >&2
  exit 1
fi

SIGN_BUILD=1 DEVICE_ONLY=1 VERSION="$VERSION" bash "$ROOT/src/ios/build.sh"
mkdir -p "$OUT"
cp "$ROOT/src/ios/artifacts/StreakSaver.ipa" "$OUT/StreakSaver.ipa"
bash "$ROOT/scripts/update-altstore-source.sh" "$OUT/StreakSaver.ipa" "$TAG"
