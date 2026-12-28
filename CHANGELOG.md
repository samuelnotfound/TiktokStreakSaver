# Changelog

All notable changes to Streak Saver are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project follows [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

- Android can send early on a low-battery warning. Background activity settings show power, alarm and notification restrictions.
- Android and iPhone import active and fading private streaks with day counts, usernames, names and pictures when available. Manual import can bring back removed friends.
- Friends shows reply times and remaining restores. Swipe to reveal Delete and confirm in the row.
- Manual and automatic streak restoration check eligibility and verify the result. Auto-restore defaults to on for both platforms.
- Evening checks can remind you about missing replies and message quiet groups.

### Changed

- Both apps use Home, Friends and Settings tabs. Tap Last run on Home for previous results. Android uses Material 3 controls.
- Kotlin replaces the Android MAUI app. Both platforms share the Rust client for inbox reads, messages and streaks.
- Home shows Daily Automation Progress and the streak message. Settings shows the signed-in TikTok account.
- The privacy policy describes session cookies, messaging and restores on both platforms.

### Fixed

- Retry incomplete chat and username reads, preserve verified streaks during partial refreshes and use matching inbox messages as a read-only fallback.
- Saved account IDs keep username changes tied to the same person. Incomplete history and unconfirmed sends block repeat messages.
- Home and the iPhone widget count enabled private chats for daily progress. Times follow the device’s local clock.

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

[2.3.0]: https://github.com/Jon2G/TiktokStreakSaver/compare/v2.2.0...v2.3.0
[2.2.0]: https://github.com/Jon2G/TiktokStreakSaver/compare/v2.1.4...v2.2.0
