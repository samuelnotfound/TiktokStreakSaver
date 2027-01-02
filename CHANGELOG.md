# Changelog

All notable changes to Streak Saver are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project follows [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

[Streak Saver Nightly](https://github.com/samuelnotfound/TiktokStreakSaver-iOS-Android/releases/tag/nightly) tracks development since the fork of Jon2G’s 2.3.0 code. The Android and iOS downloads share a build number. Numbered releases are reserved for stable versions.

**Before updating** — Check your enabled groups in Friends. If you still have a copy with the parent app’s identifier, disable its schedule before signing in here. Separate installations have separate settings and history.

### Added

- Android **Send mode** lets you switch between Direct API and WebView for manual and scheduled runs. Direct API remains the default.
- Android and iPhone show live per-chat progress on Home and let you stop after the current chat.
- The iPhone **Maintain TikTok Streaks** Shortcut can run while locked. A Live Activity shows progress without chat names or message text.

- A single Nightly release with a signed APK, an IPA for sideloading and SHA-256 checksums. AltStore Classic and SideStore use the same [source](https://raw.githubusercontent.com/samuelnotfound/TiktokStreakSaver-iOS-Android/main/dist/altstore/source.json).
- Automatic import of active and fading streaks, including day counts, names and profile photos. You can also add friends manually.
- Manual and automatic restores for eligible private streaks, with remaining restores shown per friend.
- Android can send early on a low-battery warning.
- **Enhanced scheduling** is on by default on Android. It uses Android’s alarm clock for scheduled sends and retries when permitted, so your next run may appear as an upcoming alarm. Turn it off in **Settings → Daily automation** to keep scheduled sends without the alarm clock entry.
- **Disable battery restrictions** on Home opens Android’s battery exemption request for Streak Saver. You decide whether to allow it.
- **Settings → Background activity** on Android shows how the next run is scheduled, when it is due and whether a run is waiting for a connection. If Android refuses a scheduling request, you can retry it from Home or Settings.
- **Retry failed** on Home. Retry only chats whose latest recorded attempt today failed before submission or was explicitly rejected by TikTok. A later success, an uncertain submission or a pending send keeps that chat out of the retry list. Each retry checks the recipient again.
- **Failure alerts** name the affected friends or groups and explain what went wrong. Successful runs finish quietly. Android still shows progress while its foreground service runs.
- **Yesterday’s activity** in Other chats. “Failed to reply yesterday” means only you wrote. “You didn’t reply yesterday” means only the other person wrote. Neither label appears unless a private chat check covers yesterday.
- **Last run** separates active streaks skipped, new messages, earlier messages, restores, failures and unconfirmed attempts. A manual selection reports only those chats. Stopped runs show how far the check got.
- Flame colors change at 30, 100, 200 and 300 days. Fading streaks stay gray. A warning icon marks disabled friends.
- Profile photos are saved in private storage, survive restarts and are cleared on sign-out. Adding a username looks up the account, display name and photo when TikTok supplies them.
- Pull down on Home or Friends to refresh streaks. **Check activity** reads one conversation. Daily indicators roll over at local midnight and when you return to the app.
- Android shows battery, background, alarm and notification restrictions with shortcuts to device settings. The login page includes zoom controls.

### Changed

- Android uses Kotlin and iOS uses SwiftUI. Both apps share a Rust client for streaks, messages and restores. The website is used for sign-in.
- Enabled groups appear in **Choose recipients**, **Send now** and scheduled runs. Each group needs a unique exact name in the complete inbox, current membership and a readable message history. A message from another member does not count as your send.
- Home shows **Streaks**, **Active** and **Waiting**. Waiting counts fading and restorable private streaks, including ones you already messaged. Groups do not affect the flame totals or use restores.
- Refreshing streaks no longer reads every conversation. A send skips active private streaks and recorded sends or restores. It checks the remaining chats for your own messages since local midnight, including messages sent in TikTok.
- **All set for today** appears when no enabled chat needs action. The streak message and schedule live in Settings. Friends is organized into active, fading, other and disabled chats.
- Android schedules runs after sign-in unless you have already chosen otherwise. iPhone automation uses a daily Shortcut. Both apps continue to the next chat after an individual lookup fails.
- Android and iPhone now use `com.samuelnotfound.tiktokstreaksaver` to install separately from the parent app. The privacy policy covers saved sessions, group sends, activity timestamps and failure notifications.

### Fixed

- Previously saved iPhone Shortcuts now use the same background action. **Settings → Daily automation** shows the last result and explains when a missing widget or a disabled Live Activity prevents Lock Screen progress.

- Android saves the remaining chats during a scheduled run. If Android stops the app or the connection drops, it can resume unfinished chats that same day. Completed chats, uncertain sends and recipients you removed, changed or disabled stay out of the retry queue.
- If Android blocks the alarm clock request, Streak Saver tries a standard exact alarm, then a network job. If none of those options works, Home asks you to retry scheduling.
- Stopping a run cancels its pending recovery. Turning off scheduled runs or signing out also prevents an interrupted run from resuming.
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
- The rewrite omits the original Android app’s JSON backups, exported logs, chat priority controls and built-in updater.

### Known limitations

- If TikTok returns an incomplete history, a verified chat may receive a duplicate when there is no saved send or pending attempt.
- Auto-restore is on by default and can use a limited restore. TikTok determines eligibility.
- iPhone users need a sideloading tool to sign the IPA. The widget needs a shared App Group.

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

[Unreleased]: https://github.com/samuelnotfound/TiktokStreakSaver-iOS-Android/compare/ee50c6ce556b1a269af738e4363db52d4fb568ba...main
[2.3.0]: https://github.com/Jon2G/TiktokStreakSaver/compare/v2.2.0...v2.3.0
[2.2.0]: https://github.com/Jon2G/TiktokStreakSaver/compare/v2.1.4...v2.2.0
