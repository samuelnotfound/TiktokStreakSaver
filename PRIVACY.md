# Privacy Policy — Streak Saver

**Effective date:** January 2, 2027

Streak Saver is an unofficial, open-source app for Android and iOS. It has no developer-operated servers, analytics, advertising or third-party tracking SDKs.

## On your device

Streak Saver stores your TikTok session cookies, account details, chat names, usernames, account and conversation IDs, profile pictures or their URLs, streak status, reply timestamps, schedules, messages and run results in private app storage. It remembers removed friends to keep them out of automatic imports. It also records pending sends and restore attempts to prevent repeats. On iOS the app and widget share data through an App Group when available.

## Network connections

- You sign in to TikTok in an embedded browser. TikTok handles your login. Streak Saver uses the session cookies after login.
- If you choose WebView on Android, the app opens TikTok’s messages website in its signed-in browser. A local script checks the chat header and enters your message. Opening chats while finding a recipient can mark them as read.
- The app sends session cookies directly to TikTok’s unofficial messaging service at `im-api-sg.tiktok.com` to identify conversations, read recent activity, send your message and check the result. TikTok receives the recipient and message text. The app also looks up public usernames and profile photos from TikTok without adding login cookies to those requests.
- Both platforms send the `sessionid` cookie over HTTPS to TikTok’s unofficial mobile API at `api-va.tiktokv.com` to read streak counts, deadlines and remaining restores. Eligibility requests include user and conversation IDs. Restore requests include the other person’s user ID. Manual or automatic restores can spend a limited TikTok restore. Auto-restore is on by default on both platforms. Groups are excluded.
- Links to GitHub open the project or its documentation. The app does not send TikTok cookies or chat data to GitHub.

## Your choices

On iPhone, the Maintain TikTok Streaks Shortcut can run while the phone is locked. If Live Activities are enabled, the Lock Screen and Dynamic Island can show the run status and chat counts. The Live Activity omits names and message text.

Automatic import enables newly discovered active and fading private streaks. You can disable or remove people in Friends. Scheduled runs can send messages to enabled friends and groups, including groups you enabled before upgrading. The app uses timestamps from recent chat checks to show who wrote yesterday when there is enough history. Failure notifications may show chat names and results on your lock screen.

Signing out clears the login session, account profile and saved photo thumbnails. Removing a friend deletes their saved thumbnail. Your friend list, message settings and run history remain on the device. Clear app storage or delete the app to remove its local data. A copy shared with a widget or an earlier export may need separate removal. Actions already taken on TikTok remain subject to TikTok’s policies.

Streak Saver is independent of TikTok. Follow the age requirements and privacy terms applicable to your account. The in-app policy ships with the build. For questions, open an issue on the project without including credentials or private chats.
