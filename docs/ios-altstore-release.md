# Publishing an iOS build to AltStore

To try an unsigned build, use the [iPhone build guide](../src/ios/README.md). These instructions are for maintainers publishing a signed release. Read the [Shortcuts limitations](ios-limitations.md) before scheduling runs.

## GitHub Actions

Configure [signing for both targets](ios-signing.md) and check that the app and widget share the same App Group. The [release workflow](../.github/workflows/ios-release.yml) accepts a version through manual dispatch or an `ios-v` tag such as `ios-v1.0.0`. It creates a GitHub release, attaches `StreakSaver.ipa` and updates [the AltStore feed](../dist/altstore/source.json) on main.

## Local preparation

Use a Mac with Xcode, XcodeGen, Python 3 and rustup. Set the team ID and the repository that will host the IPA. Replace the example version and tag together.

```sh
export DEVELOPMENT_TEAM=YOUR_TEAM_ID
export GITHUB_REPOSITORY=OWNER/REPOSITORY
bash scripts/build-ios-release.sh 1.0.0 ios-v1.0.0
```

This writes `release-out/StreakSaver.ipa` and updates `dist/altstore/source.json` locally. Verify the bundle identifier, version, file size and release URL before publishing. The download URL must point to the same IPA that was used to generate the feed.

## Install from a published feed

Add the raw URL of that repository’s `dist/altstore/source.json` to AltStore. Check that it points to your intended build. After installation, sign in and open **Settings → Daily automation** to set up Shortcuts.
