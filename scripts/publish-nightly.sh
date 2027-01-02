#!/usr/bin/env bash
# Runs only after both device builds have passed on main.
set -euo pipefail
[[ "$GITHUB_REF" == refs/heads/main && "$GITHUB_RUN_NUMBER" =~ ^[0-9]+$ ]]
repo="repos/$GITHUB_REPOSITORY"
url="https://github.com/$GITHUB_REPOSITORY"
base="$url/releases/download/nightly"
feed="dist/altstore/source.json"
if [[ "$(git ls-remote origin refs/heads/main | cut -f1)" != "$GITHUB_SHA" ]]; then
  echo "A newer main commit superseded this build."
  exit 0
fi

prefix=""
cd release-out
mv StreakSaver-AltStore.ipa StreakSaver.ipa
files=(StreakSaver.apk StreakSaver.ipa SHA256SUMS.txt)
sha256sum StreakSaver.apk StreakSaver.ipa > SHA256SUMS.txt
jq -e --arg build "$GITHUB_RUN_NUMBER" --arg ipa "$base/StreakSaver.ipa" \
  --argjson bytes "$(stat -c%s StreakSaver.ipa)" '
  .apps[0] | .bundleIdentifier == "com.samuelnotfound.tiktokstreaksaver"
  and .downloadURL == $ipa and .size == $bytes and .buildVersion == $build
  and (.appPermissions.entitlements | index("com.apple.security.application-groups") != null)
  and (.versions | length == 1) and .versions[0].downloadURL == $ipa
  and .versions[0].size == $bytes and .versions[0].buildVersion == $build
' "../$feed" >/dev/null

cat > notes.md <<EOF
**Build $GITHUB_RUN_NUMBER** · [Build checks]($url/actions/runs/$GITHUB_RUN_ID) · [Changelog]($url/blob/main/CHANGELOG.md#unreleased)

Nightly tracks development on main. Updates replace the files below and may contain bugs.

- [Android 7+]($base/StreakSaver.apk) · Signed APK for ARM64 and x86-64.
- [iOS 17+]($base/StreakSaver.ipa) · Sign with your sideloading tool. Keep the widget extension for Live Activities and the Home Screen widget.
- [AltStore and SideStore source](https://raw.githubusercontent.com/$GITHUB_REPOSITORY/main/$feed) · [Checksums]($base/SHA256SUMS.txt)

Review enabled chats before scheduling. Auto-restore can use limited restores. Automated messages can put your TikTok account at risk.
EOF

old_tag=$(git ls-remote origin refs/tags/nightly | cut -f1)
if [[ -z "$old_tag" ]]; then
  gh release create nightly --target "$GITHUB_SHA" --title "Streak Saver Nightly" \
    --prerelease --latest=false --notes-file notes.md "${files[@]}"
  old_tag=$(git ls-remote origin refs/tags/nightly | cut -f1)
else
  # Stage and verify every upload before moving any working download.
  prefix="next-$GITHUB_RUN_ID-$GITHUB_RUN_ATTEMPT"
  for file in "${files[@]}"; do
    cp "$file" "$prefix-$file"
    gh release upload nightly "$prefix-$file"
  done
fi

assets=$(gh api "$repo/releases/tags/nightly" --jq '.assets')
asset_id() {
  jq -er --arg name "$1" '.[] | select(.name == $name) | .id' <<<"$assets"
}
for file in "${files[@]}"; do
  digest="sha256:$(sha256sum "$file" | cut -d' ' -f1)"
  jq -e --arg name "${prefix:+$prefix-}$file" --arg hash "$digest" \
    'any(.[]; .name == $name and .digest == $hash and .state == "uploaded")' <<<"$assets" >/dev/null
done

rename_asset() {
  gh api --silent --method PATCH "$repo/releases/assets/$1" -f name="$2"
}
rollback=()
restore_names() {
  local i
  for ((i=${#rollback[@]}-1; i>=0; i--)); do
    rename_asset ${rollback[i]} || echo "::error::Check release asset ${rollback[i]}"
  done
}
if [[ -n "${prefix:-}" ]]; then
  trap restore_names EXIT
  for file in "${files[@]}"; do
    old=$(asset_id "$file")
    new=$(asset_id "$prefix-$file")
    rename_asset "$old" "$prefix-previous-$file"
    rollback+=("$old $file")
    rename_asset "$new" "$file"
    rollback+=("$new $prefix-$file")
  done
  gh release edit nightly --title "Streak Saver Nightly" --prerelease --latest=false --notes-file notes.md
fi

cd ..
git config user.name 'github-actions[bot]'
git config user.email '41898282+github-actions[bot]@users.noreply.github.com'
git add "$feed"
if ! git diff --cached --quiet; then
  git commit -m "Update Nightly source for build $GITHUB_RUN_NUMBER"
fi
git push --atomic --force-with-lease="refs/tags/nightly:$old_tag" origin \
  HEAD:refs/heads/main "$GITHUB_SHA:refs/tags/nightly"
trap - EXIT
if [[ -n "${prefix:-}" ]]; then
  for file in "${files[@]}"; do
    gh api --silent --method DELETE "$repo/releases/assets/$(asset_id "$file")"
  done
fi
