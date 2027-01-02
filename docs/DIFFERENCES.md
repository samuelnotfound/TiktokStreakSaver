# What's different from upstream?

This project is a fork of [Jon2G/TiktokStreakSaver](https://github.com/Jon2G/TiktokStreakSaver), but it has evolved beyond a conventional fork.

Rather than continuing with the original implementation, this version takes a different architectural approach: Kotlin for Android, SwiftUI for iOS, and a shared Rust messaging engine.

The goal is to keep the original purpose of Streak Saver while changing how the application communicates with TikTok, manages conversations, verifies messages, and handles platform-specific functionality.

This document explains the differences between the upstream project and this fork, including engineering decisions that aren't immediately visible in the interface.

> **Terminology:** "Upstream" refers to [Jon2G/TiktokStreakSaver](https://github.com/Jon2G/TiktokStreakSaver). "This fork" refers to [samuelnotfound/TiktokStreakSaver](https://github.com/samuelnotfound/TiktokStreakSaver).

## At a glance

| Area | Upstream | This fork |
|---|---|---|
| Android application | .NET MAUI | Native Kotlin |
| iOS application | .NET MAUI-based experimental port | Native SwiftUI |
| Android runtime | .NET / Mono runtime | Android ART |
| Messaging engine | WebView + injected JavaScript | Rust by default, optional WebView submission on Android |
| TikTok communication | TikTok website interface | TikTok's unofficial APIs |
| Authentication | Embedded WebView | Embedded WebView |
| Native integration | C# with Android bindings | Kotlin JNI + Rust |
| iOS native integration | MAUI and WebKit | SwiftUI + Rust C interface |
| Conversation discovery | WebView inbox navigation | Inbox API and pagination |
| Recipient identity | Username-based UI navigation | Numeric TikTok account IDs |
| Streak information | Website automation | TikTok streak records |
| Message history | WebView conversation interface | Direct message history requests |
| Send verification | Webpage state and failure indicators | Server receipt + message readback |
| Duplicate protection | Automation and run-level controls | Conversation validation and send-attempt tracking |
| Streak restoration | No equivalent direct API workflow | Direct streak restore workflow |
| Android scheduling | AlarmManager | AlarmManager + JobScheduler fallback |
| Network recovery | Network change monitor + scheduled retries | Network-constrained JobScheduler fallback |
| Background execution | Foreground service | Foreground service |
| Local application data | MAUI preferences and app storage | Native Android/iOS storage |
| Release optimization | .NET Android build pipeline | R8 + resource shrinking |
| Native messaging dependencies | No shared Rust messaging engine | Shared Rust library |

---

## 1. Application architecture

The biggest difference is how each application is built.

### Upstream

The original project uses .NET MAUI to provide its application interface across platforms.

Its Android implementation is primarily written in C# and uses MAUI controls, Android bindings, and an embedded Android WebView.

The messaging automation is implemented through JavaScript injected into the WebView.

    .NET MAUI
        |
        +-- C# application logic
        |
        +-- Android platform bindings
        |
        +-- Android WebView
                 |
                 +-- Injected JavaScript
                          |
                          +-- TikTok website

### This fork

This fork separates the application into native platform interfaces and a shared messaging engine.

    Android                         iOS
       |                             |
    Kotlin                         SwiftUI
       |                             |
       +------------+----------------+
                    |
               Native bridge
                    |
                Rust engine
                    |
               HTTP requests
                    |
                TikTok APIs

Android uses Kotlin, while iOS uses SwiftUI. Both platforms communicate with the same Rust implementation for the underlying messaging operations.

This avoids maintaining two separate implementations of the same TikTok messaging protocol.

**Why this matters:** Platform interfaces can evolve independently without duplicating the messaging protocol, account matching, conversation validation, and send-confirmation logic.

## 2. Authentication is still browser-based

One important clarification: this fork does not eliminate WebView entirely.

Both projects use an embedded browser for TikTok authentication.

The difference is what happens after login.

**Upstream:**

1. The user signs in through the WebView.
2. The application retains the authenticated browser session.
3. Background automation opens TikTok's messaging website.
4. JavaScript interacts with the webpage to locate conversations and send messages.

**This fork:**

1. The user signs in through an embedded browser.
2. The application obtains the applicable TikTok session cookies.
3. The native application passes the session to the Rust messaging engine.
4. Rust makes authenticated HTTPS requests directly to TikTok's services.

Android also offers WebView submission in **Settings → Send mode**. Both modes use Rust for recipient checks, history and message confirmation. The comparison below describes the default Direct API mode.

## 3. Messaging implementation

This is one of the most significant architectural changes.

### Upstream: WebView automation

The original implementation relies on TikTok's website interface.

Its JavaScript automation:

- Opens the messaging page.
- Locates friends and conversations.
- Navigates directly to a username's profile when needed.
- Opens the corresponding chat.
- Finds the message composer.
- Enters the configured message.
- Clicks the send button or uses Enter.
- Checks the resulting webpage state for sending errors.

The automation depends on the website's DOM structure, selectors, page navigation, and JavaScript behavior.

Relevant implementation:

- [tiktok_automation.js](https://github.com/Jon2G/TiktokStreakSaver/blob/main/src/TiktokStreakSaver/Resources/Raw/tiktok_automation.js)
- [StreakService.cs](https://github.com/Jon2G/TiktokStreakSaver/blob/main/src/TiktokStreakSaver/Platforms/Android/Services/StreakService.cs)

### This fork: Direct API messaging

The fork uses a Rust HTTP client to communicate with TikTok's messaging service.

Instead of navigating webpages to operate the messaging interface, the engine communicates with the messaging endpoints directly.

The implementation uses:

- **reqwest** for HTTP requests.
- **prost** for Protocol Buffers.
- **serde_json** for JSON processing.
- **ring** for cryptographic operations.
- **tokio** for asynchronous operations.
- **uuid** for unique outgoing message identifiers.

The messaging implementation communicates with TikTok's messaging service at **im-api-sg.tiktok.com**.

Streak information and restoration use **api-va.tiktokv.com**.

Relevant implementation:

- [Rust messaging engine](https://github.com/samuelnotfound/TiktokStreakSaver/tree/main/src/streak-dm/src)
- [Inbox implementation](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/src/streak-dm/src/inbox.rs)
- [Protocol definitions](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/src/streak-dm/src/proto.rs)

**Trade-off:** Direct API communication avoids much of the fragility of webpage automation, but the endpoints and protocols are unofficial. Changes made by TikTok can break this implementation without notice. Neither approach is an officially supported TikTok integration.

## 4. Conversation discovery and account identification

The fork introduces a more structured approach to identifying recipients.

### Upstream

The WebView automation locates conversations using TikTok's visible messaging interface and usernames.

This means the automation needs to navigate the inbox and find the appropriate chat before interacting with it.

### This fork

The fork distinguishes between a username and a TikTok account's numeric ID.

A username can change. The underlying account ID provides a more stable way to identify the person.

The application uses:

- Numeric TikTok account IDs.
- Conversation IDs.
- Conversation short IDs.
- Conversation types.
- Participant membership checks.

The inbox implementation also handles paginated conversation results instead of assuming the first response contains every conversation.

For previously verified private chats, the application can retain a locally signed conversation reference. This reference is tied to the current login and recipient, and the engine validates fresh conversation history before using it.

**Why this matters:** Renaming a TikTok account does not automatically turn it into a different recipient. The engine can also reject conversations that do not match the saved account.

Relevant implementation:

- [direct.rs](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/src/streak-dm/src/direct.rs)
- [inbox.rs](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/src/streak-dm/src/inbox.rs)
- [directory.rs](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/src/streak-dm/src/directory.rs)

## 5. Streak tracking and friend importing

The fork introduces a distinction between streak information and messaging activity.

These are not necessarily the same source of information.

TikTok's streak records provide information such as:

- Current streak day count.
- Whether the streak is active or fading.
- Streak expiration time.
- Restore deadline.
- Remaining restore count.

The messaging service provides information about conversations and messages.

The fork uses these separately to determine whether a friend needs a message.

It can also import eligible streaks directly from TikTok instead of requiring every recipient to be entered manually.

The application uses permanent account IDs when merging imported records with saved friends, helping preserve custom names and enabled/disabled settings when usernames change.

Relevant implementation:

- [activity.rs](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/src/streak-dm/src/activity.rs)
- [directory.rs](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/src/streak-dm/src/directory.rs)
- [How it works](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/docs/how-it-works.md)

## 6. Message history and daily activity checks

The fork does not simply assume that an inactive-looking flame means a message needs to be sent.

It checks the actual conversation history.

For private chats, the engine examines messages around the phone's local midnight to determine whether either participant has already sent something today.

It can request additional history pages when a conversation is busy. It also distinguishes between complete and incomplete history.

This is important because a partial message history cannot always prove that no outgoing message was sent earlier.

For groups, the application requires sufficient conversation evidence before deciding that the group needs a message.

**Why this matters:** It helps avoid unnecessary messages and reduces the chance of sending duplicates when the available history is incomplete.

Read-only activity checks are also separated from operations that can send a message or restore a streak.

## 7. Message sending and confirmation

The fork uses a stricter confirmation process for outgoing messages.

### Upstream

The original automation interacts with the webpage and evaluates the resulting page state, including composer behavior and failure indicators.

### This fork

The Rust engine generates a UUID for an outgoing message and includes it in the API request.

It then checks the response for a valid server message ID and other receipt fields.

After receiving a valid receipt, the engine requests recent messages from the same conversation and checks for the exact message.

Confirmation requires matching details including:

- Server message ID.
- Conversation ID.
- Conversation short ID.
- Conversation type.
- Sender.
- Message type.
- Message text.

A successful HTTP request alone is not treated as sufficient proof that the message appeared in the conversation.

The interface distinguishes a confirmed message from an accepted request that could not be verified afterward.

**Important:** An unconfirmed message is not automatically treated as a safe failure to resend. The user is asked to check TikTok first.

This is deliberate: repeating a message after an uncertain network result could create duplicates.

Relevant implementation:

- [inbox.rs — sending and confirmation](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/src/streak-dm/src/inbox.rs)
- [Engine.kt](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/src/android/kotlin/Engine.kt)

## 8. Retry behavior and duplicate protection

Both projects have retry mechanisms, but the fork distinguishes different failure outcomes.

The fork can retry eligible failures when a message was not submitted or TikTok explicitly rejected the request.

It does not automatically retry an unconfirmed send because the message might already have reached TikTok.

Other protections include:

- Serializing sync operations.
- Preventing duplicate selections of the same conversation during a messaging session.
- Validating the current account and conversation before sending.
- Tracking pending sends and restore attempts locally.
- Restricting retries to eligible failures from the current day.

On Android, the fork schedules an hourly retry when appropriate, with a maximum of three automatic retries per day.

The **Retry failed** action is also limited to eligible failures rather than simply repeating every recipient from the previous run.

## 9. Streak restoration

The fork adds a direct streak restoration workflow.

It does not blindly send a restore request whenever a streak disappears.

Before attempting restoration, it checks:

1. The conversation is a verified private chat.
2. The saved recipient matches the conversation.
3. The streak record matches the expected conversation.
4. The streak has actually expired.
5. The restore deadline has not passed.
6. TikTok reports that a restore is still available.

It then refreshes the streak information before submitting the request.

After the request, it checks TikTok's streak records again to determine whether the streak became active.

Groups are excluded from restoration.

Auto-restore is enabled by default, so users should understand that restoring a streak can consume one of their limited TikTok restores.

Relevant implementation:

- [restore.rs](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/src/streak-dm/src/restore.rs)
- [How streak restoration works](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/docs/how-it-works.md#restoring-a-streak)

## 10. Android background scheduling

Both applications use Android's native scheduling and background execution facilities, but their implementations differ.

| Capability | Upstream | This fork |
|---|---|---|
| Main scheduling | AlarmManager | AlarmManager |
| Exact alarm | Supported | Supported |
| Exact-alarm fallback | Inexact AlarmManager alarm | JobScheduler with network requirement |
| Network recovery | ConnectivityManager callback | Network-constrained scheduled jobs |
| Boot recovery | BootReceiver | AlarmReceiver |
| Timezone changes | No equivalent dedicated re-arm handler | Re-arms scheduling |
| System time changes | No equivalent dedicated re-arm handler | Re-arms scheduling |
| App replacement | No equivalent dedicated re-arm handler | Re-arms scheduling |
| Low-battery handling | Runtime battery receiver | JobScheduler |
| Foreground execution | Foreground service | Foreground service |
| Wake lock timeout | 30 minutes | 10 minutes |
| Service restart mode | Sticky for send runs | Not sticky |

### What the upstream implementation does differently

The upstream scheduler attempts to use **AlarmManager.setAlarmClock()** first, followed by exact alarms and then inexact alarms.

Its Android foreground service:

- Requests a partial wake lock for up to 30 minutes.
- Requests sticky service behavior for normal send runs.
- Has a network restoration monitor.
- Requests battery-optimization exemption.
- Re-schedules after a device reboot.

Its network monitor listens for a usable Wi-Fi or cellular connection and can trigger a recovery run when the previous scheduled run failed.

One limitation is that the network callback exists only while the application process is alive.

### What this fork does differently

The fork uses **JobScheduler** when exact alarms are unavailable or cannot be scheduled.

The fallback job requests a network connection, allowing Android to defer the job until connectivity is available.

It also re-arms its schedule following:

- Device boot.
- System clock changes.
- Timezone changes.
- Application replacement or update.

Low-battery work is also queued through **JobScheduler**, rather than relying on starting a foreground service directly from a background broadcast.

### A difference worth acknowledging

The upstream implementation currently has some stronger process-recovery measures.

It uses a 30-minute partial wake lock, requests sticky service behavior for sending, and has an explicit network restoration listener and battery-optimization exemption request.

This fork uses a 10-minute partial wake lock and **START_NOT_STICKY**. It has useful scheduling fallbacks, but it does not implement the same service restart and network callback strategy.

These are genuine areas where the fork can still improve. A newer messaging engine does not automatically mean better background execution.

Relevant implementations:

- [Upstream scheduler](https://github.com/Jon2G/TiktokStreakSaver/blob/main/src/TiktokStreakSaver/Platforms/Android/StreakScheduler.cs)
- [Upstream foreground service](https://github.com/Jon2G/TiktokStreakSaver/blob/main/src/TiktokStreakSaver/Platforms/Android/Services/StreakService.cs)
- [Upstream network monitor](https://github.com/Jon2G/TiktokStreakSaver/blob/main/src/TiktokStreakSaver/Platforms/Android/Services/NetworkChangeMonitor.cs)
- [Fork scheduler](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/src/android/kotlin/Schedule.kt)
- [Fork background implementation](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/src/android/kotlin/Background.kt)

## 11. iOS implementation

The two projects also take different approaches on iOS.

**Upstream:**

The iOS implementation is an experimental MAUI-based port with WebKit automation and Shortcuts integration.

Its documented limitations include the inability to reliably run WebView automation in the background or while the device is locked.

**This fork:**

The iOS application uses SwiftUI for its interface and communicates with the shared Rust engine through a native C interface.

This means the messaging implementation is shared between Android and iOS instead of maintaining separate API clients.

The iOS app also includes native storage, Shortcuts integration, and widget support.

However, this does not remove Apple's background-execution restrictions. Shortcuts and iOS scheduling behavior still depend on what the operating system permits.

Relevant implementation:

- [iOS application](https://github.com/samuelnotfound/TiktokStreakSaver/tree/main/src/ios)
- [Native Rust bridge](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/src/ios/StreakSaverHost/NativeSender.swift)
- [Upstream iOS limitations](https://github.com/Jon2G/TiktokStreakSaver/blob/main/docs/ios-limitations.md)

## 12. APK size and release optimization

The difference in APK size is another result of the architectural changes.

Published release artifacts at the time of this comparison:

| Project | Release | APK size |
|---|---|---:|
| Upstream | v2.4.1-canary.4 | 28.91 MB |
| This fork | Android build 11 | 5.41 MB |

The fork's published APK is approximately **5.3 times smaller**.

The main reason is the runtime architecture.

The upstream application packages the .NET / Mono runtime and MAUI-related components alongside its application code.

The fork uses Kotlin, which runs on Android's existing ART runtime, and packages its Rust libraries for the supported native architectures.

The fork also enables code minification and resource shrinking through its Gradle release configuration.

    buildTypes {
        release {
            minifyEnabled true
            shrinkResources true
            proguardFiles getDefaultProguardFile(
                'proguard-android-optimize.txt'
            ), 'keep.pro'
        }
    }

The size comparison is based on two different published releases, not a controlled build using identical versions and settings. It should be understood as a real-world release snapshot rather than an isolated benchmark.

Relevant implementation:

- [Upstream MAUI project](https://github.com/Jon2G/TiktokStreakSaver/blob/main/src/TiktokStreakSaver/TiktokStreakSaver.csproj)
- [Fork Android build configuration](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/src/android/build.gradle)
- [Fork Android build script](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/scripts/build-android.py)

## 13. Build systems

The projects use different build pipelines as a consequence of their architectures.

| Area | Upstream | This fork |
|---|---|---|
| Primary build system | .NET CLI / MSBuild | Gradle |
| Android language | C# | Kotlin |
| Android SDK integration | .NET MAUI Android workload | Android Gradle Plugin |
| Native messaging | Managed application + WebView | Rust |
| Native compilation | .NET Android toolchain | Android NDK |
| Android release CI | Windows runner | Ubuntu runner |
| Code optimization | .NET Android linker/toolchain | R8 |
| Resource shrinking | Build-dependent | Enabled in release |
| Signing | Android keystore | Android keystore |

The fork's Android build compiles the Rust messaging library for **arm64-v8a** and **x86_64**, builds the Kotlin application, packages the native libraries, and signs the resulting APK.

This also allows the Rust messaging engine to be tested independently of the Android interface.

Relevant implementation:

- [Upstream Android release workflow](https://github.com/Jon2G/TiktokStreakSaver/blob/main/.github/workflows/android-release.yml)
- [Fork Android release workflow](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/.github/workflows/android-release.yml)
- [Fork native build script](https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/scripts/build-messaging.py)

## 14. Data storage and privacy

This fork does not use a developer-operated backend to process messages.

Its application data is stored locally, including:

- TikTok session information.
- Account and conversation identifiers.
- Saved friends and groups.
- Profile pictures and related metadata.
- Streak status and activity timestamps.
- Scheduling settings.
- Pending sends and restore attempts.
- Run results.

Authenticated requests are made directly from the device to TikTok.

The fork's privacy policy documents the information stored locally and the TikTok services the application communicates with.

The upstream project also describes itself as a local application without developer-operated messaging servers.

Neither project should be considered an official TikTok application or an officially supported integration.

See [PRIVACY.md](../PRIVACY.md) for the complete policy.

## 15. Installation differences

This fork uses a separate application ID:

**com.samuelnotfound.tiktokstreaksaver**

The upstream application uses:

**com.jon2g.tiktokstreaksaver**

This allows both applications to be installed on the same Android device.

However, Android keeps their private application data separate. Installing this fork does not automatically transfer the upstream application's login session, friend list, or settings.

Users need to sign in and configure the fork separately.

**Do not leave automatic scheduling enabled in both applications for the same recipients**, or both may send messages.

---

## In summary

The upstream project and this fork share the same general objective, but they approach the problem differently.

The upstream project builds around .NET MAUI and webpage automation. Its Android background service has several useful recovery mechanisms and a more generous wake-lock configuration.

This fork replaces the messaging implementation with a shared Rust HTTP client, uses native platform interfaces, introduces account-aware conversation matching, checks actual message history, verifies outgoing messages through TikTok's response and subsequent readback, and implements streak restoration.

The smaller APK is a consequence of that architectural change, not simply the removal of features.

There are also areas where the fork can improve, particularly Android process recovery, background execution, and network-triggered retries.

The intention is not to claim that every part of this fork is better than upstream. It is to document the engineering differences, the trade-offs, and the direction of this implementation.

---

**Disclaimer:** This project is unofficial and is not affiliated with or endorsed by TikTok. It uses undocumented TikTok services that may change or become unavailable. Automated messaging and restoration may affect your account or consume limited restoration opportunities. Use responsibly.
