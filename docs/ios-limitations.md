# Scheduling on iPhone

Sign in to TikTok in Streak Saver, review **Friends** and write your message under **Settings → Message**. Then open **Shortcuts → Automation** on your iPhone.

1. Create a **Time of Day** automation, choose a time and set it to repeat daily.
2. Select **Run Immediately** and choose the **Maintain TikTok Streaks** action. Save the automation.

**Maintain TikTok Streaks** runs in the background. Remove any separate **Open App** action if you want to keep Streak Saver closed. After restarting your iPhone, unlock it once so the app can read its saved session. Shortcuts may ask for permission the first time.

The Live Activity shows counts on the Lock Screen and on supported devices’ Dynamic Island. The Shortcut still runs if Live Activities are off. Streak Saver asks iOS to keep the result on the Lock Screen for two minutes. The Home Screen widget’s **Send now** button still opens the app.

If you don’t see progress, open **Settings → Daily automation** in Streak Saver. **Last Shortcut** shows when the action started and what happened, including runs that skipped every chat. If no result was recorded, check **Home → Last run** before trying again. iOS can interrupt long runs.

When signing the IPA, keep the widget extension and sign it together with the app. If the status says the extension is missing, reinstall with extensions included. If the action never started, check that the automation uses **Maintain TikTok Streaks** from your current installation.

After setup, tap **Last run** on Home and compare your results with your TikTok inbox. If a send is unconfirmed, check the conversation before you retry. If the session expires, sign in again. Auto-restore is on by default. A daily run can spend a limited restore for an eligible friend. Use Settings to turn it off or Friends to restore manually.

Workflow IPAs require signing. Check that the app still opens after signing or renewing it and that **Maintain TikTok Streaks** appears in Shortcuts. Shared widget data also depends on the App Group entitlement.

[Getting started](../README.md#-getting-started) · [Build and signing](../src/ios/README.md)
