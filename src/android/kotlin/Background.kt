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
        scheduleLowBattery(context)
    }
}

private fun scheduleLowBattery(context: Context) {
    if (Preview.enabled) return
    val day = midnight()
    val store = Store(context)
    val p = store.prefs
    if (store.lowBatteryTargets(day).isEmpty() || Schedule.active != null || p.savedWork() != null) {
        p.edit().remove("low_job_failed").apply()
        return
    }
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
    val ok = runCatching {
        val jobs = context.getSystemService(JobScheduler::class.java)
        jobs.getPendingJob(LOW_JOB)?.extras?.getLong("day") == day ||
            jobs.schedule(job) == JobScheduler.RESULT_SUCCESS
    }.getOrDefault(false)
    p.edit().putLong("low_job_failed", if (ok) 0L else day).apply()
}

internal const val LOW_JOB = 203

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
    val issues = Store(ctx).prefs.schedulingIssues() + runIssues(restricted, optimized, saver, exact, notifications)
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

private fun MainActivity.review(issue: RunIssue) {
    when (issue) {
        RunIssue.REGISTRATION, RunIssue.RECOVERY -> {
            Schedule.arm(this)
            draw()
        }
        RunIssue.LOW_POWER -> {
            scheduleLowBattery(this)
            draw()
        }
        RunIssue.OPTIMIZED -> {
            val power = getSystemService(PowerManager::class.java)
            val action = if (power.isIgnoringBatteryOptimizations(packageName))
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            else Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
            openSystem(action, true)
        }
        RunIssue.SAVER -> openSystem(Settings.ACTION_BATTERY_SAVER_SETTINGS)
        RunIssue.ALARMS -> if (Build.VERSION.SDK_INT >= 31) {
            openSystem(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, true)
        } else openSystem(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
        RunIssue.ALERTS -> if (Build.VERSION.SDK_INT >= 26) {
            openSystem(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        } else openSystem(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
        RunIssue.RESTRICTED -> openSystem(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
    }
}

fun MainActivity.backgroundNotice() {
    if (Preview.enabled || !p.flag("is_scheduled")) return
    val issues = BackgroundStatus(this).issues
    if (issues.isEmpty()) return
    body.card(vertical = 12) {
        val title = if (issues.any { it != RunIssue.ALERTS }) "Scheduled sends may be delayed"
            else "Run alerts are off"
        put(box(true).apply {
            put(symbol(R.drawable.ic_warning, warning, 21))
            put(label(title, 16, fg, true), 1f, 9)
        })
        for (issue in issues) {
            put(box(true).apply {
                minimumHeight = dp(52)
                pad(0, 7)
                put(box().apply {
                    line(issue.label, 15, fg, true)
                    line(issue.advice, 13, muted, gap = 2)
                }, 1f)
                put(symbol(R.drawable.ic_chevron, muted, 16), gap = 8)
                press { review(issue) }
            }, gap = 4)
        }
    }
}

fun MainActivity.backgroundSettings() {
    val state = BackgroundStatus(this)
    body.section("Background activity")
    body.form {
        fun setting(issue: RunIssue, title: String, value: String, icon: Int) {
            action(title, value, icon = icon) { review(issue) }
            if (issue in state.issues) {
                put(box(true).apply {
                    setPadding(0, 0, 0, dp(10))
                    put(symbol(R.drawable.ic_warning, warning, 17))
                    put(label(issue.advice, 13, muted), 1f, 12)
                })
            }
        }
        fun status(title: String, value: String, icon: Int) {
            put(box(true).apply {
                minimumHeight = dp(52)
                put(symbol(icon, accent, 22))
                put(label(title, 16, fg), 1f, 13)
                put(label(value, 14, muted), gap = 8)
            })
        }
        val route = if (p.autoEnabled()) p.route(SEND)?.label ?: "Pending" else "Off"
        status("Scheduling", route, R.drawable.ic_timer)
        val next = p.nextRegisteredRun()
        if (next != null) status("Next run", stamp(next), R.drawable.ic_clock)
        status("Recovery", p.recoveryLabel(Schedule.active != null), R.drawable.ic_refresh)
        for (issue in p.schedulingIssues())
            action(issue.label, "Retry", icon = R.drawable.ic_warning) { review(issue) }
        setting(RunIssue.SAVER, "Battery Saver", if (state.saver) "On" else "Off", R.drawable.ic_leaf)
        setting(RunIssue.OPTIMIZED, "Battery optimization", if (state.optimized) "Optimized" else "Unrestricted", R.drawable.ic_battery)
        if (Build.VERSION.SDK_INT >= 28)
            setting(RunIssue.RESTRICTED, "Background use", if (state.restricted) "Restricted" else "Allowed", R.drawable.ic_layers)
        setting(RunIssue.ALARMS, "Exact alarms", if (state.exact) "Allowed" else "Off", R.drawable.ic_timer)
        setting(RunIssue.ALERTS, "Notifications", if (state.notifications) "On" else "Off", R.drawable.ic_bell)
    }
}
