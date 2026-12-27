using Android.App;
using Android.Content;
using TiktokStreakSaver;
using TiktokStreakSaver.Services;
using TiktokStreakSaver.Platforms.Android;

namespace TiktokStreakSaver.Platforms.Android.Receivers;

[Microsoft.Maui.Controls.Internals.Preserve(AllMembers = true)]
[BroadcastReceiver(Name = AppConstants.PackageName + ".Receivers.BootReceiver", Enabled = true, Exported = true)]
[IntentFilter(new[] { Intent.ActionBootCompleted, "android.intent.action.QUICKBOOT_POWERON", Intent.ActionMyPackageReplaced })]
public class BootReceiver : BroadcastReceiver
{
    public override void OnReceive(Context? context, Intent? intent)
    {
        if (context == null || intent == null) return;

        // Upgrades keep the existing send alarm. Add the evening check without
        // changing a fixed time, interval or retry that is already scheduled.
        if (intent.Action == Intent.ActionMyPackageReplaced)
        {
            StreakScheduler.UpdateEveningAlarm(context);
            return;
        }

        if (intent.Action == Intent.ActionBootCompleted || 
            intent.Action == "android.intent.action.QUICKBOOT_POWERON")
        {
            var settingsService = new SettingsService();
            
            // Only reschedule if it was previously scheduled
            if (settingsService.IsScheduled())
            {
                StreakScheduler.ScheduleNextRun(context);
            }
        }
    }
}



