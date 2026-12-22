# Privacy Policy — Streak Saver

**Effective date:** December 22, 2026

This Android fork builds on the work of Jon2G and contributors.

## TL;DR

The Android app communicates directly with TikTok for messaging, streak checks
and restoration. It contacts GitHub for updates. There are no analytics,
advertising SDKs or developer-operated servers.

## What the app stores on your device

The app uses Android's standard preferences, private app storage and the
system WebView cookie store.

- TikTok session data: cookies and the browser user-agent string captured at
  login, so background runs can send streak messages without re-logging in.
- The friends and groups you add, including usernames, display names, group
  names, enabled state, send times and counters. Friends can also have a
  verified TikTok account ID, previous username and last verification time.
- Your custom message text and the randomized-messages toggle.
- Your auto-restore preference and a hashed conversation identifier with the
  most recent attempted streak end time. This guards against repeat requests
  after interruptions.
- A private cache stores account and conversation IDs, counts, streak timing
  and restore availability. It uses a hash of the session to separate logins.
  Cached rows stop displaying after 24 hours and expire on the next cache
  write. Exports omit the cache, TikTok account IDs and previous usernames.
- Scheduling preferences: interval or fixed daily time, retry counter for
  the day, the "Send streaks if battery is running low" toggle, and similar
  app settings.
- Run history: per-run results (success/failure per friend), capped to the
  most recent 50 runs.
- Optional display name and profile photo you set in the app. The photo,
  if any, is stored as a file in the app's private storage.

You can manage local storage in two ways.

- Logout clears the session and streak cache and disables auto-restore. It keeps your friend
  list and the duplicate protection records.
- Clear app data in Android settings or uninstall the app to remove local data.

## Network connections

The app communicates directly with the following services from your device.
The developer does not operate any intermediary server and does not see
this traffic:

1. **TikTok** (`tiktok.com` and subdomains, `api-va.tiktokv.com`) — when you log in and whenever a
   scheduled run starts. The app loads TikTok in an Android WebView and uses
   your own cookies to open chat threads and send the message you
   configured. TikTok's own privacy policy applies to whatever happens
   inside that WebView. Import from TikTok reads the signed-in account's
   private streak list and resolves peer IDs through public TikTok share
   links. If display names are missing, import may read visible nicknames
   and conversation IDs from the signed-in inbox without opening a chat.
   Only selected additions and name updates are saved. The Friends screen,
   sender and restore checks use public TikTok share links and profile pages
   without a session cookie to verify usernames. The app sends
   your existing TikTok session cookie to the fixed mobile API host over HTTPS
   to check streaks. Manual or enabled automatic restoration also submits
   private chat and peer identifiers to TikTok. This client disables redirects
   and does not log the cookie or raw responses.
2. **GitHub** (`api.github.com`, `github.com`, and release-asset download
   URLs) — for the in-app "Check for updates" feature. The app calls the
   public GitHub Releases API for repo `samuelnotfound/TiktokStreakSaver` and
   downloads APK files from release assets. The only header sent is
   `User-Agent: TiktokStreakSaver/1.0`. No account, device, or personal
   identifiers are sent.

That is the entire set of outbound connections. There are no analytics
endpoints, no crash-reporting endpoints, no advertising endpoints.

## Permissions and why they are requested

| Permission | Purpose |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Connect to TikTok to send streaks and to GitHub for update checks; detect Wi-Fi / cellular availability before starting a run |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `WAKE_LOCK` | Keep the streak-sender service alive while a run is in progress |
| `SCHEDULE_EXACT_ALARM`, `USE_EXACT_ALARM` | Trigger the next streak run at the configured time |
| `RECEIVE_BOOT_COMPLETED` | Reschedule the alarm after the device restarts |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Ask Android to keep the app reliable in the background |
| `POST_NOTIFICATIONS` | Show progress and completion notifications |
| `REQUEST_INSTALL_PACKAGES` | Install updated APKs downloaded from GitHub Releases |

The app uses these permissions only for the purposes listed above.

## Minimum Age

The app is not intended for users below the age of 13 or your region's age
requirements for TikTok.

## Third parties

The app does not embed any third-party advertising, analytics, attribution,
marketing, or social SDKs. The only services it talks to are TikTok (your
own account) and GitHub (public release metadata), each with their own
privacy practices, which apply to your direct interaction with them.

## Security

Local data is kept inside the app's private storage, protected by Android's
standard app-sandboxing model. Because nothing is transmitted to a
developer-controlled server, there is no remote breach risk on the
developer's side.

## Changes

Updates to this policy are committed to `PRIVACY.md` in the repository and
reflected in the in-app Privacy screen on the next app update. The
"Effective date" above changes whenever the text changes.

## Contact

See the [Android fork on GitHub](https://github.com/samuelnotfound/TiktokStreakSaver).
Keep login cookies and private messages out of public reports.
