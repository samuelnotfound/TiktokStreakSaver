# iOS signing

Follow the [SwiftUI build guide](../src/ios/README.md) for local builds, simulators and unsigned workflow artifacts. The regular iOS build on main does not need an Apple certificate.

## Signed device builds

Use a Mac with Xcode, XcodeGen, Python 3 and rustup. Select a signing team in Xcode and make sure both targets can use the same App Group. With automatic signing configured, build the signed IPA from the repository root.

```sh
export DEVELOPMENT_TEAM=YOUR_TEAM_ID
SIGN_BUILD=1 DEVICE_ONLY=1 bash src/ios/build.sh
```

The IPA is written to `src/ios/artifacts/StreakSaver.ipa`. For local manual signing, also set `IOS_MAIN_PROFILE_NAME` and `IOS_EXTENSION_PROFILE_NAME` to the installed distribution profiles.

## Signed releases on GitHub Actions

Only [the release workflow](../.github/workflows/ios-release.yml) uses the following secrets. It publishes an IPA and updates the AltStore feed.

| Secret | Purpose |
|--------|---------|
| `IOS_DEVELOPMENT_TEAM` | Apple signing team ID |
| `IOS_DISTRIBUTION_CERTIFICATE_BASE64` | Base64 `.p12` distribution certificate |
| `IOS_DISTRIBUTION_CERTIFICATE_PASSWORD` | P12 password |
| `IOS_PROVISIONING_PROFILE_BASE64` | Base64 `.mobileprovision` for `com.samuelnotfound.tiktokstreaksaver` |
| `IOS_EXTENSION_PROVISIONING_PROFILE_BASE64` | Profile for `com.samuelnotfound.tiktokstreaksaver.StreakSaverExtension` |

Entitlements must include App Group `group.com.samuelnotfound.tiktokstreaksaver` on **both** the main app and the widget extension.

[Release checklist](ios-altstore-release.md)
