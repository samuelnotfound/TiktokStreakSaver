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
- **Daily checkmarks.** A green ✓ beside a friend’s name means you sent a message or the streak was restored today. Tap their name to see which happened and when.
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

You log in on TikTok’s own page. After that, Streak Saver uses your saved login to check chats and send messages directly through TikTok’s unofficial API.

```text
┌────────────────────────────────────────────────────────────────┐
│                          Streak Saver                          │
├────────────────────────────────────────────────────────────────┤
│                                                                │
│  [Start]         → Android alarm, iPhone Shortcut or Send now  │
│        ↓                                                       │
│  [Find chat]     → Match each friend by TikTok account ID      │
│        ↓                                                       │
│  [Check streak]  → Try auto-restore if enabled and eligible    │
│        ↓                                                       │
│  [Read chat]     → Found your message today? Skip this chat    │
│        ↓                                                       │
│  [Send]          → Send your message or a random one           │
│        ↓                                                       │
│  [Confirm]       → Find the new message in the same chat       │
│        ↓                                                       │
│  [Finish]        → Show results in Home → Last run             │
│                                                                │
└────────────────────────────────────────────────────────────────┘
```

- **Already sent a message?** Your 9 AM run skips a friend if it finds your 8 AM message in TikTok. A partial chat history can cause a duplicate.
- **Still a bright flame?** TikTok sets the streak count and flame color. A flame can stay bright overnight, so scheduled runs check for messages since midnight.
- **Send unconfirmed?** The app won’t retry that chat on this phone today. Check TikTok before sending again.

### Lost a streak?

Auto-restore is on by default. It can use one of your limited TikTok restores during a send. To choose for yourself, turn off **Settings → Auto-restore streaks**, then go to **Friends**, tap a name and choose **Restore streak**.

[Read the technical guide](docs/how-it-works.md)

## Privacy

The app connects directly to TikTok. It has no ads, analytics or developer-run servers. [Privacy policy](PRIVACY.md)

## Disclaimer

For educational purposes only. Automated messages can get a TikTok account limited or banned, at any speed. Use it in line with TikTok’s Terms of Service.

## Project and license

This project builds on [Jon2G’s Streak Saver](https://github.com/Jon2G/TiktokStreakSaver).

[MIT License](LICENSE) · [Credits](docs/how-it-works.md#shared-rust-client-and-project-origins) · [Changelog](CHANGELOG.md) · [Build from source](docs/build.md)
