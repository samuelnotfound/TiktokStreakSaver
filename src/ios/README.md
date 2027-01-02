# Streak Saver for iPhone

The iOS 17 app uses SwiftUI. The main target handles sign-in, settings, Shortcuts and the Rust sender. The WidgetKit extension shares settings and run history through an App Group. A widget request opens the host app to start the run.

## Install a workflow build

1. Open [Streak Saver Nightly](../../../../actions/workflows/ios-build.yml) and choose a successful run on the branch you want.
2. Download **StreakSaver-iOS-unsigned** and unzip it.
3. Sign the IPA using your own Apple development or distribution setup. The app and widget need compatible signing profiles and the same App Group. An unsigned IPA cannot install directly on an iPhone.

If signing removes the shared group, the app can still use its own storage but the widget cannot share its data. To schedule daily messages, follow [the Shortcuts setup guide](../../docs/ios-limitations.md).

## Build on macOS

Install Xcode 26 or later with the iOS SDK, XcodeGen 2.45.1 or later, Python 3 and a stable Rust toolchain through rustup. Xcode compiles the layered [app icon](StreakSaverHost/AppIcon.icon) for iOS 26 and generates flat icons for earlier versions. Run these commands at the root of the repository.

```sh
DEVICE_ONLY=1 bash src/ios/build.sh
```

This builds the Rust static library, generates the Xcode project, builds both device targets and checks the unsigned archive at `src/ios/artifacts/StreakSaver.ipa`.

To use the simulator or configure signing in Xcode, generate the project with simulator libraries too.

```sh
GENERATE_ONLY=1 bash src/ios/build.sh
open src/ios/StreakNative.xcodeproj
```

Choose the **StreakSaver** scheme. Set a development team for both targets. If your team uses its own identifiers, keep the widget bundle ID under the app ID and update both entitlements and the shared App Group constant together. Make durable changes in [project.yml](project.yml) because XcodeGen regenerates the project.

Read [iOS limitations](../../docs/ios-limitations.md) before relying on scheduled sends.
