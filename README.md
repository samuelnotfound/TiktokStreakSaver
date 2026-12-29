<p align="center">
  <img src="docs/imgs/icon.png" alt="Streak Saver" width="104" height="104"/>
</p>

<h1 align="center">Streak Saver</h1>

<p align="center"><strong>Keep your TikTok streaks going on Android and iPhone.</strong></p>

<p align="center">
  <a href="#install">Install</a> ·
  <a href="#get-started">Get started</a> ·
  <a href="#daily-automation">Daily automation</a> ·
  <a href="docs/how-it-works.md">Technical guide</a>
</p>

Streak Saver checks who you’ve already messaged today and sends your daily message to the friends you missed. Your friends still need to reply to keep the streak going.

## What this fork adds

- **Automatic import.** Find your streaks without typing usernames. The app can follow a friend’s account if they change their username.
- **Streak tracking.** TikTok’s internal APIs provide the day count and tell the app when each streak starts fading or ends. You can also see when you and your friend last wrote.
- **Direct messaging.** [Jon2G’s original app](https://github.com/Jon2G/TiktokStreakSaver) and [Feener](https://github.com/eulfn/tiktok-streak-saver#how-it-works) load TikTok’s web inbox to send messages. This fork calls TikTok’s messaging API directly to find the chat, send your message and check that it appeared. See **Home → Last run** for the results.
- **Streak recovery.** See your remaining restores when TikTok provides them. Restore a streak yourself or let the app try automatically.

## Install

**Android 7 or newer** · Get the APK from [Releases](../../releases) when available. For a test version, download **StreakSaver-Android** from a successful [Android build](../../actions/workflows/ci.yml), unzip it and open the APK.

**iPhone with iOS 17 or newer** · Download **StreakSaver-iOS-unsigned** from a successful [iPhone build](../../actions/workflows/ios-build.yml). Unzip it and [sign the app and widget](src/ios/README.md) before installing.

On both build pages, look under **Artifacts** after opening a finished build.

## Get started

1. Tap **Log in to TikTok**.
2. Open **Friends**. Tap a name to see the username, replies and chat warnings. Newly imported friends start enabled. Turn off **Include in daily runs** to skip someone, or tap **+** to add a friend or group.
3. In **Settings → Sending → Message**, write your streak message or turn on **Randomize messages**.
4. Tap **Choose recipients** to pick friends for one run, or **Send now** to check all eligible friends. Both skip yellow streaks. Scheduled runs still check for messages sent today.

Missing a friend? Tap **Friends → + → Import from TikTok** to check again and bring back streaks you deleted. Importing alone sends nothing.

## Daily automation

**Android** · In **Settings**, find **Daily automation**, turn on **Scheduled runs** and choose a time or interval.

**iPhone** · In **Shortcuts → Automation**, create a daily **Time of Day** automation. Choose **Maintain TikTok Streaks** and **Run Immediately**. Pick a time when your phone is usually unlocked. [iPhone setup guide](docs/ios-limitations.md)

Use one device per account. Manual and scheduled runs skip known sends. If TikTok returns incomplete chat history, a verified friend can still receive a message, even if you already wrote to them in TikTok.

The **Evening check** reminds you who hasn’t replied. It can also message groups that were quiet all day. For reminders only, turn off **Message quiet groups** in Settings.

## How it works

You sign in on TikTok’s own page inside the app. Android and iPhone then use the same Rust code on your phone to talk directly to TikTok’s unofficial APIs. Your saved session cookies let the app check chats and send messages without reopening the web inbox.

### Where the flames come from

Streak Saver imports your existing streaks from TikTok and matches each friend by account ID. If they change their username, the app can update the same entry in **Friends**. TikTok supplies the day count and the times when each streak starts fading and ends.

On **Home**, **Streaks** counts all current private streaks, including gray flames. **Active** counts just the bright flames. If you see **12 streaks** and **11 active**, one flame is gray. A flame can stay bright before you’ve written today, so the app checks messages separately.

### How the app knows who wrote today

The app verifies who’s in the conversation and saves the chat ID. Next time, it can request that chat directly from TikTok’s messaging API. It starts with the latest 20 messages and can load up to four more pages to check who wrote since midnight in your phone’s time zone.

Tap a name in **Friends** to see **Activity**. **Last from you** shows when you last sent a message. **Last from them** shows when your friend last wrote today, even if they wrote first.

Say you send a friend three messages in TikTok before a scheduled run. Once Streak Saver finds the first one, it skips that friend and counts the chat once under **Sent today**. The chat also counts under **Waiting** if the app can confirm your friend hasn’t written today.

If TikTok returns only part of the chat, the app may find your message but still need to check for theirs. Tap the notice on **Home** to retry those checks without sending anything.

### What happens during a send

Before sending, the app records the attempt on your phone. When TikTok returns a message ID, the app reads the chat again to find that ID and the exact text. **Confirmed** means the message appeared in the chat. It doesn’t tell you whether your friend read it.

If the app can’t confirm the send, it keeps the attempt on hold for the rest of the day on that device. Check **Home → Last run** and the TikTok conversation before trying again.

### Lost a streak?

Auto-restore is on by default. Before sending, the app checks whether TikTok still allows recovery for that private chat and whether you have a restore left. If eligible, it requests one restore and checks that the streak is active again with at least its previous day count.

To choose which streaks to recover yourself, turn off **Settings → Auto-restore streaks**, tap a name in **Friends** and choose **Restore streak**.

The [technical guide](docs/how-it-works.md) covers how the app matches accounts, handles incomplete history and verifies sends and restores.

## Privacy

The app connects directly to TikTok. It has no ads, analytics or developer-run servers. [Privacy policy](PRIVACY.md)

## Disclaimer

For educational purposes only. Automated messages can get a TikTok account limited or banned, at any speed. Use it in line with TikTok’s Terms of Service.

## Project and license

This project builds on [Jon2G’s Streak Saver](https://github.com/Jon2G/TiktokStreakSaver).

[MIT License](LICENSE) · [Credits](docs/how-it-works.md#shared-rust-client-and-project-origins) · [Changelog](CHANGELOG.md) · [Build from source](docs/build.md)
