# Scheduling on iPhone

Sign in to TikTok in Streak Saver, review **Friends** and write your message on **Home**. Then open **Shortcuts → Automation** on your iPhone.

1. Create a **Time of Day** automation, choose a time and set it to repeat daily.
2. Select **Run Immediately** and choose the **Maintain TikTok Streaks** action. Save the automation.
3. For evening reminders, create a second daily automation at a later time. Choose **Check Streak Replies**. This action checks for missing replies and restore deadlines.

The evening check can also send to groups that were quiet all day. For reminders only, turn off **Settings → Message quiet groups** in Streak Saver. The evening check never sends a second private message.

Choose times when you expect the phone to be unlocked. iOS may prevent an automation from opening the app on a locked device, or suspend a run if the app leaves the foreground. The widget also opens the app. A scheduled trigger alone does not confirm a send.

After setup, tap **Last run** on Home and compare your results with your TikTok inbox. If a send is unconfirmed, check the conversation before you retry. If the session expires, sign in again. Auto-restore is on by default. A daily run can spend a limited restore for an eligible friend. Use Settings to turn it off or Friends to restore manually.

Workflow IPAs require signing. Check that the app still opens after signing or renewing it and that both Shortcuts actions are available. Shared widget data also depends on the App Group entitlement.

[Setup and schedule](../README.md#get-started) · [Build and signing](../src/ios/README.md)
