<p align="center">
  <img src="docs/imgs/icon.png" alt="Streak Saver" width="104" height="104"/>
</p>

<h1 align="center">Streak Saver</h1>

<p align="center"><strong>Keep up with TikTok streaks on Android and iPhone.</strong></p>
<p align="center">
  <a href="#get-started">Get started</a> ·
  <a href="#how-it-works">How it works</a> ·
  <a href="#build-from-source">Build</a> ·
  <a href="PRIVACY.md">Privacy</a>
</p>

Streak Saver finds your existing streaks, shows how many days you’ve kept them going, and sends your daily message to enabled friends. If you’ve already written to someone today, the app skips them when it can see that message in the chat.

**Auto-restore is on by default.** A send run can spend one of your limited TikTok restores on an eligible one-to-one streak. Turn off **Settings → Auto-restore streaks** if you want to choose each restore yourself.

## Get started

1. Tap **Log in to TikTok**. Check your picture, name and username in **Settings → TikTok account**.
2. Review **Friends** before scheduling. Newly imported friends start enabled. Use **+** to add a username or an exact group name, including a chat without a streak. You need an existing TikTok conversation.
3. Write a **Streak message** on Home or turn on **Randomize messages**. Use **Choose recipients** to send to a smaller selection.
4. Set up a daily send and an evening check. Tap **Last run** on Home to see what TikTok confirmed.

### Android 7.0 or newer

The Kotlin APK supports 64-bit ARM and x86 devices. Download a compatible APK from [Releases](../../releases) when available, or [build locally](#build-from-source). The [Android workflow](../../actions/workflows/ci.yml) also produces test APKs. Test builds can have different signing keys.

In **Settings → Daily automation**, enable **Scheduled runs**. Choose a fixed time or an interval, then set **Evening check → Check time**. Check **Settings → Background activity** for Battery Saver, optimization, background restrictions, alarms and notification access.

**Send on low battery** defaults to on. With scheduling enabled, Android’s low-battery warning can trigger an early run once a day for friends still due. It needs a running app process, network access and enough battery to complete the check. Android can delay background work. A powered-off phone cannot send.

### iOS 17 or newer

Download **StreakSaver-iOS-unsigned** from a successful [iOS build](../../actions/workflows/ios-build.yml), unzip it, and [sign the app and widget](src/ios/README.md). The widget needs a shared App Group. The interface uses Liquid Glass on iOS 26 and native controls on earlier versions.

Create two **Time of Day** automations in **Shortcuts → Automation**. Select **Run Immediately** and choose times when your phone is usually unlocked. Both actions open Streak Saver. See [iPhone scheduling limits](docs/ios-limitations.md).

| When | Shortcuts action |
| --- | --- |
| Daily send | Maintain TikTok Streaks |
| Evening | Check Streak Replies |

## How it works

- **Home** shows Daily Automation Progress, including live streaks, friends messaged today, fading streaks and how many private chats still need a message. **See who got it** opens History.
- **Friends** combines people and groups. Tap a row to edit. Swipe left, tap **Delete**, then confirm in the row. This keeps the chat in TikTok and excludes the friend from automatic imports. **Import from TikTok** brings back removed active and fading streaks and enables them again. Import itself sends nothing.
- **Flames and replies** come from two separate checks. TikTok supplies the day count and the time the flame turns gray. The app reads recent messages to show **Waiting for a reply** or **Replied** with the time in your device’s format. Someone writing today counts even if they messaged first.
- **Daily sends** check the account and recent conversation before sending. A confirmed send means the new message appeared in that chat. If the result is unconfirmed, check TikTok before trying again. The app holds that recipient out of automatic repeats for the day.
- **Evening check** can remind you about missing replies and restore deadlines. It never sends another private message. With **Message quiet groups** on, enabled groups can get one message if nobody has written today.
- **Streak restorer** checks the friend, lost streak, deadline and remaining restores before trying. Friends shows the remaining count when TikTok supplies it. You can also tap **Restore** on an eligible chat. Groups are excluded. The app rechecks TikTok before reporting a successful restore.

[Read the technical guide](docs/how-it-works.md) for the login flow, chat matching, Rust calls, send confirmation, restore limits and troubleshooting.

## What’s different in this fork

[Jon2G’s Streak Saver](https://github.com/Jon2G/TiktokStreakSaver) provided the starting point. This fork uses Kotlin on Android, SwiftUI on iPhone and one Rust client for messaging and streaks. An embedded browser handles sign-in. Sending uses TikTok’s unofficial messaging service directly. A saved TikTok account ID helps keep a streak with the same person when they change usernames.

### Why not fork Feener?

[Feener](https://github.com/eulfn/tiktok-streak-saver) inspired the daily and evening routines. We wanted to keep the app small and share the same messaging logic across both platforms. Feener estimates streak length from chat milestones and activity. Streak Saver reads TikTok’s reported count when available. It doesn’t invent a day count from missing data.

## Build from source

Both builds need Python 3 and Rust installed through rustup. Run the commands from the repository root.

**Android** uses JDK 17, Gradle 8.11.1, Kotlin 2.1.20 and Material 3, Android SDK platform 35, Build Tools 35.0.0 and NDK r28c. Set `ANDROID_HOME` and `ANDROID_NDK_HOME`, and put `gradle` on your path. Gradle resolves the Kotlin plugin and Material library.

```sh
rustup target add aarch64-linux-android x86_64-linux-android
python3 scripts/build-android.py
```

The APK lands in `build/` and uses a local debug key by default. Add `--preview` to build a separate offline sample app without internet permission.

**iPhone** builds on macOS with Xcode 26 and XcodeGen. The [build script](src/ios/build.sh) packages the app and widget into `src/ios/artifacts/StreakSaver.ipa`.

```sh
DEVICE_ONLY=1 bash src/ios/build.sh
```

## Privacy

Settings, the friend list and run history stay on the device. The app sends session cookies and chat requests directly to TikTok. There are no analytics, ads or developer-operated servers. See [PRIVACY.md](PRIVACY.md) for what the app stores, transmits and clears on sign-out.

## Credits

- [Jon2G](https://github.com/Jon2G/TiktokStreakSaver) created the original Streak Saver.
- [Feener](https://github.com/eulfn/tiktok-streak-saver) inspired the daily checks and evening reminders.
- [etrnkz/tiktok-api-rs](https://github.com/etrnkz/tiktok-api-rs) provided the Rust messaging protocol and request format. See the [license](src/streak-dm/LICENSE.tiktok-api-rs).
- [RusdiEneri](https://github.com/RusdiEneri/TiktokStreakSaver/commit/cca1651688862e0fbb87eace55b64cc8549b672e) contributed the original login navigation fixes.

## Disclaimer

For educational purposes only. Automated messages can get a TikTok account limited or banned, at any speed. Use it in line with TikTok's Terms of Service.

## License

[MIT License](LICENSE) · [Changelog](CHANGELOG.md)
