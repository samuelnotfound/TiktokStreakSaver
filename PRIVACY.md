# Privacy Policy — Streak Saver

**Effective date:** December 22, 2026

This Android app is a fork of Streak Saver ("the app"), developed by
Jon2G and contributors. This policy explains what data the app handles and
what it does NOT do.

## TL;DR

The app does not sell personal data. There are no analytics,
no advertising, no third-party tracking SDKs,
and no developer-owned servers receiving anything about you or your usage.

## What the app stores on your device

The following information is saved on your device using Android's standard
preferences, private app storage and the system WebView cookie store.

- TikTok session data: cookies and the browser user-agent string captured at
  login, so background runs can send streak messages without re-logging in.
- The friends/groups list you add: TikTok usernames, optional display names,
  group names, enable/disable state, and counters (last-sent timestamp,
  success/failure counts).
- Verified TikTok IDs, previous usernames and the last verification time.
- A cache of chat IDs, streak counts, timing and restore availability,
  grouped by a session hash. Cached counts appear for up to 24 hours.
- Your auto-restore setting, a hashed chat ID and the streak end time
  to prevent repeat restores.
- Your custom message text and the randomized-messages toggle.
- Scheduling preferences: interval or fixed daily time, retry counter for
  the day, the "Send streaks if battery is running low" toggle, and similar
  app settings.
- Run history: per-run results (success/failure per friend), capped to the
  most recent 50 runs.
- Optional display name and profile photo you set in the app. The photo,
  if any, is stored as a file in the app's private storage.

"Logout / Clear Session" clears TikTok cookies and the streak cache and
disables auto-restore. It keeps your friend list and restore history.
You can erase all local data through Android Settings → Apps →
Streak Saver → Storage → Clear data, or by
  uninstalling the app.

## Network connections

The app communicates directly with the following services from your device.
The developer does not operate any intermediary server and does not see
this traffic:

1. **TikTok** (`tiktok.com` and subdomains) — when you log in and whenever a
   scheduled run starts. The app loads TikTok in an Android WebView and uses
   your own cookies to open chat threads and send the message you
   configured. TikTok's own privacy policy applies to whatever happens
   inside that WebView.
   Import can read inbox nicknames and chat IDs. The app verifies usernames
   using public TikTok profiles without cookies. Streak checks and imports
   send your session cookie over HTTPS to `api-va.tiktokv.com`. Manual and
   opt-in automatic restores also send friend and chat IDs to TikTok.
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
