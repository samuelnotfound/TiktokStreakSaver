# How Streak Saver works

The two apps share a Rust client for reading TikTok data, sending a message and restoring a streak. Kotlin and Swift decide which chats to process and when. They also own login, local storage, reminders and the interface.

## What comes from the Rust project?

[etrnkz/tiktok-api-rs at e76afef](https://github.com/etrnkz/tiktok-api-rs/tree/e76afef) is the source of the adapted direct-message Protocol Buffers and request format. See [the MIT license](../src/streak-dm/LICENSE.tiktok-api-rs). The app compiles the subset in [streak-dm](../src/streak-dm), so it has no running Rust server or separate API key.

| Component | Responsibility |
| --- | --- |
| [proto.rs](../src/streak-dm/src/proto.rs) | Encodes inbox, conversation history and text-send requests and decodes responses. |
| [inbox.rs](../src/streak-dm/src/inbox.rs) | Loads conversations, resolves accounts and group names, reads recent activity, sends text and confirms delivery to the chat. |
| [directory.rs](../src/streak-dm/src/directory.rs) | Looks up private streaks and matches IDs to usernames, names and photos. |
| [activity.rs](../src/streak-dm/src/activity.rs) | Decodes streak data and checks whether the recent messages are sufficient for a daily decision. |
| [restore.rs](../src/streak-dm/src/restore.rs) | Checks the lost streak and verifies restoration against a fresh list. |

[lib.rs](../src/streak-dm/src/lib.rs) exposes seven calls through [Messaging.h](../src/ios/StreakSaverHost/Messaging.h). Android uses [JNI](../src/android/bridge.c) and packages a shared library for each processor. [Swift](../src/ios/StreakSaverHost/NativeSender.swift) links a static library.

1. `streak_open` creates a session from the current TikTok cookies.
2. `streak_counts` matches saved account IDs against the private streak list.
3. `streak_directory` returns a read-only snapshot of the account and its streaks.
4. `streak_prepare` resolves one chat and reads its messages and streak status.
5. `streak_send` submits one text to the prepared conversation.
6. `streak_restore` tries to restore the prepared private streak.
7. `streak_close` releases the session.

The messaging requests use `get_by_user_init` for the inbox, `get_by_conversation` for recent history and `send` for text. This fork adds the separate mobile streak calls for listing streaks, checking information and requesting a restore. It also adds the account checks and the read after a send. The app does not use the upstream project’s general client as a runtime dependency.

Either write consumes the prepared chat. After a restore the app has to prepare the chat again before sending. Opening Friends or importing only uses read operations.

## Login and account data

TikTok handles sign-in inside [Android WebView](../src/android/kotlin/LoginActivity.kt) or [WKWebView on iPhone](../src/ios/StreakSaverHost/SettingsView.swift). The login screen closes when the app finds a usable session cookie. iPhone also checks for an existing session when the browser opens. A stored cookie can expire or be revoked between checks. TikTok can still require another login.

The client sends applicable cookies to TikTok’s messaging service. The mobile streak requests receive only the session cookie. Public profile requests omit login cookies. The apps display a profile photo when TikTok supplies a usable image, with a fallback initial. iPhone keeps a small in-memory photo cache by verified TikTok ID until sign-out. Manual import refreshes the photo even if its URL is unchanged. A missing photo makes the profile eligible for another lookup after five minutes. See [the privacy policy](../PRIVACY.md) for storage and sign-out behavior.

## Finding friends and groups

On refresh, both apps check saved account IDs first. A single matching private chat can update the count even if the profile or message history is unavailable. Missing or ambiguous matches leave the last known count in place. This check alone cannot add a friend, send a message or spend a restore. Import reuses the same streak list when available.

**Import from TikTok** reads the private streak list separately from the paginated inbox. A friend doesn’t have to appear on the first page of messages. The client looks for the account ID shared by private conversation pairs and falls back to the inbox if needed. One pair alone can’t establish which of two IDs belongs to the signed-in person.

For each active or fading private streak, the importer looks up the other account’s username before requesting optional profile details. A missing photo doesn’t block import. If TikTok can’t supply a username, the importer can still refresh an existing friend by verified ID. It lists unresolved new accounts separately. Conflicting IDs, duplicate usernames and ambiguous matches are skipped.

The [Kotlin merge](../src/android/kotlin/Model.kt) and [Swift merge](../src/ios/StreakSaverHost/StreakMerge.swift) preserve custom names and disabled switches. A changed username can update a saved account when its ID still matches. A different account taking an old username does not inherit its ID.

- **Automatic import** runs after login and on later refreshes or scheduled runs when due. A successful check normally waits six hours before another import. Partial results can be retried sooner. Removed friends stay excluded.
- **Manual import** checks immediately, including friends you previously deleted. Only matched current streaks are added back. Newly added rows start enabled. Import does not restore a lost streak or send a DM.
- **Add username** can work before a streak exists. The sender needs a matching conversation in the signed-in account’s inbox. It cannot start a new conversation from a public profile alone.
- **Add group** uses the exact group name. There must be one matching group in a complete inbox, and the signed-in user must be a participant.

## Day counts, replies and sending

The flame number comes directly from TikTok’s streak record. A live private streak has at least three days and a future end time. Its flame turns gray after the active period and before the end time. A failed lookup can leave a previous count visible. A flame alone can’t tell you whether anyone messaged today.

If an inbox page stalls or fails to load, the client retries it once and keeps earlier pages. When a saved friend is missing from the inbox, Friends can use the private conversation ID from a unique streak record to look for activity. It requires a matching message from today and checks both participants and the returned conversation IDs. This fallback cannot mark a chat as quiet, send a message or restore a streak.

Each app supplies midnight in the device’s local time. The Rust client starts with 20 recent messages in the selected conversation. It retries a partial page with a limit of 100. For display only, it can fall back to a matching message from today’s inbox when the individual chat read fails. That fallback cannot authorize a message or restore. If older history is available, it checks whether the page reaches before midnight or already contains enough evidence to skip a send. Incomplete history is not treated as an empty chat.

| Friends status | What it means |
| --- | --- |
| Waiting for a reply | You wrote today and the app has no message from this friend today. |
| Replied, followed by a time | The friend wrote today. This is the latest observed time, even if they wrote first. |
| No messages today | The last successful check found no qualifying message today. |
| Last checked or a specific read error | The most recent attempt couldn’t verify the chat. A streak count alone supplies no reply history. |
| Active today or Quiet at last check | Group activity is based on messages from any participant. |

The [Android engine](../src/android/kotlin/Engine.kt) and [iPhone store](../src/ios/StreakSaverHost/StreakStore.swift) skip disabled chats and avoid a second private message after a same-day send. Before writing, the app saves a pending marker for the row and recipient. Rust checks the server acknowledgement and looks for a new matching message ID, conversation, text and sender when known. It reads the chat again up to three times without resubmitting the message.

**Last run** separates chats that failed a check before submission (**Not sent**) from requests TikTok rejected, messages without a verified receipt (**Unconfirmed**) and previous attempts that blocked another send (**On hold**). A confirmed result means the message appeared in the conversation. It does not indicate that someone opened it. If the result is uncertain, the pending marker prevents another attempt that day, including after a verified friend is deleted and re-imported. Check the TikTok conversation before taking further action. Separate devices have their own local markers, so avoid scheduling the same account on both at once.

## Streak restorer

Auto-restore defaults to on. You can turn it off in **Settings** or choose an eligible friend’s **Restore** button. A daily send run can attempt a restore. The evening check only reports deadlines.

1. Verify the private chat, both account IDs, the exact loss time and a future restore deadline. TikTok must report a positive remaining count. Unknown and zero are different, and neither permits an automatic attempt.
2. Record the attempt locally for that person and loss. Ask TikTok for streak information and read the current streak list again. Stop if the chat, day count or eligibility changed.
3. Request one restore. Check the refreshed streak list for the same chat with a future end time and at least the previous number of days.
4. If the result remains uncertain, check TikTok. The app keeps the attempt marker to avoid spending another restore on the same loss.

Remaining restores are shown per friend when known. Friends shows one summary value when available counts agree. The app never adds the counts together. TikTok controls eligibility and whether a restore is granted.

## Scheduling, history and widget

[Android scheduling](../src/android/kotlin/Schedule.kt) uses exact alarms when allowed and a network-dependent job otherwise. Scheduled runs are optional. The scheduler supports a fixed local time or a recurring interval. Some failed checks can trigger up to three hourly retries before the end of the day. A run checks the conversation again before sending. Android may delay work during battery restrictions or while offline.

On iPhone, **Maintain TikTok Streaks** and **Check Streak Replies** open the app through Shortcuts. [The widget](../src/ios/StreakSaverExtension/StreakSaverExtension/StreakWidget.swift) reads the same enabled private friends and local-day send times through the shared App Group. Signing the widget and app with incompatible entitlements prevents sharing. See [iPhone scheduling](ios-limitations.md).

The evening check can notify you about missing private replies. With **Message quiet groups** enabled, it sends only to enabled groups that appear quiet all day. A failed or empty group read blocks the send. Turn off that option for a read-only evening check.

On Android, **Send on low battery** listens for the system warning while the app process is alive. It queues network work for the same local day, rechecks the schedule and the switch, and only considers enabled private chats still due. This early run leaves the normal alarm in place. If the phone shuts down first, no early message can go out.

**Last run** on Home opens local run results. The daily progress card also includes same-day messages seen in TikTok, so its total can exceed the number of messages this app sent.

## If a chat is missing

- After deleting a friend, use **Import from TikTok**. Opening Friends alone respects the deletion.
- If the importer lists an unresolved streak, retry later or add the current username. Missing profile data and conflicting identities are different problems.
- If a streak appears but the sender can’t find the chat, open TikTok and check the account and conversation. Streak discovery and messaging use separate data.
- If TikTok rejects the session, log in again. Never paste session cookies or private conversation contents into a bug report.
