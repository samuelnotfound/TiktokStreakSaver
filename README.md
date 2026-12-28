<p align="center">
  <img src="docs/imgs/icon.png" alt="Streak Saver" width="104" height="104"/>
</p>

<h1 align="center">Streak Saver</h1>

<p align="center"><strong>Keep up with your TikTok streaks on Android and iPhone.</strong></p>
<p align="center">
  <a href="#get-started">Get started</a> ·
  <a href="#whats-different-in-this-fork">What’s different</a> ·
  <a href="#build-from-source">Build</a> ·
  <a href="PRIVACY.md">Privacy</a>
</p>

Streak Saver finds your existing TikTok streaks and sends a daily message to enabled friends. Already sent a message yourself? If it shows up in the recent chat history, Streak Saver skips that friend for the day.

A streak takes both of you. In the evening, Streak Saver checks who still hasn’t written back and reminds **you**. Your friend won’t get another message. Groups get just one check in the evening, and only quiet groups get a message.

## Get started

You need a TikTok account, an internet connection and an existing conversation with each person or group. A conversation can be added before it has a streak.

1. **Sign in to TikTok** in the app. Check the account name and photo in **Settings**.
2. **Review your chats in Friends.** Both apps automatically add active and fading one-to-one streaks with their TikTok usernames, names when available and day counts. **New friends are enabled for scheduled runs.** Turn off anyone you want to skip. Removing a friend excludes them from future automatic imports. Add other chats by username or exact group name.
3. **Choose your message.** Write your own or turn on **Randomize messages** to pick from the built-in list for each chat.
4. **Set a schedule** using the instructions below. Enable only the chats you want included.
5. **Check History** after the first run. Open a run to see which sends TikTok confirmed and which need attention.

> **Android users** · Auto-restore is on by default. A manual or scheduled run can spend one of your limited TikTok restores on an eligible friend. Turn off **Settings → Auto-restore streaks** if you’d rather choose when to use them. You can still tap **Restore** in Friends. Groups are excluded.

### Android 7.0 or newer

Install the APK from [Releases](../../releases) if a build of this fork is available, or [build it locally](#build-from-source). Allow installation from the app you use to open the APK.

In **Settings**, turn on **Scheduled runs**. Choose **Daily Schedule** for a fixed time or **Run Interval** for a recurring check. Set **Evening check** for a time when your friends have had a chance to reply. Allow notifications, alarms and background activity when prompted. Android can delay a run if the device is offline or battery restrictions are in effect.

### iOS 17 or newer

Download **StreakSaver-iOS-unsigned** from a successful [iOS SwiftUI build](../../actions/workflows/ios-build.yml) and extract the IPA. It needs signing before installation. See the [iPhone build guide](src/ios/README.md).

In **Shortcuts → Automation**, create two daily **Time of Day** automations. Choose **Run Immediately** for each.

| When | Streak Saver action | What happens |
| --- | --- | --- |
| Your usual send time | **Maintain TikTok Streaks** | Messages enabled friends who still need one today. |
| Evening | **Check Streak Replies** | Checks for missing replies and restore deadlines. Messages enabled groups only if nobody has written today. |

Both actions open Streak Saver. Choose times when your iPhone is usually unlocked. [iOS limitations](docs/ios-limitations.md) still apply.

## What’s different in this fork

This fork builds on [Jon2G’s Streak Saver](https://github.com/Jon2G/TiktokStreakSaver) and borrows [Feener’s](https://github.com/eulfn/tiktok-streak-saver) day-and-night home screen, progress calendar and evening routine.

| Feature | How it works here |
| --- | --- |
| Sending | The original app and Feener send through TikTok’s website. Here, Android and iOS share a Rust client that talks directly to TikTok. Sending no longer depends on finding buttons or typing into a hidden web page. An in-app browser is still used for sign-in. |
| Streak length | Feener estimates days from chat milestones and message history. This fork reads the day count TikTok returns through its unofficial mobile API. If a count is unavailable, the app doesn’t estimate one. |
| Changed usernames | Once a friend is linked to a TikTok account ID, the app can follow that account through a rename. It stops if it can’t verify the match. Group names must match a single conversation. |
| Send confirmation | The sender checks for a server message ID and looks for the outgoing message in that same conversation. An uncertain result is marked **unconfirmed** and held back from automatic resending that day. |
| Home screen | The sky changes with local time. Settings shows your TikTok profile photo, display name and @username when available. Times follow your device’s 12-hour or 24-hour setting. The calendar shows successful app runs, separate from each friend’s TikTok streak. |
| iPhone | A native SwiftUI app uses the same sender as Android. Shortcuts handles scheduling. |

### Reading your streaks

- **A flame and a number** show the last streak length reported by TikTok. A gray flame can appear as a streak fades. Check the reply status and any restore deadline alongside it.
- **Waiting for a reply** means the app saw a message from you today and hasn’t seen one from your friend today. The evening reminder goes to you.
- **Could not verify the original TikTok account** means the sender stopped before sending. You can select just one friend, but TikTok must return enough inbox data to identify your account. A single one-to-one conversation in the entire inbox is insufficient. Check the signed-in account and the saved username.
- **Unconfirmed** means the app couldn’t verify the send. Check the conversation in TikTok before trying again. A confirmed send shows that the message appeared in the chat. It doesn’t tell you whether your friend read it.

Automatic import runs after sign-in and refreshes periodically when you open the app or a scheduled run starts. Import itself sends no messages and uses no restores. It keeps your custom names and disabled switches. **Import from TikTok** in Friends also brings back active and fading streaks you removed. Recovered friends start enabled.

On Android you can restore eligible friendships, see remaining restores when TikTok reports them and export friends or diagnostic logs. On iPhone, use TikTok itself to restore an eligible streak.

## Build from source

Run these commands from the repository root. Both platforms use [the shared Rust sender](src/streak-dm), Python 3 and Rust installed with rustup.

**Android** uses C#, XAML and .NET MAUI 9. Install JDK 17, Android SDK 35 and the Android NDK. Set `ANDROID_HOME` and `ANDROID_NDK_HOME` to their installation directories.

```sh
dotnet workload install maui-android
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android i686-linux-android
dotnet build src/TiktokStreakSaver/TiktokStreakSaver.csproj -f net9.0-android -c Debug
```

**iOS** uses SwiftUI, App Intents and WidgetKit. On a Mac with Xcode and XcodeGen installed, build an unsigned iPhone IPA with this command.

```sh
DEVICE_ONLY=1 bash src/ios/build.sh
```

The build writes `src/ios/artifacts/StreakSaver.ipa`. The [iOS workflow](.github/workflows/ios-build.yml) runs the same build on GitHub Actions.

## Privacy and account access

Your settings, chat list and run history stay on your device. Streak Saver sends session cookies, chat identifiers and messages directly to TikTok to read conversations, check streaks and send messages. Android also contacts GitHub for updates. There are no analytics, ads, third-party tracking SDKs or developer-operated servers. See the full policy in [PRIVACY.md](PRIVACY.md).

Streak Saver is unofficial and independent of TikTok. TikTok can change its services, reject a request or expire a session. Automation may put your account at risk. Review TikTok’s terms and use the app responsibly.

## Credits and license

- [Jon2G](https://github.com/Jon2G/TiktokStreakSaver) created the original Streak Saver.
- [Feener](https://github.com/eulfn/tiktok-streak-saver) inspired the home screen, daily checks and reminders.
- [etrnkz/tiktok-api-rs](https://github.com/etrnkz/tiktok-api-rs) provided the basis for the Rust messaging client. See its [license](src/streak-dm/LICENSE.tiktok-api-rs).
- [RusdiEneri](https://github.com/RusdiEneri/TiktokStreakSaver/commit/cca1651688862e0fbb87eace55b64cc8549b672e) contributed the original login navigation fixes.

[MIT License](LICENSE) · [Changelog](CHANGELOG.md)
