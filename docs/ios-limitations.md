# Scheduling on iPhone

Streak Saver for iOS 17 and later uses Apple Shortcuts for scheduling. Both actions open the SwiftUI app to run the shared Rust sender. The in-app browser is used for TikTok sign-in and profile refresh.

- **Maintain TikTok Streaks** checks enabled friends and sends any messages still due today.
- **Check Streak Replies** checks for missed replies and restore deadlines. It can send a message to a quiet enabled group. It does not send a second message to a friend.

Choose times when you expect the phone to be unlocked. iOS may prevent an automation from opening the app on a locked device, or suspend a run if the app leaves the foreground. The widget also opens the app. A scheduled trigger alone does not confirm a send.

After setup, tap **Last run** on Home and compare your results with your TikTok inbox. If a send is unconfirmed, check the conversation before you retry. If the session expires, sign in again. Auto-restore is on by default. A daily run can spend a limited restore for an eligible friend. Use Settings to turn it off or Friends to restore manually.

Workflow IPAs require signing. Check that the app still opens after signing or renewing it and that both Shortcuts actions are available. Shared widget data also depends on the App Group entitlement.

[Setup and schedule](../README.md#get-started) · [Build and signing](../src/ios/README.md)
