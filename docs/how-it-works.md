# How Streak Saver works

[User guide](../README.md) · [Build and test](build.md) · [Privacy policy](../PRIVACY.md)

Streak Saver uses two independent sources of information. TikTok’s **streak records** give the day count and deadlines. Its **messaging service** supplies conversations and the messages in them. The distinction explains why a friend can show a bright 42-day flame alongside “Only part of the inbox loaded.”

| Question | Evidence the app needs |
| --- | --- |
| Is the streak active? | A matching private streak with a valid day count and end time. |
| Did either person write today? | A matching message and its timestamp, or a previously confirmed send saved on this device. |
| Can the app send? | An enabled friend without an active flame, a verified conversation and no known send or unresolved attempt today. A verified private chat can still receive a message if history is incomplete. |
| Did the message go through? | **Confirmed** means the app read the message back from the chat. Older runs may show **Accepted by TikTok** for a receipt without readback. |
| Did a restore work? | A refreshed streak record for the same chat showing a future end time and at least the previous day count. |

## Contents

- [Sign-in and storage](#sign-in-and-storage)
- [Finding friends and matching accounts](#finding-friends-and-matching-accounts)
- [Reading flames and restore counts](#reading-flames-and-restore-counts)
- [Inbox and message history](#inbox-and-message-history)
- [Sending and confirmation](#sending-and-confirmation)
- [Restoring a streak](#restoring-a-streak)
- [Daily runs, groups and reminders](#daily-runs-and-groups)
- [Troubleshooting](#troubleshooting)
- [Shared Rust client and project origins](#shared-rust-client-and-project-origins)

## Sign-in and storage

TikTok handles login in an [Android WebView](../src/android/kotlin/LoginActivity.kt) or [iPhone WKWebView](../src/ios/StreakSaverHost/SettingsView.swift). The phone checks for a usable session cookie, closes the sign-in screen and begins a refresh. An existing iPhone session can satisfy the check as soon as the browser opens. A cookie can still expire or be revoked later. When TikTok rejects the session, the app can ask you to sign in again. Android opens TikTok’s login menu and shows the sign-in methods TikTok offers.

| Destination | Data sent | Purpose |
| --- | --- | --- |
| TikTok messaging service, `im-api-sg.tiktok.com` | Applicable TikTok cookies, conversation details and the outgoing text for a send | Resolve chats, read recent messages, send text and verify the result |
| TikTok mobile service, `api-va.tiktokv.com` | The `sessionid` cookie and the relevant account or conversation IDs | Read streaks, check eligibility and request a restore |
| Public TikTok profiles and images | Profile or image requests without login cookies | Resolve current usernames, display names and photos |

On Android, [the local store](../src/android/kotlin/Model.kt) uses app preferences and the login browser’s cookie store. On iPhone, [LoginSession](../src/ios/StreakSaverHost/NativeSender.swift) filters the browser cookies by domain, path and expiry and checks for a single distinct session. [SharedSettings](../src/ios/StreakEngine/StreakEngine/SharedSettings.swift) uses the shared App Group when available so the widget can read the same data.

Signing out clears the sign-in session and account profile. Saved chats, message settings and run history remain on the device. Review them before scheduling a different account. The in-app privacy screen uses the copy of [PRIVACY.md](../PRIVACY.md) packaged at build time.

## Finding friends and matching accounts

Each saved friend has a local row ID, a username and, when verified, a numeric TikTok account ID. A group uses its exact name. The name shown in the list can be a custom label.

### Refreshing an existing friend

First, [the directory client](../src/streak-dm/src/directory.rs) compares the saved numeric IDs with the participants in TikTok’s private streak records. A saved ID must match a single valid record to update its count this way. This works even when profile lookup fails or the inbox stops loading. Missing or ambiguous records leave the previous count in place. This step cannot add a friend or authorize a send.

Pulling down on Home or Friends asks for streak data in one batch. It never opens individual chats, even if TikTok omits a streak. Automatic refreshes and imports can also discover friends and update their profiles without reading each chat’s history.

To check one conversation, tap a name in **Friends** and choose **Check activity**. This also works for active streaks, disabled friends and groups. Opening a friend on its own shows saved information.

### Importing new streaks

1. Fetch the streak list. If the first read fails, the client waits half a second and tries once more. A successful result can serve both the count refresh and the directory lookup in the same session.
2. Identify the signed-in account by finding the ID common to the private conversation pairs. One pair alone leaves two possibilities. If needed, the client also checks the inbox. Discovery stops if ownership remains ambiguous.
3. Keep current private streaks with at least three days, a future end time and a valid active period. Reject duplicate or conflicting pairs. Look up usernames and fetch names and photos as usernames become available. Separate queues let the app keep finding usernames while slower profile requests finish.
4. [Android](../src/android/kotlin/Model.kt) and [iPhone](../src/ios/StreakSaverHost/StreakMerge.swift) merge verified entries into the saved list. They keep custom names and enabled switches. A matching numeric ID can update a changed username. A different ID taking an old username cannot replace the saved ID.
5. If a username is missing, an existing friend with that ID can still get updated counts. A new unresolved account stays out of the send list. A missing photo alone does not block import.

Automatic import normally waits six hours after a complete result. Partial profile results can become eligible for another lookup after five minutes. The app checks those intervals the next time it runs. They do not wake a sleeping phone. Android saves the next import time in preferences. [iPhone](../src/ios/StreakSaverHost/StreakDirectory.swift) keeps it in memory.

| Action | Effect on later runs |
| --- | --- |
| Disable a friend | The row stays in Friends and the next import preserves the disabled switch. |
| Delete a friend | The app records an exclusion by account ID or username. Automatic imports respect it. The TikTok conversation stays intact. |
| **Import from TikTok** | An explicit import can re-add eligible deleted friends. New rows start enabled. The import itself only reads data. |
| Add a username | The app looks up the TikTok account ID, display name and photo before saving. If lookup fails, you can save the username for later verification. Sending requires an existing conversation. A streak is optional. |
| Add a group | Enter its exact name. The app needs one matching group in a complete inbox and proof of membership. |

### Photos

[Android](../src/android/kotlin/Surface.kt) and [iPhone](../src/ios/StreakSaverHost/FriendsView.swift) save a small picture on the device for each friend with a TikTok account ID. Imports load pictures for all matched friends, including those outside the visible rows. When the app reopens, it can show the saved picture while fetching a newer one. If a link expires, the last good picture stays visible. Removing a friend deletes their saved thumbnail. Signing out clears all saved thumbnails.

Active flames use the day count from TikTok. They start orange and turn red at 30 days, pink at 100, purple at 200 and blue at 300. Fading flames stay gray at every tier.

## Reading flames and restore counts

[activity.rs](../src/streak-dm/src/activity.rs) decodes the day count and deadlines from TikTok’s streak record. The app uses that reported count directly. It does not need to count old chat notices.

| Field | Interpretation |
| --- | --- |
| `kind`, `chat` | Conversation type and identifier. Private streaks use type 1. |
| `days` | Day count. The app displays a live flame for a private streak of at least three days whose end is still in the future. |
| `active_before` | Before this time a live flame is bright. At this time it turns gray. |
| `end_at` | At this time the streak stops being live. The value also identifies this particular loss for restore attempts. |
| `restore_until` | Last boundary for requesting recovery. The deadline must still be in the future. |
| `remaining` | Optional restore count. A missing count means unknown. A reported zero means none left. Neither allows a restore. |

Friends shows the restore count under each name when TikTok supplies it. A missing count stays hidden, while a reported zero appears as “0 restores left.” Tap a name for the username, replies and any inbox warning. A previous flame can stay visible through a failed refresh. The flame’s timing comes from TikTok, while “today” for the daily message uses local midnight on the phone.

## Inbox and message history

Once the inbox confirms membership in a private chat, the app saves its conversation ID, short ID and inbox type with that friend. A local verification tag ties those IDs to the current login and the friend's TikTok ID. A new login requires a fresh lookup.

On later checks and sends, [the Rust client](../src/streak-dm/src/direct.rs) requests that chat’s recent messages directly. It checks the conversation IDs, chat type and participants against the response. Empty history, a changed short ID or an interrupted read triggers inbox discovery. A rejected request, expired login or conflicting sender stops the attempt. Groups and restores still require a current inbox membership check.

### Resolving the conversation

During discovery, [the inbox client](../src/streak-dm/src/inbox.rs) follows the 64-bit `next_cursor` while `has_more` is true. The separate `per_user_cursor` tracks user synchronization. The client allows up to 100 pages within a 20-second loading window. A network failure, incomplete response or repeated cursor can trigger one retry after 350 milliseconds. The client keeps usable rows from earlier pages and removes duplicates.

If a selected chat is missing from a partial inbox, the client resumes at the interrupted page. A looping cursor restarts pagination from the first page. This extra pass has a ten-second budget and is shared across recipients. Earlier chats remain available. Groups require the complete list because a second group with the same name might be on a later page.

For a linked friend, the client searches for the saved ID paired with the signed-in account. For an unlinked username, it looks up the handles of inbox participants in batches of four and compares them without regard to letter case. The client requires a unique matching conversation and membership. The app also checks the other saved rows for duplicate recipients.

### Checking today’s messages

The phone passes the start of the local day to Rust. The client requests 20 recent messages. When TikTok indicates older messages exist, the client needs evidence that the page reaches before midnight or that there is enough activity to skip sending. In a private chat, a message from the friend alone cannot rule out an earlier outgoing message.

For busy private chats, Rust follows TikTok’s history cursor past the first page, requesting up to 100 messages at a time. Sending stops searching as soon as it finds your outgoing message since local midnight. **Check activity** can continue to look for the other person’s reply. Both stop when they reach yesterday, exhaust the chat or hit the 10-second history limit. A repeated cursor ends the search. When a later page fails, verified messages from earlier pages still count. If history is incomplete, a manual or scheduled private send can continue for a verified friend. A message sent outside the app can be missed and duplicated. Group sends require a nonempty history that matches the group. A message from another member does not end the search for your own message.

The activity summary checks the conversation ID, short ID, chat type, sender, server message ID, status and message type. It normalizes timestamps to seconds and keeps the latest outgoing, incoming and overall times. A partial read keeps previously confirmed messages. A complete read can correct an older build's cached outgoing time when it exactly matches a restore notice and there is no outgoing message today.

| Friends label | Evidence |
| --- | --- |
| **Waiting for a reply** | The app has an outgoing message today and has yet to see an incoming one today. |
| **Last from you** | The latest outgoing message the app found or confirmed. Earlier days include the date. |
| **Last from them** | The latest incoming message the app saw today in a private chat, even if the friend wrote first. |
| **No messages today** | The last successful check found no qualifying private messages today. |
| **Last checked** | A previous check is available from an earlier day. |
| **Active today** or **Quiet at last check** | Group activity considers any participant. |

### What a partial inbox can tell you

A read-only check can show a reply from a recent inbox message. For a linked friend, the app can also read the conversation identified by the authenticated streak list. A verified direct history page reaching before local midnight can establish that there are no more messages to check today. A sparse preview cannot establish that.

Some private histories include older records whose sender is neither chat participant. When both conversation IDs match, both the reply and send checks ignore those records from before local midnight. They cannot count as a reply or prove that the check reached yesterday. A conflicting sender today blocks the send. Use **Check activity** on that friend to try again without sending.

For eligible friends, manual and scheduled runs check for outgoing messages in both the available chat history and the inbox preview. A missing inbox row can be recovered only for a saved numeric friend ID with one matching private streak, a known account owner and a server message that identifies the conversation and its short ID. Conflicting IDs, rejected requests and membership failures block the send. This recovery cannot authorize a restore. Read-only checks never submit messages.

## Sending and confirmation

The [Android engine](../src/android/kotlin/Engine.kt) and [iPhone store](../src/ios/StreakSaverHost/StreakStore.swift) choose which friends to process. The shared client checks each conversation separately.

1. **Refresh flames.** Manual and scheduled sends fetch current streak data and skip active flames. The app checks enabled friends with gray flames and friends added without a streak. A manual selection can shrink after this check, but the app never adds unselected recipients. A scheduled run can import new streaks first.
2. **Prepare the chat.** Verify the account and conversation, check today’s activity and consider eligible restores. A confirmed restore ends processing for this friend. Manual restores verify membership without reading message history.
3. **Skip duplicates.** A known outgoing message since local midnight covers the friend for the day, including one sent in TikTok. The app can still check an eligible restore. An unresolved attempt on this device blocks a repeat. A failed chat does not stop the remaining chats. Signing out or losing the session stops the run.
4. **Record the attempt.** Choose the saved text or a built-in random message. Save a pending marker against the local row and the verified peer ID or group name. This also protects against deleting and re-importing a verified friend on the same device.
5. **Submit once.** Rust records the attempted conversation for this session and assigns a unique client message ID. The receipt must have a positive server message ID, clean status and check codes, and a matching client ID if TikTok returns one. A server ID already present in the earlier history cannot confirm a new send.
6. **Read back the message.** The client waits 0.5, 1.2 and 2.4 seconds before successive checks, stopping at the first match. It checks the server ID, conversation identifiers, message type, exact text, status and sender when known. These checks only read history.

| Last run result | What happened | Repeat behavior |
| --- | --- | --- |
| **Confirmed** | The new message appeared in the chat. The recipient may still have it unread. | Saves the send time and clears the pending markers. |
| **Accepted by TikTok** (older runs) | A previous version received a receipt without verifying the message in the chat. | An existing receipt still blocks a repeat today. |
| **Not sent** | A check failed before submission. | A later run can check again. |
| **Rejected** | TikTok explicitly declined the submission. | Clears the pending markers. |
| **Unconfirmed** | The app submitted a request but could not verify the receipt or find the message. | Keeps the pending markers. Check the conversation in TikTok. |
| **On hold** | A previous attempt is still unresolved today. | Skips resubmission. A later read can establish that an outgoing message exists. |

**Home** counts live private streaks and expired ones that TikTok still allows you to restore. **Active** counts bright flames. **Waiting** includes fading and recoverable streaks. An outgoing message or a confirmed restore covers your part for today, even if the flame stays gray. A reply is never required to confirm your send.

**Send now** starts without a confirmation dialog. When no enabled friends need a message or automatic restore, Home shows **All set for today**. Unconfirmed submissions keep their hold until verified or the day changes.

In **Friends**, active streaks show the flame, day count and any remaining restores. They omit daily status labels. Message times stay hidden until you choose **Check activity**. For other enabled friends, **Sent** means the app saw an outgoing message or received a send receipt today. **Restored** means TikTok confirmed a restore or the app recognized a restore notice. A restore alone does not count as a sent message. A yellow warning marks a disabled chat.

**Last run** shows the results of a single run. Both apps retain up to 50 run records. Pending markers are local to each installation, so two phones cannot coordinate simultaneous runs.

## Restoring a streak

**Settings → Auto-restore streaks** defaults to on. The automatic path runs during a send. To restore one eligible streak manually, tap the name in **Friends** and choose **Restore streak**.

1. A verified private conversation must contain the signed-in account and the linked friend. [The restorer](../src/streak-dm/src/restore.rs) requires one matching record, at least three days, the expected loss time, an open recovery window and a positive remaining count.
2. The app records the peer ID and loss time locally before attempting recovery. This distinguishes a repeat attempt for the same loss from a separate loss in the future.
3. Rust requests eligibility information and fetches a fresh streak list. It checks the same chat, day count, end time, deadline and quota again. The restore request goes out only if these checks pass.
4. After requesting one restore, Rust reads the streak list up to four times, waiting 1.2 seconds between checks. Confirmation requires the same chat, a future end time and at least the original number of days.
5. An uncertain outcome leaves the local attempt marker in place. Check TikTok before trying manually. The apps clear the marker for specific pre-request failures such as an ineligible record, account mismatch or login failure.

TikTok decides whether to grant the restore. Group chats are excluded. A successful restore and a confirmed message are separate results.

## Daily runs and groups

| Trigger | Private chats | Groups |
| --- | --- | --- |
| Pull to refresh | Refresh streak data only | Skipped |
| Open Friends or import | Update streaks and discover profiles when due | Skipped |
| **Check activity** | Read the selected conversation | Read the selected group |
| **Send now** or daily automation | Check enabled friends and send only where still due. Auto-restore may run. | Check enabled groups for a message from you today. |
| **Retry failed** | Recheck only eligible failures from today. | Apply the same retry and group checks. |
| **Restore streak** | Check one selected friend and request recovery if eligible | Skipped |

### What counts as a send

The group name must have exactly one match in the complete inbox. The account must still belong to the group. Streak Saver checks your own messages from local midnight, even if someone else has posted more recently. Missing history, ambiguous names or unknown account ownership block a group send. Existing enabled groups stay enabled after updating. Private flame counts and restore eligibility never include groups.

**Retry failed** works from the latest recorded outcome for each chat today. It accepts a failure before submission or an explicit rejection. Disabled chats, resolved streaks, saved sends, restores and uncertain attempts are excluded. Each retry goes through the normal recipient and message checks. It does not change the daily schedule. A run can finish without a success notification. When alerts are allowed, failures name the affected chats. Android still displays the required foreground notification while working.

**Other chats** can show who missed yesterday. This uses verified private messages from the send check or **Check activity**. The app looks for a message older than yesterday to establish coverage, then compares each side’s last message before local midnight with the start of yesterday. If only you wrote, it shows “Failed to reply yesterday”. If only they wrote, it shows “You didn’t reply yesterday”. Missing evidence, both writing or neither writing leaves the label off. Refreshing streaks alone does not fetch message history.

### Android

Android turns scheduling on after login unless the user has already chosen a setting. Signing out cancels alarms without erasing that choice. [Schedule.kt](../src/android/kotlin/Schedule.kt) tracks daily sends and retries separately. **Scheduled runs** must be enabled. A fixed schedule uses local clock time. An interval schedule uses the last daily run and a configurable interval of 1 to 23 hours.

- **Enhanced scheduling** is on by default. When Android grants exact alarm access, Streak Saver first tries an alarm clock entry. The phone may display the next run as an upcoming alarm. Turning the feature off or having that request rejected selects a standard exact alarm instead. If exact alarms are unavailable, Streak Saver requests a network job that Android can delay. Rebooting, changing the clock or time zone, updating the app or granting alarm permission prompts a scheduling check.
- [RunRecovery.kt](../src/android/kotlin/RunRecovery.kt) saves a run identifier when an alarm fires. Before the first send, it saves the recipient list. Each finished chat is removed from the list unless it had a temporary failure before submission. A persisted Android job can resume this work after the process stops. It checks the current day, login, schedule and recipient identity again. It excludes disabled or removed chats and sends still awaiting confirmation. Pressing **Stop** cancels recovery for that run.
- A connection loss can trigger a retry when internet access returns. Repeated reconnects are limited to one attempt every 30 minutes. Other temporary failures before submission can retry after an hour. Recovery attempts share a limit of three per local day and expire at midnight. A regular scheduled run has its own timing.
- [Send on low battery](../src/android/kotlin/Background.kt) defaults to on. While the app process is alive, Android’s low-battery warning can queue an early network job. The job rechecks the local day, schedule, setting, session and enabled chats still due. It can run once per day and leaves the regular alarm in place. It cannot run after the phone powers off.
- **Settings → Background activity** shows the scheduling method, next run and recovery status. If Android refuses a job, tap **Retry**. When battery optimization is on, tap **Disable battery restrictions** on Home to request an exemption for Streak Saver. If the phone does not support the prompt, the app opens its system settings. Android and manufacturer restrictions can still delay background work.

### iPhone

[Shortcuts](../src/ios/SharedAppIntents/MaintainStreakShortcutIntent.swift) opens the app for **Maintain TikTok Streaks** and starts the daily run. A locked device or an interrupted foreground session can prevent completion. See [iPhone scheduling](ios-limitations.md).

The [widget](../src/ios/StreakSaverExtension/StreakSaverExtension/StreakWidget.swift) shows the streak and fading counts. It offers **Send now** only when Home has an eligible recipient. It requests another timeline at the earlier of local midnight and 30 minutes from now. The system chooses the actual refresh time. A [widget send request](../src/ios/SharedAppIntents/MaintainStreakIntent.swift) opens the host app to do the work. Incompatible signing or App Group settings can leave the widget without the app’s data.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| A deleted friend never comes back | Use **Friends → + → Import from TikTok**. Normal background imports remember exclusions. An ended streak will not be imported as a live one. |
| Fewer friends appear than expected | Review missing streaks. Retry a missing username later. For a conflict, check whether another saved row already points to that account. |
| A flame appears with **Only part of the inbox loaded** | The streak lookup succeeded but the inbox could not verify this conversation. Check the signed-in account and the actual chat in TikTok. Retry the read later. |
| **Only part of today’s chat loaded** | The chat was found, but the available history was insufficient to check the whole day. Look in TikTok before deciding whether to send manually. |
| A run shows zero confirmed | Open **Home → Last run** and read each result. Four failed checks before submission and four uncertain submissions require different actions. |
| A friend has no **Restore streak** button | Check the linked account, end time, restore window and remaining count. An absent quota, expired deadline or group chat prevents a manual restore. |
| The account needs to log in again | Use the in-app sign-in screen. Keep cookies, private messages and personal account details out of bug reports. |

## Shared Rust client and project origins

[Jon2G’s original project](https://github.com/Jon2G/TiktokStreakSaver/blob/ee50c6ce556b1a269af738e4363db52d4fb568ba/README.md) used TikTok’s web inbox to send messages. This fork uses a browser for sign-in and a shared Rust library for chat reads, sends and restores. Sending no longer depends on the website’s text field or send button. TikTok can still change its unofficial services.

The library adapts the direct-message Protocol Buffers and request format from [etrnkz/tiktok-api-rs at e76afef](https://github.com/etrnkz/tiktok-api-rs/tree/e76afef). See its [MIT license](../src/streak-dm/LICENSE.tiktok-api-rs) and the local [message definitions](../src/streak-dm/src/proto.rs). This project supplies the mobile streak lookups, restore logic, recipient checks and message verification. [RusdiEneri](https://github.com/RusdiEneri/TiktokStreakSaver/commit/cca1651688862e0fbb87eace55b64cc8549b672e) contributed the original login navigation fixes.

[Feener](https://github.com/eulfn/tiktok-streak-saver) inspired earlier versions of the scheduling controls.

### Native interface

[lib.rs](../src/streak-dm/src/lib.rs) implements the seven calls declared in [Messaging.h](../src/ios/StreakSaverHost/Messaging.h). Android uses a [JNI bridge](../src/android/bridge.c) and a shared library for each supported processor. [Swift](../src/ios/StreakSaverHost/NativeSender.swift) calls a statically linked library. All of this runs on the phone.

| Call | Inputs and result |
| --- | --- |
| `streak_open` | Takes the session cookies and returns a handle with its own runtime, inbox cache and attempted conversations. |
| `streak_counts` | Accepts saved account IDs and returns matching streak data as JSON. |
| `streak_directory` | Returns account information, resolved friends, missing profiles and skipped counts as JSON. The operation has a 55-second limit. |
| `streak_profile` | Resolves one username to a TikTok ID and available profile details. Manual lookup can also use the signed-in inbox. The time limit is 14 seconds. |
| `streak_prepare` | Takes a username or group name, optional linked ID, group flag, local midnight, mode and saved chat reference. Mode 0 requires a strict check. Mode 1 only reads. Mode 2 allows private sends with incomplete history. Mode 3 verifies a private chat for restoration only, without requesting history. The time limit is 50 seconds. For verified private chats, the optional 14th field is the time of a recognized restore in Unix seconds. |
| `streak_send` | Consumes the prepared conversation once. Returns `ok` after readback. Mode 3 cannot authorize a send. The time limit is 36 seconds. |
| `streak_restore` | Consumes the prepared conversation and checks recovery for the peer and exact loss time within 36 seconds. |
| `streak_close` | Releases the handle and its session data. |

A successful preparation returns eleven fields separated by vertical bars. Their order is `ok | peer ID | username | mine | theirs | last | days | active before | end | restore until | remaining`. Timestamps use Unix seconds. For the day count, `-1` indicates unavailable streak data and `0` indicates no matching qualifying record. An unknown restore count is encoded as `-1`. Failures return a status string instead of the eleven fields.

Calls on a handle are serialized. The returned string belongs to the handle and must be copied before the next call. A read-only preparation never stores a writable conversation. Another preparation, count refresh or directory lookup clears any previous preparation. A write consumes it even on failure, so a second write always needs another preparation.
