<p align="center">
  <img src="docs/imgs/icon.png" alt="Streak Saver" width="104" height="104"/>
</p>

<h1 align="center">Streak Saver</h1>

<p align="center"><strong>Keep up with TikTok streaks on Android and iPhone.</strong></p>
<p align="center">
  <a href="#what-this-fork-adds">What’s different</a> ·
  <a href="#get-started">Get started</a> ·
  <a href="#how-it-works">How it works</a> ·
  <a href="#build-from-source">Build</a> ·
  <a href="PRIVACY.md">Privacy</a>
</p>

Streak Saver finds your TikTok streaks, sends a daily message to friends you haven’t messaged yet and can remind you who hasn’t replied. Your friends still need to write back to keep each streak going.

> [!IMPORTANT]
> **Newly imported friends start enabled. Auto-restore is on by default.** A send run can use one of your limited TikTok restores. Review **Friends** and **Settings → Auto-restore streaks** before scheduling your first run.

## What this fork adds

[Jon2G’s original Streak Saver](https://github.com/Jon2G/TiktokStreakSaver/blob/ee50c6ce556b1a269af738e4363db52d4fb568ba/README.md) opens TikTok’s web inbox to send messages. This fork uses an embedded browser for sign-in, then sends through TikTok’s unofficial messaging service. Changes to the web page’s buttons and text fields no longer affect the sender.

| Feature | What it means for you |
| --- | --- |
| Automatic streak import | Find active and fading private streaks without typing usernames or scrolling through your inbox. |
| Account matching | A linked friend keeps the same TikTok account ID when they change usernames. The app follows that ID and flags the change. |
| Streak recovery | See remaining restores when TikTok provides them. Restore an eligible streak yourself or let a send run try automatically. |
| Per-chat results | See which messages appeared in the chat, which checks stopped a send and which attempts still need verification. |
| One client for both platforms | The Kotlin and SwiftUI apps use the same [Rust client](src/streak-dm) for streak counts, messaging and restores. Each platform handles its own scheduling. |

### Why not fork Feener?

[Feener](https://github.com/eulfn/tiktok-streak-saver/tree/v5.4.1#how-it-works) inspired the evening check and quiet-group messaging. It uses TikTok’s web inbox and estimates streak lengths from milestone notices and chat activity.

We built around TikTok’s streak records so both platforms can read the reported day count, fading time and restore deadline even when older notices are missing. TikTok can change these unofficial services. If a refresh fails, the last known count may stay visible.

## Get started

1. Tap **Log in to TikTok**. Check the signed-in account in **Settings → TikTok account**.
2. Open **Friends** and turn off anyone you want to exclude. Use **+** to add a username or an exact group name. An existing conversation can receive messages even before it has a streak.
3. Write your **Streak message** on Home or turn on **Randomize messages**. Use **Choose recipients** for a one-time selection.
4. Schedule each account on one device to avoid duplicates. Pending sends are tracked locally.

### Android 7.0 or newer

Install an APK from [Releases](../../releases) when available, download the **StreakSaver-Android** artifact from a successful [Android build](../../actions/workflows/ci.yml), or [build locally](#build-from-source). The APK supports ARM64 and x86-64. Test builds can use different signing keys.

In **Settings → Daily automation**, enable **Scheduled runs**, choose a fixed time or an interval, and set **Evening check → Check time**. The **Background activity** section on the same screen shows battery restrictions, alarm access and notification settings.

**Send on low battery** is on by default. With scheduling enabled, Android’s low-battery warning can trigger one early run per day for friends still due. The app process must be running, and the phone needs a connection and enough power to finish.

### iOS 17 or newer

Download **StreakSaver-iOS-unsigned** from a successful [iOS build](../../actions/workflows/ios-build.yml), unzip it and [sign the app and widget](src/ios/README.md). The widget needs a shared App Group. The SwiftUI interface uses Liquid Glass on iOS 26.

In **Shortcuts → Automation**, create two **Time of Day** automations and select **Run Immediately**.

| When | Shortcuts action |
| --- | --- |
| Daily send | Maintain TikTok Streaks |
| Evening | Check Streak Replies |

Both actions open Streak Saver. Choose times when your phone is usually unlocked. iOS can interrupt a run if the app leaves the foreground. See [iPhone scheduling limits](docs/ios-limitations.md).

## How it works

### Finding friends and reading flames

The app matches saved account IDs against TikTok’s private streak list before loading names, photos or chat history. That’s why a flame can appear while a reply check is still pending. A missing photo won’t block import. An unverified new account stays out of scheduled sends.

In **Friends**, tap a row to edit it. Swipe left, tap **Delete**, then **Remove** to exclude it from automatic imports. Your TikTok chat stays intact. **Import from TikTok** adds eligible removed friends back and enables them again. Importing alone sends nothing.

| In Friends | Meaning |
| --- | --- |
| Orange flame | The streak is active. The number is TikTok’s reported day count. |
| Gray flame | The streak is fading and still has time left. |
| Waiting for a reply | You wrote today and the app hasn’t seen a message from this friend today. |
| Replied, with a time | The latest message the app saw from this friend today, even if they wrote first. |
| Restore by, with a deadline | The streak ended and TikTok reported a restore window. Eligibility still needs to be checked. |

### Sending and confirming a message

If you’ve already messaged three of ten enabled friends in TikTok, **Daily Automation Progress** can show three sent before the first run. The app checks each conversation and skips anyone it can see you’ve messaged since local midnight.

If an inbox page stalls, the app retries it and keeps earlier pages. It can sometimes recover a reply time from a streak’s conversation ID. Sending still requires a verified chat.

After sending, the app checks TikTok’s acknowledgement and looks for the new message ID and matching text in that chat. It can read the chat up to three times without resending. Open **Home → Last run** for the result per chat.

| Result | What happened |
| --- | --- |
| Confirmed | The message appeared in the intended chat. The recipient may not have read it yet. |
| Not sent | A check failed before submission. For example, the inbox didn’t load far enough to verify the chat. |
| Rejected | TikTok declined the submission. |
| Unconfirmed | The app tried to send but couldn’t verify the result. Check the conversation in TikTok. |
| On hold | An earlier attempt is still uncertain. The app blocks a repeat for the rest of the local day. |

### Evening check and groups

The evening check can remind you about missing replies and restore deadlines. It never sends a follow-up private message. **Message quiet groups** is on by default. An enabled group can receive one message if the app verifies that nobody has written today. Turn this option off for a read-only evening check.

### Restoring a streak

A daily send run can attempt **Auto-restore** for a lost one-to-one streak. To choose manually, turn it off in **Settings** and tap **Restore streak** beside an eligible friend.

The app verifies both accounts, checks when the streak ended and requires an open restore window and at least one remaining restore. It records the attempt to avoid spending another restore on the same loss. It reports success only after TikTok shows the streak active again with at least its previous day count. Groups are excluded.

[Read the technical guide](docs/how-it-works.md) for the login flow, account matching, message checks, restore rules and troubleshooting.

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
