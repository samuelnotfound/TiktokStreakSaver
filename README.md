<p align="center">
  <img src="docs/imgs/icon.png" alt="" width="96" height="96"/>
</p>

<h1 align="center">Streak Saver</h1>

<p align="center">
  Track TikTok streaks, schedule messages and restore eligible streaks on Android and iPhone.
</p>

<p align="center">
  <a href="https://github.com/samuelnotfound/TiktokStreakSaver-iOS-Android/releases/download/nightly/StreakSaver.apk"><strong>Download APK</strong></a> ·
  <a href="https://github.com/samuelnotfound/TiktokStreakSaver-iOS-Android/releases/download/nightly/StreakSaver.ipa"><strong>Download IPA</strong></a> ·
  <a href="https://github.com/samuelnotfound/TiktokStreakSaver-iOS-Android/releases/tag/nightly">Nightly release</a> ·
  <a href="CHANGELOG.md#unreleased">What’s new</a>
</p>

## 📥 Installation

**Nightly** is the latest development build. These links always point to the newest published APK and IPA. If you report a problem, include your platform and build number.

| Platform | How to install |
| --- | --- |
| Android 7+ | Open the [signed APK](https://github.com/samuelnotfound/TiktokStreakSaver-iOS-Android/releases/download/nightly/StreakSaver.apk). Allow your browser to install it if Android asks. |
| iOS 17+ · AltStore Classic | [Add the source](https://altstore.io/source/raw.githubusercontent.com/samuelnotfound/TiktokStreakSaver-iOS-Android/main/dist/altstore/source.json), then install **Streak Saver**. |
| iOS 17+ · SideStore | Add the source URL below to SideStore, then install **Streak Saver**. |

**AltStore and SideStore source**

```text
https://raw.githubusercontent.com/samuelnotfound/TiktokStreakSaver-iOS-Android/main/dist/altstore/source.json
```

For other iPhone sideloading tools, [download the IPA](https://github.com/samuelnotfound/TiktokStreakSaver-iOS-Android/releases/download/nightly/StreakSaver.ipa) and follow the [signing guide](src/ios/README.md). Keep the widget extension for Live Activities and the Home Screen widget. For iOS 27.0.1–27.2.1, see [Freeside’s compatibility notes](https://github.com/enzoreael/freeside).

## 🚀 Getting started

1. Tap **Log in to TikTok**. Streak Saver imports your current private streaks automatically.
2. Review **Friends**. Newly imported friends start enabled. Tap **+** to add a username or an exact group name, or choose **Import from TikTok** to bring back removed streaks.
3. Open **Settings → Message** to write your message or turn on **Randomize messages**.
4. **Auto-restore streaks** is on by default. A run can spend one of your limited TikTok restores. Turn it off in **Settings** if you prefer to restore streaks manually in **Friends**.

Tap **Send now** to start a run immediately. For automatic sends, check your schedule.

- **Android** enables scheduled runs on first sign-in. Under **Settings → Daily automation**, choose a fixed time or an interval of 1–23 hours. Check **Background activity** if a run is late.
- **iPhone** uses a [daily Shortcuts automation](docs/ios-limitations.md). Choose **Time of Day → Run Immediately** and add **Maintain TikTok Streaks**. It can run with the phone locked after the first unlock following a restart. A Live Activity shows progress if allowed.

During a run, **Home → Daily Automation Progress** shows which chat is being checked, what happened in each chat and how many are left. You can stop after the current chat. Open **Last run** for the results.

This fork uses `com.samuelnotfound.tiktokstreaksaver` so it can install alongside the original app. Enable scheduling in only one copy to avoid duplicate messages.

## ⚙️ How it works

Both apps use TikTok’s unofficial APIs to read streak counts, deadlines and remaining restores. Streak Saver remembers each verified friend’s account ID so it can recognize them after a username change.

**Direct API** is the default way to send. On Android, choose **Settings → Send mode → WebView** to send through TikTok’s website instead. Both modes use the same recipient and duplicate checks. Opening chats on the website can mark them as read.

Pull down on **Home** or **Friends** to refresh streaks without reading every chat. To check one conversation, tap the friend and choose **Check activity**.

```text
Send now  /  Android schedule  /  iPhone Shortcut
                      ↓
         Refresh streaks from TikTok
                      ↓
         Check each enabled chat
           ├─ Active streak? Skip it.
           ├─ Eligible for a restore? Try if enabled.
           ├─ Already sent or restored today? Skip it.
           └─ Still due? Verify the chat and look
              for a message from you today.
                      ↓
         Send where needed and check the result
                      ↓
                Home → Last run
```

For gray flames, friends without a streak and groups, the app checks for a message **you** sent since midnight in your phone’s time zone. If only other people have posted in a group, the app still sends your message. Only private streaks can be restored.

If TikTok returns an incomplete chat history, Streak Saver can miss a message you sent outside the app and send again.

### Why can Home say “Waiting” and “All set for today”?

**Waiting** counts fading streaks and expired streaks you can still restore. **All set for today** means the app has no more sends or restores due.

For example, if you’ve messaged all 12 friends and one flame is still gray, Home can show **1 waiting** and **All set for today** together. A gray flame alone can’t tell you who last replied.

### What if a send fails?

Open **Home → Last run**. Both modes look for the outgoing message in the chat. Direct API also checks TikTok’s receipt.

- **Retry failed** retries only today’s messages that the app couldn’t submit or that TikTok rejected.
- **Unconfirmed** means the message may already be there. The app holds off on retrying it. Check the chat in TikTok before sending again.

## Privacy and account safety

Streak Saver stores your settings and run history on your device. It sends session cookies directly to TikTok to check chats, send messages and manage streaks. There are no ads, analytics or developer-operated servers. Read the [privacy policy](PRIVACY.md).

This unofficial project is for educational purposes. Automated messaging can lead to account restrictions or a ban. Follow TikTok’s Terms of Service.

## Project

[Technical guide](docs/how-it-works.md) · [Changes from upstream](docs/DIFFERENCES.md) · [Build and test](docs/build.md) · [MIT license](LICENSE)

Based on [Jon2G’s Streak Saver](https://github.com/Jon2G/TiktokStreakSaver), with interface and scheduling ideas from [Feener](https://github.com/eulfn/tiktok-streak-saver). The shared Rust client adapts the message format from [tiktok-api-rs](https://github.com/etrnkz/tiktok-api-rs). See its [license](src/streak-dm/LICENSE.tiktok-api-rs).
