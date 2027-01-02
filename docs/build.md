# Building and testing Streak Saver

[User guide](../README.md) · [Technical guide](how-it-works.md)

Run the commands from the repository root. Both platforms use Python 3 and a stable Rust toolchain installed through rustup. The shared client uses [Cargo.lock](../src/streak-dm/Cargo.lock). The [messaging build script](../scripts/build-messaging.py) compiles the library for each selected target.

## Nightly

[Streak Saver Nightly](../.github/workflows/ios-build.yml) builds both apps on pushes to `main`. For a manual run, select `main` and **Build both apps and publish Nightly from main**. Leave it off for an iPhone test build. Pull requests run Android checks without the release keys.

- The workflow run number identifies both packages. Keep the existing workflow file so the counter continues. A later stable Android release needs a version code above the last published Nightly.
- The Android job uses `ANDROID_KEYSTORE_BASE64` and `ANDROID_SIGNING_PASSWORD` from GitHub Actions secrets. It checks the signing certificate against the one used for existing installs.
- After both jobs pass, the [publisher](../scripts/publish-nightly.sh) checks the downloads, updates the `nightly` tag and replaces the APK, IPA and checksums on the [same release](https://github.com/samuelnotfound/TiktokStreakSaver-iOS-Android/releases/tag/nightly). The [source](../dist/altstore/source.json) tracks only the current build because its download URL is reused.
- A source-only commit keeps existing subscriptions up to date without triggering another build. Track user-facing changes under [Unreleased](../CHANGELOG.md#unreleased).

## Android

The [Android workflow](../.github/workflows/ci.yml) uses the [shared build action](../.github/actions/build-android/action.yml). Its tool versions are listed below.

| Tool | Version or setting |
| --- | --- |
| JDK | 17 |
| Gradle | 8.11.1 on `PATH` |
| Android SDK | Platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME` to the SDK directory. |
| Android NDK | 28.2.13676358. Set `ANDROID_NDK_HOME` to that NDK directory. |
| Gradle dependencies | Android plugin 8.9.2, Kotlin 2.1.20 and Material Components 1.12.0, declared in [build.gradle](../src/android/build.gradle) |

```sh
rustup target add aarch64-linux-android x86_64-linux-android
python3 scripts/build-android.py
```

[The packaging script](../scripts/build-android.py) builds the Rust libraries and JNI bridge for ARM64 and x86-64, copies the privacy policy and icon, runs the Gradle release build, then signs and verifies the APK. The output is `build/StreakSaver-<version>.apk`. The app requires Android 7.0 or newer.

- **Signing** uses the local Android debug keystore by default. For a release build, configure `ANDROID_KEYSTORE` and `ANDROID_SIGNING_PASSWORD` outside the repository. The script uses the same password for the keystore and key. Android requires a compatible signing identity for an in-place update. A workflow test build may use a different key from a release.
- **Offline preview** uses `python3 scripts/build-android.py --preview`. It creates `build/StreakPreview.apk` under a separate app ID with sample data. The preview manifest removes network permissions, the background components and the login activity. Use it for layout checks. It cannot verify a live login, send or restore.
- **Reusing native libraries** with `--reuse-rust` requires matching, previously built libraries under `src/streak-dm/artifacts/android/`. Rebuild normally after changing Rust or the native interface.

## iPhone

Use macOS, Xcode 26 with the iOS SDK and XcodeGen. The [project configuration](../src/ios/project.yml) targets iOS 17 and later.

```sh
DEVICE_ONLY=1 bash src/ios/build.sh
```

[The build script](../src/ios/build.sh) installs the Rust target, builds the static library, generates the Xcode project and builds both the app and its widget. It checks for both executables and the bundled privacy policy, packages the app and tests the archive. The output is `src/ios/artifacts/StreakSaver.ipa`.

The default IPA is unsigned. See [iPhone installation and Xcode setup](../src/ios/README.md) and [signing](ios-signing.md). The app and extension need compatible profiles and the same App Group for shared data. Edit `project.yml` for durable project changes because XcodeGen regenerates the Xcode project.

For simulator libraries and an Xcode project without packaging a device IPA, run the following on a Mac.

```sh
GENERATE_ONLY=1 bash src/ios/build.sh
open src/ios/StreakNative.xcodeproj
```

## Regression checks

These checks use test data. No TikTok account is needed. The first run may download dependencies.

### Rust

```sh
cargo test --locked --manifest-path src/streak-dm/Cargo.toml
```

The tests cover conversation identity, partial inbox pages, read-only recovery, message receipts, streak matching and restore eligibility.

### Kotlin

The [Android check](../src/android/tests/ImportTest.kt) uses an in-memory preferences implementation. The following example uses a POSIX shell with Kotlin 2.1.20 on `PATH`. Point `JSON_JAR` to the `org.json:json:20250517` JAR. The [build action](../.github/actions/build-android/action.yml) contains the download and checksum.

```sh
out="$(mktemp -d)"
cp="$JSON_JAR:$ANDROID_HOME/platforms/android-35/android.jar"
kotlinc src/android/kotlin/Model.kt src/android/kotlin/PhotoFiles.kt src/android/kotlin/RunRecovery.kt src/android/tests/ImportTest.kt \
  -cp "$cp" -include-runtime -d "$out/tests.jar"
java -cp "$out/tests.jar:$cp" com.samuelnotfound.tiktokstreaksaver.ImportTestKt
```

This checks imports, retained settings, account conflicts, reply labels, low-battery eligibility, scheduling and run outcomes. It does not render the Android interface.

### Swift

The [iOS workflow](../.github/workflows/ios-build.yml) runs [the Swift checks](../src/ios/Tests/main.swift) before packaging. Use Bash on macOS.

```sh
out="$(mktemp -d)"
(
  cd src/ios
  swiftc StreakEngine/StreakEngine/{SharedConstants,SharedSettings,AppGroupSupport,ChatSnapshot}.swift \
    StreakSaverHost/StreakMerge.swift StreakSaverHost/PhotoFiles.swift Tests/main.swift -o "$out/check-import"
  "$out/check-import"
)
```

These checks exercise directory merges, removed friends, saved IDs, partial snapshots, photo refresh and delivery summaries. Testing notification delivery, app signing, widget data sharing or actual device scheduling requires separate platform checks.
