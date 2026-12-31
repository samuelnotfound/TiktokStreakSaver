# Changelog

All notable changes to Streak Saver are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project follows [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

- **Enhanced scheduling** is on by default on Android. It uses Android’s alarm clock for scheduled sends and retries when permitted, so your next run may appear as an upcoming alarm. Turn it off in **Settings → Daily automation** to keep scheduled sends without the alarm clock entry.
- **Disable battery restrictions** on Home opens Android’s battery exemption request for Streak Saver. You decide whether to allow it.
- **Settings → Background activity** on Android shows how the next run is scheduled, when it is due and whether a run is waiting for a connection. If Android refuses a scheduling request, you can retry it from Home or Settings.

### Fixed

- Android saves the remaining chats during a scheduled run. If Android stops the app or the connection drops, it can resume unfinished chats that same day. Completed chats, uncertain sends and recipients you removed, changed or disabled stay out of the retry queue.
- If Android blocks the alarm clock request, Streak Saver tries a standard exact alarm, then a network job. Home no longer shows a run as scheduled when all three fail.
- Stopping a run cancels its pending recovery. Turning off scheduled runs or signing out also prevents an interrupted run from resuming.

## [1.0.0-beta.2] - 2026-12-31

**Before updating** — Review your enabled groups in Friends. Daily runs now include them, even if someone else has posted. A group is skipped once you have sent a message there today.

This version uses a different app identifier from the parent project and Beta 1. If you still have the old app installed, turn off its schedule before signing into the new app. A separate installation cannot read the old settings, history or pending sends. Review your imported friends, groups and auto-restore setting before scheduling a run.

### Added

- **Retry failed** on Home. Retry only chats whose latest recorded attempt today failed before submission or was explicitly rejected by TikTok. A later success, an uncertain submission or a pending send keeps that chat out of the retry list. Each retry checks the recipient again.
- **Failure alerts** name the affected friends or groups and explain what went wrong. Successful runs finish quietly. Android still shows progress while its foreground service runs.
- **Yesterday’s activity** in Other chats. “Failed to reply yesterday” means only you wrote. “You didn’t reply yesterday” means only the other person wrote. Neither label appears unless a private chat check covers yesterday.
- **Last run** separates active streaks skipped, new messages, earlier messages, restores, failures and unconfirmed attempts. A manual selection reports only those chats. Stopped runs show how far the check got.
- Flame colors change at 30, 100, 200 and 300 days. Fading streaks stay gray. A warning icon marks disabled friends.
- Profile photos are saved in private storage, survive restarts and are cleared on sign-out. Adding a username looks up the account, display name and photo when TikTok supplies them.
- Pull down on Home or Friends to refresh streaks. **Check activity** reads one conversation. Daily indicators roll over at local midnight and when you return to the app.
- Android shows battery, background, alarm and notification restrictions with shortcuts to device settings. The login page includes zoom controls.

### Changed

- Enabled groups appear in **Choose recipients**, **Send now** and scheduled runs. Each group needs a unique exact name in the complete inbox, current membership and a readable message history. A message from another member does not count as your send.
- Home shows **Streaks**, **Active** and **Waiting**. Waiting counts fading and restorable private streaks, including ones you already messaged. Groups do not affect the flame totals or use restores.
- Refreshing streaks no longer reads every conversation. A send skips active private streaks and recorded sends or restores. It checks the remaining chats for your own messages since local midnight, including messages sent in TikTok.
- **All set for today** appears when no enabled chat needs action. The streak message and schedule live in Settings. Friends is organized into active, fading, other and disabled chats.
- Android schedules runs after sign-in unless you have already chosen otherwise. iPhone automation uses a daily Shortcut. Both apps continue to the next chat after an individual lookup fails.
- Android and iPhone now use `com.samuelnotfound.tiktokstreaksaver` to install separately from the parent app. The privacy policy covers saved sessions, group sends, activity timestamps and failure notifications.

### Fixed

- Restored group messaging after removal of the evening check left groups outside the regular send queue. A group-only list now works from Home.
- Busy chats can span multiple pages. The sender follows history cursors until it finds your message today, reaches yesterday or runs out of available history or time. Messages confirmed on earlier pages still count if a later request fails.
- A saved conversation can be checked directly when the first inbox page omits a friend. Interrupted inbox reads resume where possible. A friend who changes usernames keeps the same saved account ID. A conflicting identity blocks the send.
- Expired streaks that qualify for a restore stay in the streak total. A confirmed restore counts as done for the day. A restore notice no longer counts as a message from you.
- Manual import can bring back deleted friends. Profile lookups retry missing names and photos without replacing custom names or newer pictures.
- Reduced duplicate loading indicators and kept Home and Friends usable during a refresh. Times follow the device’s local clock and 12-hour or 24-hour preference.

### Removed

- The separate evening check and quiet-group schedule. Groups now follow the daily schedule.
- The skip-history and continue-after-errors switches. Sending checks for an existing message when needed. Unconfirmed submissions remain on hold.
- The daily sent total and green check beside each name. A streak refresh alone cannot establish how many people you messaged outside the app.

### Known limitations

- A verified private chat can still receive a message if TikTok returns incomplete history and there is no saved send or pending attempt. This can duplicate a message sent in TikTok.
- TikTok controls restore availability. Auto-restore is on by default and can use a limited restore. The iPhone download is unsigned and requires signing before installation.

## [1.0.0-beta.1] - 2026-12-28

First prerelease of this fork. The Android and iPhone rewrite starts a separate version series based on the parent’s 2.3.0 code.

### Added

- Android can send early on a low-battery warning. Background activity settings show power, alarm and notification restrictions.
- Android and iPhone import active and fading private streaks with day counts, usernames, names and pictures when available. Manual import can bring back removed friends.
- Friends shows reply times and remaining restores. Swipe to reveal Delete and confirm in the row.
- Manual and automatic streak restoration check eligibility and verify the result. Auto-restore defaults to on for both platforms.
- Evening checks can remind you about missing replies and message quiet groups.

### Changed

- Both apps use Home, Friends and Settings tabs. Tap Last run on Home for previous results. Android uses Material 3 controls.
- Kotlin replaces the Android MAUI app. Both platforms share the Rust client for inbox reads, messages and streaks.
- Home shows Daily Automation Progress. Settings contains the streak message and signed-in TikTok account.
- The privacy policy describes session cookies, messaging and restores on both platforms.

### Fixed

- Retry incomplete chat and username reads, preserve verified streaks during partial refreshes and use matching inbox messages as a read-only fallback.
- Saved account IDs keep username changes tied to the same person. Incomplete history and unconfirmed sends block repeat messages.
- Home and the iPhone widget count enabled private chats for daily progress. Times follow the device’s local clock.

### Removed

- The sender no longer types into TikTok’s website or searches for its Send button. Login still uses the website. The rewrite also left out the parent’s JSON friend-list backups, exported logs, chat priority controls and built-in Android updater.

## Parent project history

These entries belong to [Jon2G/TiktokStreakSaver](https://github.com/Jon2G/TiktokStreakSaver/tree/ee50c6ce556b1a269af738e4363db52d4fb568ba). The parent’s later releases follow a separate timeline.

## [2.3.0] - 2026-12-07

### Added

- Warning on Profile when Daily Schedule is set less than three hours before midnight, so same-day hourly retries may not fit.
- Unit tests for next-run calculation and the late fixed-time warning helper.

### Fixed

- Daily Schedule next-run display now follows the alarm actually armed (including hourly retries) instead of a recomputed theoretical slot ([#31](https://github.com/Jon2G/TiktokStreakSaver/issues/31)).
- Profile no longer rewrites Daily Schedule settings when the page appears.
- Background alarms prefer `SetAlarmClock` for more reliable delivery on OEM Android builds, with exact/inexact fallbacks.

## [2.2.0] - 2026-10-17

### Added

- Live activity on the Dashboard while a streak run is in progress.
- Retry Failed for today's failed friends and groups, without changing the daily schedule.
- Daily progress that counts each chat once and lets a later successful retry replace an earlier failure.
- Completion notifications that name up to five failed chats, with a count when there are more.
- Green, yellow, and red health indicators based on consecutive send failures.
- A chat priority setting: mixed order, friends first, or groups first.

### Fixed

- Login no longer follows TikTok app links such as `snssdk://` or `intent://`, which closed the page with an unknown URL scheme.
- The desktop browser identity is applied before the first login request, and login cookies are saved before the session is marked valid.
- Background automation starts its browser on the UI thread, uses a screen-density-scaled inbox, and resumes browser timers after login.
- Inbox lookup waits longer and uses tighter chat selectors.
- A missing chat is disabled only after three failed runs.
- Exact alarms fall back to inexact alarms when Android blocks exact scheduling.
- A low-battery run starts only when an enabled chat still needs a message, and it is recorded only after the run actually starts.

[Unreleased]: https://github.com/samuelnotfound/TiktokStreakSaver/compare/v1.0.0-beta.2...HEAD
[1.0.0-beta.2]: https://github.com/samuelnotfound/TiktokStreakSaver/compare/v1.0.0-beta.1...v1.0.0-beta.2
[1.0.0-beta.1]: https://github.com/samuelnotfound/TiktokStreakSaver/compare/ee50c6ce556b1a269af738e4363db52d4fb568ba...v1.0.0-beta.1
[2.3.0]: https://github.com/Jon2G/TiktokStreakSaver/compare/v2.2.0...v2.3.0
[2.2.0]: https://github.com/Jon2G/TiktokStreakSaver/compare/v2.1.4...v2.2.0
