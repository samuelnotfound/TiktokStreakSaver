<p align="center">
  <img src="docs/imgs/icon.png" alt="Streak Saver" width="104" height="104"/>
</p>

<h1 align="center">Streak Saver</h1>

<p align="center"><strong>Keep your TikTok streaks going on Android and iPhone.</strong></p>

<p align="center">
  <a href="docs/how-it-works.md">Technical guide</a> ·
  <a href="docs/DIFFERENCES.md">What’s different from upstream?</a>
</p>

Streak Saver can send a daily TikTok message to the friends and groups you enable. Both people still need to take part to keep a private streak going.

This fork uses TikTok’s unofficial messaging and streak APIs. TikTok can change or restrict access at any time.

---

### What's improved:

- **Direct messaging API** — no more fragile WebView clicking around the page, and faster sending
- **Automatic friend import** from your real TikTok streaks (no more typing usernames)
- **Real streak tracking** — day counts, fade times, and remaining restores straight from TikTok
- **Streak restore support** (manual or automatic)
- Friends who change their username are still found (matched by permanent account ID)
- Works on both **Android** and **iOS**

---

## ✨ Features

- 🕐 Scheduled and on-demand messages for friends and groups
- 🔄 **Retry failed** for chats that didn’t receive a send request or whose request TikTok rejected
- 👥 Automatic import + smart friend management
- 🔥 Accurate flame tracking and restore counts
- ✅ Send confirmation so you know it actually went through
- 📱 Background service (Android) + Shortcuts support (iOS)
- 🔒 No analytics, no ads, no third-party servers — everything stays on your device

---

## 📋 Requirements

| Platform | Minimum Version | Notes |
|----------|------------------|-------|
| **Android** | 7.0 (API 24)+ | Fully supported & recommended |
| **iOS** | 17.0+ | Works, but Apple’s background limits still apply |

---

## 📥 Installation

[Streak Saver Nightly](https://github.com/samuelnotfound/TiktokStreakSaver-iOS-Android/releases/tag/nightly) is the latest development build. Each successful build from `main` replaces the downloads below. Check the build number when reporting an issue. See [what changed](CHANGELOG.md#unreleased).

This fork uses `com.samuelnotfound.tiktokstreaksaver` on Android and iOS to install separately from the parent app. Keep scheduled sends enabled in only one app.

### Android
1. Download [StreakSaver.apk](https://github.com/samuelnotfound/TiktokStreakSaver-iOS-Android/releases/download/nightly/StreakSaver.apk).
2. Allow your browser to install apps if prompted, then open the APK.

### iOS
1. Open [Add to AltStore Classic](https://altstore.io/source/raw.githubusercontent.com/samuelnotfound/TiktokStreakSaver-iOS-Android/main/dist/altstore/source.json) or copy the [source URL](https://raw.githubusercontent.com/samuelnotfound/TiktokStreakSaver-iOS-Android/main/dist/altstore/source.json) into SideStore.
2. Install **Streak Saver**. Keep the extension if you want the widget.
3. For other sideloading tools, download [StreakSaver.ipa](https://github.com/samuelnotfound/TiktokStreakSaver-iOS-Android/releases/download/nightly/StreakSaver.ipa) and follow the [signing guide](src/ios/README.md).
   - If you are on iOS 27.0.1 – 27.2.1, you can permanently install with [freeside](https://github.com/enzoreael/freeside).

## 🚀 Getting Started

1. Open the app and tap **Log in to TikTok**
2. Go to **Friends** — the app can automatically pull in your current streaks
3. Enable the friends and groups you want to message. **Groups already enabled before upgrading will be included.**
4. Set your message (or enable randomized messages)
5. Android schedules runs by default after login. Change the time or turn them off in Settings. On iPhone, follow **Daily automation** to set up a Shortcut.

**Send now** starts immediately. **All set for today** means every enabled private chat is active, already messaged or restored, no eligible auto-restore is pending, and you’ve messaged each enabled group. A gray flame can still be waiting for a reply.

Add a group in **Friends → +** using its exact TikTok name. If someone else wrote in the group today, your message is still due. Streak counts and restores are for private chats.

Open **Last run** to see results. **Retry failed** only appears for eligible failures today. Check TikTok before repeating an unconfirmed send.

Pull down on Home or Friends to refresh streaks. To check message and reply times for one chat, tap a friend and choose **Check activity**.

---

## ⚙️ How it works

After login, the app uses your TikTok session to check each eligible chat.
```text
┌─────────────────────────────────────────────────────┐
│  Start (alarm / shortcut / manual)                  │
│        ↓                                            │
│  Refresh streaks and skip active flames             │
│        ↓                                            │
│  For gray flames and friends without a streak       │
│        ↓                                            │
│    Verify the friend and check today’s messages     │
│        ↓                                            │
│    Try auto-restore if eligible and enabled         │
│        ↓                                            │
│    Skip if restored or already messaged today       │
│        ↓                                            │
│  For enabled groups, check your messages today      │
│        ↓                                            │
│  Send to chats still due via TikTok’s API           │
│        ↓                                            │
│    Confirm the message actually appeared            │
│        ↓                                            │
│  Show results in “Last run”                         │
│                                                     │
└─────────────────────────────────────────────────────┘
```

## ⚠️ Important Notes

- A flame can stay active overnight. If it turns gray after a run, the app checks it on the next run.
- If TikTok only loads part of a verified chat, the app may miss a message you sent in TikTok and send again.
- Your friends still have to reply. The app only handles **your** side of the streak.
- Automated messaging may violate TikTok’s Terms of Service. Use at your own risk.
- Everything is stored locally. No data leaves your phone except to TikTok itself.

---

## 🔒 Privacy

- Login cookies stay on your device
- No analytics, no tracking, no developer servers
- Only connects to TikTok’s own endpoints

Full policy: [PRIVACY.md](PRIVACY.md)

---

## 🛠️ Building from source

See [docs/build.md](docs/build.md)

---

## 🙏 Credits

- Original project by [Jon2G](https://github.com/Jon2G/TiktokStreakSaver)
- Earlier WebView improvements and UX from [Feener](https://github.com/eulfn/streak-tiktok)
- Direct messaging client inspired by work from the `tiktok-api-rs` project

---

## 📄 License

MIT License — see [LICENSE](LICENSE)

---

**Disclaimer**  
This project is for educational purposes. Automated messaging can get accounts limited or banned. Use responsibly and in line with TikTok’s Terms of Service. The developers are not responsible for any account issues that may result from using this app.

---

<p align="center">
  <strong>Never lose a streak again. 🔥</strong>
</p>
