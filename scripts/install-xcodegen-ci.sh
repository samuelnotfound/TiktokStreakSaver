#!/usr/bin/env bash
set -euo pipefail

# Use the universal release binary to avoid compiling XcodeGen on each new Mac.
version=2.49.1
archive="$RUNNER_TEMP/xcodegen.zip"
curl -fsSL --retry 2 --max-time 45 \
  "https://github.com/yonaskolb/XcodeGen/releases/download/$version/xcodegen.zip" -o "$archive"
echo "85a9fc411a8d0c1679093b9cd56f6cc4d6b360758eb8a0819cc730e10730f63b  $archive" | shasum -a 256 -c -
ditto -x -k "$archive" "$RUNNER_TEMP"
"$RUNNER_TEMP/xcodegen/bin/xcodegen" --version
echo "$RUNNER_TEMP/xcodegen/bin" >> "$GITHUB_PATH"
