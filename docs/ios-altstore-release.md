# Publishing an iOS build to AltStore

[Nightly](build.md#nightly) publishes the current iPhone build to [AltStore Classic and SideStore](https://raw.githubusercontent.com/samuelnotfound/TiktokStreakSaver-iOS-Android/main/dist/altstore/source.json). The IPA carries ad hoc signatures for the app and widget so the sideloading tool can see their App Group when it signs them for your device. The standard unsigned IPA is also available in the workflow artifacts.

## Signed releases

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

Open [Add to AltStore Classic](https://altstore.io/source/raw.githubusercontent.com/samuelnotfound/TiktokStreakSaver-iOS-Android/main/dist/altstore/source.json) on your iPhone or paste the [raw source URL](https://raw.githubusercontent.com/samuelnotfound/TiktokStreakSaver-iOS-Android/main/dist/altstore/source.json) into AltStore. Select **Streak Saver** and keep its extension for the widget. After installation, sign in and open **Settings → Daily automation** to set up Shortcuts.
