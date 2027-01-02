# How Streak Saver works

[User guide](../README.md) · [Build and test](build.md) · [iPhone scheduling](ios-limitations.md) · [Privacy policy](../PRIVACY.md) · [What's different from upstream?](DIFFERENCES.md)

Streak Saver uses two separate sources of information from TikTok:

- **Streak records** provide the streak count, active/fading state, expiration time, restore deadline, and remaining restore count.
- **Messaging data** provides conversations, participants, message history, send requests, and message receipts.

The app combines those results with locally saved settings and activity. A streak flame by itself is not enough to decide whether a message should be sent.

> **Important:** Streak Saver is an unofficial client. It uses undocumented TikTok services that may change, reject requests, or become unavailable. A successful request is not always proof that a message was delivered.

## Architecture at a glance

```text
                         Streak Saver
                               │
                 ┌─────────────┴─────────────┐
                 │                           │
              Android                       iOS
              Kotlin                      SwiftUI
                 │                           │
              JNI bridge                C interface
                 └─────────────┬─────────────┘
                               │
                         Shared Rust engine
                               │
                ┌──────────────┴──────────────┐
                │                             │
          TikTok messaging               TikTok streak
             service                       service
       inbox / history / send          counts / restore
```

The platform applications handle the interface, login, local settings, notifications, and scheduling. The Rust library handles the shared network and conversation work. Android and iOS therefore use the same core messaging implementation rather than maintaining separate copies of the TikTok protocol.

## 1. Sign-in, sessions, and storage

Sign-in happens in an embedded browser:

- Android uses a [WebView login activity](../src/android/kotlin/LoginActivity.kt).
- iOS uses a [WKWebView login screen](../src/ios/StreakSaverHost/SettingsView.swift).

After sign-in, the app reads the applicable TikTok cookies and passes them to the native messaging engine. Direct API sends use that engine. Android also offers a WebView send mode.

On Android, the app reads cookies from Android's `CookieManager`. On iOS, the app exports eligible cookies from the WebKit cookie store, checks their domain, path, and expiry, and requires one unambiguous `sessionid` value. The session is checked again during a run so a logout, expiry, or account change can stop further work.

### Network destinations

| Service | What Streak Saver uses it for |
|---|---|
| `im-api-sg.tiktok.com` | Resolve conversations, read message history, submit messages, and verify messages. |
| `api-va.tiktokv.com` | Read streak records and request streak restoration. |
| Public TikTok profile pages | Resolve public usernames, display names, and profile pictures. These lookups do not need the authenticated messaging cookie. |

Requests go from the device to TikTok. The project does not operate a server that relays messages, and the app has no analytics, advertising, or third-party tracking SDKs. See [PRIVACY.md](../PRIVACY.md) for the data stored locally and the network connections used by the app.

Signing out removes the login session and account-specific profile/photo data. Saved friends, message settings, and run history are retained on the device, so review them before signing in with a different account.

## 2. Friends, groups, and account identity

A saved friend has a local row ID, a username, and—once verified—a numeric TikTok account ID. A group is saved by its exact name. The display name can be customized without changing the underlying recipient identity.

### Why the numeric account ID matters

A username can change. The numeric TikTok account ID is a more stable way to identify the person.

When the app resolves a friend, it checks that the returned account ID and conversation match the saved friend. It also checks the conversation's participants and identifiers. If a username has changed but the numeric ID still matches, the app can update the saved username without treating the person as a new recipient.

### Importing streaks

The [directory client](../src/streak-dm/src/directory.rs) reads streak records and resolves eligible private-chat participants. Importing is separate from sending:

1. Read the current streak records.
2. Identify the signed-in account from the private conversation pairs. If ownership is ambiguous, discovery stops rather than guessing.
3. Match eligible private streaks to account IDs and usernames.
4. Merge verified results into the local friend list while preserving custom names and enabled/disabled settings.
5. Fetch public profile details and photos where available.

A failed profile lookup does not automatically invalidate a previously verified friend. An unresolved new account is not allowed into the send queue until it can be identified.

Automatic import is rate-limited. A complete import is normally eligible again after six hours; incomplete profile work can be retried sooner. These are eligibility times checked by the app on a later run—they do not wake the phone by themselves.

### Groups

Groups are added by entering their exact TikTok name. The app requires one matching conversation in a complete inbox and evidence that the signed-in account belongs to it. Ambiguous names or incomplete group discovery block sending. Groups can receive messages, but they do not have private streak counts or streak restoration.

## 3. Streak records and flame states

The [streak decoder](../src/streak-dm/src/activity.rs) reads TikTok's streak records. The app uses TikTok's reported day count and timestamps rather than trying to reconstruct a streak by counting old chat notices.

| Record field | Meaning |
|---|---|
| `kind` | Conversation type. Private streaks use type `1`. |
| `chat` | Conversation identifier associated with the streak. |
| `days` | Reported streak day count. |
| `active_before` | Time when the bright/active phase ends and the flame becomes fading. |
| `end_at` | Time when the current streak expires. It also identifies the particular loss being considered for restoration. |
| `restore_until` | Deadline for requesting a restore. |
| `remaining` | Remaining restore count when TikTok supplies it. Missing means unknown; zero means no restore is available. |

A private streak is treated as live when it has at least three days and its `end_at` is still in the future. It is bright while `active_before` is also in the future; after that it is shown as fading. The displayed day count and deadline come from TikTok, while the definition of “today” for message checks uses local midnight on the phone.

A streak can therefore be fading but not yet expired. Those chats may still need a message. A gray flame alone does not establish who last replied or whether a message was already sent today.

## 4. Finding conversations and reading messages

The messaging engine first has to identify the correct conversation. It validates more than a visible username.

For a private chat, it checks details such as:

- Conversation ID and short ID.
- Conversation type.
- The signed-in account and the other participant.
- The saved numeric TikTok account ID, when one exists.
- Message sender, status, message type, and server message ID.

After a conversation is verified, the app reads its recent message history. If necessary, it follows TikTok's history cursor to older pages. The first history request is smaller; later pages can request more messages. Pagination has time and page limits so a busy conversation cannot keep a run occupied indefinitely.

### Partial history

A partial response is not the same as a complete history. The app preserves useful evidence from pages it has already verified, but it does not pretend that a missing page proves nobody sent a message.

For private chats, the sender can proceed with a verified recipient even when some history is incomplete. That is a deliberate availability trade-off, but it carries a duplicate risk: a message you manually sent in TikTok may be absent from the portion of history TikTok returned.

Group sends are stricter. The app needs a complete inbox match and enough valid group history to determine whether **you** have already written today. A message from another group member does not count as your message.

Read-only activity checks never submit messages. They can display partial results and mark the activity as incomplete when the available evidence is insufficient.

## 5. Deciding whether a message is due

For each enabled recipient, the app refreshes streak information and checks the conversation before sending.

A private chat is generally skipped for the day when:

- Its flame is currently active.
- An outgoing message from the signed-in account is already recorded today.
- A restore has already been confirmed today.
- A previous send is still unresolved and has a pending marker.

Fading streaks and chats without a current streak can still be eligible. When auto-restore is enabled, an eligible expired streak is checked for restoration before the app moves on to sending.

Groups are checked for an outgoing message from the signed-in account since local midnight. A message from someone else does not satisfy that check.

The final recipient queue is re-evaluated after fresh streak data is fetched. For a manual selection, the refresh can remove recipients that no longer need work, but it does not add recipients that the user did not select.

## 6. Sending and confirmation

The Android [engine](../src/android/kotlin/Engine.kt) and iOS [store](../src/ios/StreakSaverHost/StreakStore.swift) coordinate a run. Both use Rust to verify recipients, check history and confirm delivery.

A Direct API send follows these steps.

1. **Prepare the conversation.** Resolve the recipient, verify the account and conversation, and read the available message history.
2. **Check for an existing message.** If the signed-in account already wrote today, the app skips the send. A pending marker from an unresolved attempt also prevents a repeat.
3. **Save a pending marker.** The app records the intended recipient and attempt locally before submitting the request. This protects against another run repeating the same send while the result is unknown.
4. **Submit once.** Rust creates a unique client message ID and sends the message using TikTok's messaging protocol.
5. **Validate the receipt.** The response must contain a valid server message ID and acceptable status/check fields. If TikTok returns a client message ID, it must match the one generated for this request.
6. **Read the message back.** The client checks the same conversation for the exact message, matching its server ID, conversation identifiers, message type, text, status, and sender when known.

The readback checks happen after short delays to allow the message to appear in the conversation. An accepted HTTP/API request alone is not treated as final proof of delivery.

### WebView on Android

In **Settings → Send mode**, WebView changes how the app submits a message. The selection applies to manual and scheduled runs. The [browser](../src/android/kotlin/WebSender.kt) uses the signed-in TikTok website. The [script](../src/android/assets/tiktok_automation.js) matches the current username or exact group name against the open chat header. It stops if a draft is present or the recipient changes. Opening a chat may mark it as read.

The script presses Enter once. Rust checks the verified conversation for a new outgoing message with matching text, sender and timestamp. An uncertain result keeps the pending marker. The app never retries that submission through the other mode.

### Result meanings

| Result | Meaning | What happens next |
|---|---|---|
| **Confirmed** | The submitted message was found in the correct conversation. | The send time is saved and pending markers are cleared. |
| **Accepted by TikTok** | A legacy run received a TikTok receipt but did not perform the current readback verification. | The receipt still counts as evidence for that day. |
| **Not sent** | The app could not prepare or submit the message. | A later check may try again after revalidating the recipient. |
| **Rejected** | TikTok explicitly rejected the request. | The result is recorded; an eligible retry must still pass the normal checks. |
| **Unconfirmed** | The request may have reached TikTok, but the receipt or message could not be verified. | The pending marker stays. Check TikTok before attempting another send. |
| **On hold** | A previous attempt is unresolved for the current day. | The app skips resubmission until it gets confirming evidence or the day changes. |

The important distinction is between **not submitted** and **submitted but unconfirmed**. Repeating an unconfirmed request could send a duplicate, so the app does not automatically treat it as a normal retryable failure.

## 7. Streak restoration

Auto-restore is enabled by default. It can use one of the limited restores TikTok makes available, so users can turn it off in Settings.

Restoration is limited to private chats. Before requesting one, the [restore client](../src/streak-dm/src/restore.rs) checks that:

- The conversation is verified and includes the signed-in account and the saved friend.
- There is exactly one matching private streak record.
- The streak has at least three days and the loss time matches the expected `end_at`.
- The streak has expired, the restore deadline is still in the future, and TikTok reports a positive remaining restore count.

The engine then requests current eligibility information and refreshes the streak records. It checks the same conversation, day count, loss time, deadline, and remaining count again before submitting the restore request.

After the request, it polls the streak records up to four times, waiting 1.2 seconds between checks. A restore is confirmed only when the same streak is active again with a future end time and at least the previous day count.

An uncertain restore is not silently treated as successful. The local attempt marker helps prevent repeatedly spending a restore for the same loss. A confirmed restore and a confirmed message are separate outcomes: a restore does not itself mean a message was sent today.

## 8. Android scheduling and background recovery

Android uses native scheduling and foreground execution. The relevant implementation is in [Schedule.kt](../src/android/kotlin/Schedule.kt), [RunRecovery.kt](../src/android/kotlin/RunRecovery.kt), [Background.kt](../src/android/kotlin/Background.kt), and [Engine.kt](../src/android/kotlin/Engine.kt).

### Daily schedule

The app supports a fixed local clock time or an interval of 1–23 hours. Interval scheduling is based on the last daily run. Scheduled sends are enabled by default after sign-in, but an explicit user opt-out is preserved.

When enhanced scheduling is enabled and Android permits exact alarms, the app tries these routes in order:

1. **Alarm clock alarm.** Uses `AlarmManager.setAlarmClock()`.
2. **Exact alarm.** Falls back to `setExactAndAllowWhileIdle()`.
3. **Network job.** If exact scheduling is unavailable or registration fails, uses `JobScheduler` with a minimum delay and a network requirement.

The JobScheduler fallback is not an exact-time guarantee. Android can defer it, and the network condition means it waits for connectivity. The app records which route was registered and surfaces a scheduling issue if registration fails.

The alarm receiver re-arms schedules after device boot, app replacement/update, system clock changes, timezone changes, and exact-alarm permission state changes.

### Per-recipient recovery checkpoints

The foreground service is deliberately `START_NOT_STICKY`; it does not rely on Android recreating that service with the original intent. Instead, the app maintains a separate recovery record and a persisted JobScheduler backup.

For a scheduled run:

1. The alarm is claimed and a run token is saved with the work record.
2. Before recipient processing begins, the app saves the selected recipient scope.
3. After each recipient finishes, that recipient is removed from the saved scope unless the failure is eligible for another attempt.
4. The checkpoint includes the run token, run type, local day, and remaining recipient identifiers. It does **not** store the session cookie or outgoing message body.
5. A persisted recovery job is registered so Android has another route to resume saved work if the service or app process stops.

When recovery starts, the app validates the current day, schedule setting, login state, run token, recipient identity, and current friend settings again. Removed, disabled, changed, or unresolved recipients are not blindly replayed. Pending/unconfirmed sends remain protected by their local markers.

If the operating system stops a running job, the app uses its own recovery job rather than asking Android to replay the already-claimed alarm. A user-requested stop clears the saved work; an interruption can keep eligible work for recovery.

### Network recovery and retry limits

The app checks for a validated internet connection before starting a scheduled send. If the phone is offline, it saves the work and waits for a network-constrained job. While the process is alive, a network callback can wake recovery when Android reports validated connectivity. The persisted JobScheduler job remains the fallback when the process is not alive.

Network-triggered recovery is throttled so repeated connectivity changes do not start repeated runs. The recovery system allows up to three recovery attempts per local calendar day. Other eligible temporary failures can schedule an hourly retry. Recovery work expires at the end of its local day.

Automatic retry is conservative. A failure before message submission can be eligible for another attempt after the recipient is checked again. A message that was submitted but could not be confirmed is held instead of automatically resent.

### Foreground service and wake lock

A scheduled send runs in an Android data-sync foreground service with an ongoing notification. The service uses a partial wake lock with a ten-minute timeout. While recipient progress remains recent, it renews that lock every eight minutes. If work stops making progress, the lock is not renewed indefinitely.

This is a renewable timeout, not a hard ten-minute maximum for the entire run. A very slow or stalled request can still lose the wake lock, and Android or a device manufacturer can impose additional limits. The persisted recovery job is the separate safety path for interrupted work.

### Low-battery runs and device settings

When **Send on low battery** is enabled, a runtime receiver can queue an early network-constrained job after Android reports low battery. The receiver exists while the app process is alive. The job rechecks the local day, schedule setting, session, and eligible recipients before doing work, and it is limited to one low-battery run per day.

**Settings → Background activity** reports conditions that can delay scheduled work, including exact-alarm access, battery optimization, background restrictions, Battery Saver, notifications, and saved recovery/scheduling failures. The app can open the relevant Android settings screens, including the system request to exempt Streak Saver from battery optimization.

These measures improve reliability but cannot guarantee an exact execution time on every Android device. Manufacturer battery management, force-stop, revoked permissions, offline periods, and Android background limits can still interrupt or delay work.

## 9. iPhone scheduling and widgets

The **Maintain TikTok Streaks** Shortcut runs a background [LiveActivityIntent](https://developer.apple.com/documentation/activitykit/activity). The SwiftUI app uses the same Rust engine for manual and automated sends. If permitted, the Lock Screen shows progress counts. The Live Activity provides no extra execution time. iOS may interrupt a long run. See [iPhone scheduling](ios-limitations.md).

The WidgetKit extension shares data with the host app through an App Group when the required signing entitlement is present. Widget timeline refresh times are requests to iOS, not guaranteed execution times. A widget send action opens the host app to perform the work; the widget does not send messages independently in the background.

See [the iOS build notes](../src/ios/README.md) for signing and App Group requirements.

## 10. Local run history and activity labels

The app stores summaries and delivery outcomes locally so **Home**, **Friends**, and **Last run** can explain what happened.

Activity labels are based on verified message timestamps, not only on flame color. For example:

- **Waiting for a reply** means the app found your outgoing message today but has not found an incoming reply today.
- **Last from them** shows the latest incoming message found in the private chat.
- **No messages today** means the latest successful check found no qualifying messages for the current local day.
- **Only part of the inbox loaded** means the streak lookup may have succeeded, but the inbox was not complete enough to verify the conversation.
- **Only part of today's chat loaded** means the conversation was found, but the available history could not establish full-day coverage.

The app avoids assigning a “who missed yesterday” label unless it has enough verified history to establish that the read reaches before yesterday and compare both participants' latest messages.

Run history is stored on the device. Pending-send and restore markers are also local to an installation; two phones running the app cannot coordinate their sends or holds.

## 11. Native Rust interface

The Rust library is compiled for each platform and called through a small native interface. Android uses a [JNI bridge](../src/android/bridge.c) and packages Rust shared libraries for `arm64-v8a` and `x86_64`. iOS links the Rust library as a static library and calls it from [NativeSender.swift](../src/ios/StreakSaverHost/NativeSender.swift).

The C interface exposes eight operations:

| Operation | Purpose |
|---|---|
| `streak_open` | Creates a session using the TikTok cookies. |
| `streak_counts` | Reads streak records for saved account IDs. |
| `streak_directory` | Discovers eligible streaks and account/profile information. |
| `streak_profile` | Resolves a username to public profile details and an account ID. |
| `streak_prepare` | Verifies a recipient/conversation and prepares activity, send, or restore work. |
| `streak_send` | Sends the message for the currently prepared conversation and verifies it. |
| `streak_restore` | Requests restoration for the currently prepared private conversation. |
| `streak_close` | Releases the session and its resources. |

Preparation modes distinguish read-only activity, normal sending, private sends that can tolerate incomplete history, and restore-only verification. A restore-only preparation cannot authorize a message send. Each platform serializes access to its native session; a prepared conversation is consumed by a send or restore operation and must be prepared again before another write.

The Rust crate uses `reqwest` with Rustls for HTTPS, `prost` for Protocol Buffers, `serde_json` for JSON, `tokio` for asynchronous work, `ring` for HMAC operations, and `uuid` for outgoing client message IDs. The message request format was adapted from [etrnkz/tiktok-api-rs](https://github.com/etrnkz/tiktok-api-rs) at the referenced upstream revision; see the included [license](../src/streak-dm/LICENSE.tiktok-api-rs).

## 12. Source code map

| File or directory | Responsibility |
|---|---|
| [`src/android/kotlin/Model.kt`](../src/android/kotlin/Model.kt) | Local models, settings, eligibility helpers, and Android cookie access. |
| [`src/android/kotlin/Engine.kt`](../src/android/kotlin/Engine.kt) | Android run orchestration and recipient processing. |
| [`src/android/kotlin/Schedule.kt`](../src/android/kotlin/Schedule.kt) | Alarms, JobScheduler jobs, foreground service, connectivity, and recovery handoff. |
| [`src/android/kotlin/RunRecovery.kt`](../src/android/kotlin/RunRecovery.kt) | Persisted per-run checkpoints and retry/recovery state. |
| [`src/android/kotlin/Background.kt`](../src/android/kotlin/Background.kt) | Background diagnostics, settings shortcuts, and low-battery scheduling. |
| [`src/streak-dm/src/inbox.rs`](../src/streak-dm/src/inbox.rs) | Inbox discovery, message history, outgoing requests, receipts, and readback. |
| [`src/streak-dm/src/direct.rs`](../src/streak-dm/src/direct.rs) | Reuse of previously verified private conversation references. |
| [`src/streak-dm/src/directory.rs`](../src/streak-dm/src/directory.rs) | Streak directory and account/profile discovery. |
| [`src/streak-dm/src/activity.rs`](../src/streak-dm/src/activity.rs) | Streak record decoding and message activity summaries. |
| [`src/streak-dm/src/restore.rs`](../src/streak-dm/src/restore.rs) | Restore eligibility, requests, and confirmation. |
| [`src/streak-dm/src/proto.rs`](../src/streak-dm/src/proto.rs) | TikTok messaging Protocol Buffer definitions. |
| [`src/ios/StreakSaverHost/`](../src/ios/StreakSaverHost/) | SwiftUI application, login, settings, and native sender. |
| [`src/ios/StreakSaverExtension/`](../src/ios/StreakSaverExtension/) | WidgetKit extension. |
| [`src/ios/SharedAppIntents/`](../src/ios/SharedAppIntents/) | Shortcuts and widget App Intents. |

## 13. Troubleshooting

| Symptom | What it usually means | What to do |
|---|---|---|
| **Only part of the inbox loaded** | Streak data may be available, but inbox discovery did not verify the full conversation list. | Check the signed-in account and try the read again later. Do not assume an unverified group is safe to message. |
| **Only part of today's chat loaded** | The chat was found, but history did not establish full coverage of today. | Check TikTok manually before sending, especially if you may have already written today. |
| **Send unconfirmed** | The request may have reached TikTok, but readback did not verify it. | Open the conversation in TikTok. Do not immediately resend. |
| **Log in again** | TikTok rejected, expired, or changed the session. | Sign in again inside Streak Saver. |
| **No Restore streak option** | The chat is not an eligible private streak, the deadline passed, or no restore remains. | Check the current streak details and remaining restore count in TikTok. |
| **Scheduled sends may be delayed** | Android may be missing an alarm, background, battery, notification, or recovery requirement. | Open **Settings → Background activity** and resolve the listed issue. |
| **Widget has no current data** | Widget sharing or refresh may be unavailable. | Open the app, check App Group signing, and allow iOS to refresh the widget. |

For bug reports, include the app version, platform version, the visible error, and relevant **Last run** results. Never post session cookies, private chat contents, or account credentials.

## 14. Project origins and acknowledgements

This project began as a fork of [Jon2G/TiktokStreakSaver](https://github.com/Jon2G/TiktokStreakSaver). The upstream Android implementation uses .NET MAUI and WebView-based automation. This fork keeps the same general purpose but replaces the messaging workflow with a shared native Rust client and native platform interfaces. See [What's different from upstream?](DIFFERENCES.md) for a side-by-side comparison and the trade-offs in background scheduling.

The direct-message Protocol Buffer request format was adapted from [etrnkz/tiktok-api-rs](https://github.com/etrnkz/tiktok-api-rs); its license is included in this repository. Earlier interface and scheduling work also drew on community projects and contributions credited in the main [README](../README.md).

---

**Disclaimer:** Streak Saver is unofficial and is not affiliated with or endorsed by TikTok. Its messaging and streak endpoints are undocumented and can change at any time. Automated messaging may affect your account, and restoring a streak may consume a limited restore. Use responsibly and check TikTok before repeating an unconfirmed action.
