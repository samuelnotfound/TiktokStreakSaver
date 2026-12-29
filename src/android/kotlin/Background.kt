package com.samuelnotfound.tiktokstreaksaver

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.*
import android.net.Uri
import android.os.*
import android.provider.Settings

// Android's low-battery warning is delivered to runtime receivers while the process is alive.
class StreakApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Preview.enabled) return
        initializePhotoFiles(noBackupFilesDir)
        val filter = IntentFilter(Intent.ACTION_BATTERY_LOW)
        if (Build.VERSION.SDK_INT >= 33)
            registerReceiver(LowBatteryReceiver(), filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(LowBatteryReceiver(), filter)
    }
}

private class LowBatteryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BATTERY_LOW || Preview.enabled) return
        val day = midnight()
        if (Store(context).lowBatteryTargets(day).isEmpty()) return
        // Background starts of foreground services can be blocked. Queue network work instead.
        val job =
            JobInfo.Builder(LOW_JOB, ComponentName(context, DelayedRun::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setExtras(
                    PersistableBundle().apply {
                        putString("mode", LOW_BATTERY)
                        putLong("day", day)
                    }
                )
                .build()
        context.getSystemService(JobScheduler::class.java).schedule(job)
    }
}

internal const val LOW_JOB = 203
internal const val BACKGROUND_SECTION = "background_activity"

class BackgroundStatus(ctx: Context) {
    private val power = ctx.getSystemService(PowerManager::class.java)
    val saver = power.isPowerSaveMode
    val optimized = !power.isIgnoringBatteryOptimizations(ctx.packageName)
    val restricted =
        Build.VERSION.SDK_INT >= 28 &&
            ctx.getSystemService(ActivityManager::class.java).isBackgroundRestricted
    val exact =
        Build.VERSION.SDK_INT < 31 ||
            ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    val notifications =
        ctx.getSystemService(NotificationManager::class.java).run {
            areNotificationsEnabled() &&
                (Build.VERSION.SDK_INT < 26 ||
                    getNotificationChannel(Schedule.CHANNEL)?.importance !=
                        NotificationManager.IMPORTANCE_NONE)
        }
    val needsReview
        get() = restricted || optimized || !exact || !notifications || saver
}

private fun MainActivity.openSystem(action: String, app: Boolean = false) {
    if (Preview.enabled) {
        tip("Offline preview")
        return
    }
    val pkg = Uri.fromParts("package", packageName, null)
    val screen = Intent(action)
    if (app) screen.data = pkg
    if (action == Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        screen.putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    runCatching { startActivity(screen) }
        .onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }
                .onFailure { tip("Open Android settings for Streak Saver") }
        }
}

fun MainActivity.backgroundSettings() {
    val state = BackgroundStatus(this)
    body.section("Background activity").tag = BACKGROUND_SECTION
    body.form {
        action("Battery Saver", if (state.saver) "On" else "Off", icon = R.drawable.ic_leaf) {
            openSystem(Settings.ACTION_BATTERY_SAVER_SETTINGS)
        }
        action(
            "Battery optimization",
            if (state.optimized) "Optimized" else "Unrestricted",
            icon = R.drawable.ic_battery,
        ) {
            openSystem(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
        if (Build.VERSION.SDK_INT >= 28)
            action(
                "Background use",
                if (state.restricted) "Restricted" else "Allowed",
                icon = R.drawable.ic_layers,
            ) {
                openSystem(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
            }
        action("Exact alarms", if (state.exact) "Allowed" else "Off", icon = R.drawable.ic_timer) {
            if (Build.VERSION.SDK_INT >= 31)
                openSystem(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, true)
            else openSystem(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
        }
        action(
            "Notifications",
            if (state.notifications) "On" else "Off",
            icon = R.drawable.ic_bell,
        ) {
            if (Build.VERSION.SDK_INT >= 26) openSystem(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            else openSystem(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
        }
    }
    if (state.restricted || state.saver || state.optimized || !state.exact)
        body.footer("Power restrictions or inexact alarms can delay scheduled runs.")
}
