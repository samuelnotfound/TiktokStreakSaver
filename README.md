<p align="center">
  <img src="docs/imgs/icon.png" alt="Streak Saver" width="104" height="104"/>
</p>

<h1 align="center">Streak Saver</h1>

<p align="center"><strong>Keep your TikTok streaks going on Android and iPhone.</strong></p>

<p align="center">
  <a href="docs/how-it-works.md">Technical guide</a>
</p>

Streak Saver is an open-source app that runs in the background and automatically sends messages to your TikTok friends every day so you **never** lose a streak.

This is a heavily reworked fork. Instead of scraping TikTok’s website, it talks **directly** to TikTok’s messaging API. Faster, more reliable, and way less likely to break when TikTok changes their site.

---

### What's improved:

- **Direct messaging API** — no more fragile WebView clicking around the page
- **Automatic friend import** from your real TikTok streaks (no more typing usernames)
- **Real streak tracking** — day counts, fade times, and remaining restores straight from TikTok
- **Streak restore support** (manual or automatic)
- Friends who change their username are still found (matched by permanent account ID)
- Works on both **Android** and **iOS**

---

## ✨ Features

- 🕐 Daily automatic messaging (scheduled or on-demand)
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

This fork uses `com.samuelnotfound.tiktokstreaksaver` on Android and iOS to avoid conflicts with the parent app. It installs separately, so sign in again and keep scheduled sends enabled in only one app.

### Android
1. Download the latest APK from the [Releases](../../releases) page  
   *(or grab a test build from a successful [CI run](https://github.com/samuelnotfound/TiktokStreakSaver/actions).)*
   
3. Enable “Install from unknown sources”
4. Install and open the app

### iOS
1. Download the unsigned build from a successful iOS CI run
2. Sign it yourself (see `src/ios/README.md`)
3. Install via AltStore, Sideloadly, etc.

---

## 🚀 Getting Started

1. Open the app and tap **Log in to TikTok**
2. Go to **Friends** — the app can automatically pull in your current streaks
3. Turn on the friends you want to keep
4. Set your message (or enable randomized messages)
5. Turn on scheduled runs in Settings

That’s it. The app will check who still needs a message and only send when necessary.

---

## ⚙️ How it works

No website scraping. No hoping the page loaded correctly. Just direct API calls.
```text
┌─────────────────────────────────────────────────────┐
│  Start (alarm / shortcut / manual)                  │
│        ↓                                            │
│  Choose which friends to process                    │
│        ↓                                            │
│  For each friend:                                   │
│        ↓                                            │   
│    Prepare the chat                                 │
│    (resolve by permanent ID + read recent history)  │
│        ↓                                            │
│    Check if you already sent a message today        │
│        ↓                                            │
│    (Optional) Try auto-restore if streak is faded   │
│        ↓                                            │
│    Skip if already covered                          │
│        ↓                                            │
│    Send message via TikTok’s messaging API          │
│        ↓                                            │
│    Confirm the message actually appeared            │
│        ↓                                            │
│  Show results in “Last run”                         │
│                                                     │
└─────────────────────────────────────────────────────┘
```

## ⚠️ Important Notes

- Your friends still have to reply. The app only handles **your** side of the streak.
- The app will not send if it detects that you have already sent a message that day. If it fails to detect an existing message because TikTok returned incomplete history, it will proceed to send.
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
