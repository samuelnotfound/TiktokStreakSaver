package com.samuelnotfound.tiktokstreaksaver

import android.app.*
import android.app.job.*
import android.content.*
import android.os.*
import java.util.Calendar

fun SharedPreferences.dailyMinutes() =
    (number("fixed_time_hour", 9) * 60 + number("fixed_time_minute")).toInt().coerceIn(0, 1439)


fun atMinute(minutes: Int, next: Boolean = false): Long {
    val c = Calendar.getInstance()
    c.set(Calendar.HOUR_OF_DAY, minutes / 60)
    c.set(Calendar.MINUTE, minutes % 60)
    c.set(Calendar.SECOND, 0)
    c.set(Calendar.MILLISECOND, 0)
    if (next && c.timeInMillis / 1000 <= now()) c.add(Calendar.DATE, 1)
    return c.timeInMillis / 1000
}

object Schedule {
    const val CHANNEL = "streak_runs"
    // Keep the old request codes so upgrades can cancel pending alarms without
    // moving retry jobs into the retired slot.
    private val kinds = listOf(0 to SEND, 2 to RETRY)

    fun arm(ctx: Context, reset: Boolean = false) {
        if (Preview.enabled) return
        val p = Store(ctx).prefs
        val enabled = p.flag("is_scheduled") && !p.flag("auth_required")
        val alarm = ctx.getSystemService(AlarmManager::class.java)
        val jobs = ctx.getSystemService(JobScheduler::class.java)
        if (!enabled || !p.flag("send_on_battery_low", true)) jobs.cancel(LOW_JOB)
        val exact = Build.VERSION.SDK_INT < 31 || alarm.canScheduleExactAlarms()
        PendingIntent.getBroadcast(
            ctx, 1, Intent(ctx, AlarmReceiver::class.java).setAction("evening"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
        )?.let { old -> alarm.cancel(old); old.cancel() }
        jobs.cancel(201)
        if (p.contains("alarm_evening"))
            p.edit().remove("alarm_evening").apply()
        for ((index, key) in kinds) {
            val pi =
                PendingIntent.getBroadcast(
                    ctx,
                    index,
                    Intent(ctx, AlarmReceiver::class.java).setAction(key),
                    PendingIntent.FLAG_IMMUTABLE,
                )
            val jobId = 200 + index
            var whenAt = p.number("alarm_" + key)
            // An offline job can be overdue when connectivity returns. Keep it
            // through the same local day, even if Home re-arms the alarms first.
            if (!enabled || key == RETRY && (reset || whenAt < midnight())) whenAt = 0
            else if (key == SEND && (reset || whenAt <= 0)) {
                whenAt = if (p.flag("use_fixed_time")) atMinute(p.dailyMinutes(), true)
                         else p.nextInterval(now())
            }
            p.edit().putLong("alarm_" + key, whenAt).apply()
            alarm.cancel(pi)
            jobs.cancel(jobId)
            if (whenAt == 0L) continue
            if (exact)
                try {
                    alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenAt * 1000, pi)
                    continue
                } catch (_: SecurityException) {
                    /* Access changed during scheduling. */
                }
            jobs.schedule(
                JobInfo.Builder(jobId, ComponentName(ctx, DelayedRun::class.java))
                    .setMinimumLatency(maxOf(1, whenAt - now()) * 1000)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setExtras(PersistableBundle().apply { putString("mode", key) })
                    .build()
            )
        }
    }

    fun due(ctx: Context, key: String): Boolean {
        return !Preview.enabled && isRunAlarm(key) && Store(ctx).prefs.claimAlarm(key, now())
    }

    fun finish(ctx: Context, key: String, run: Run) {
        val p = Store(ctx).prefs
        val e = p.edit()
        if (key == SEND)
            e.putLong("last_daily", now()).remove("alarm_" + SEND).remove("alarm_" + RETRY)
        var retryAt: Long? = null
        if (run.retry && p.flag("is_scheduled")) {
            val count = if (p.number("retry_day") == midnight()) p.number("retry_count") else 0
            if (count < 3 && Calendar.getInstance().get(Calendar.HOUR_OF_DAY) < 23) {
                retryAt = now() + 3600
                e.putLong("retry_day", midnight())
                    .putLong("retry_count", count + 1)
                    .putLong("alarm_" + RETRY, retryAt)
            }
        }
        e.apply()
        arm(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (run.alert == null) {
            nm.cancel(2)
        } else if (nm.areNotificationsEnabled()) {
            val retryScheduled = retryAt != null && p.number("alarm_" + RETRY) == retryAt
            val text = if (retryScheduled) run.alert + "\nRetrying in 1 hour." else run.alert
            nm.notify(2, notice(ctx, text, false))
        }
    }

    @Suppress("DEPRECATION")
    fun notice(ctx: Context, text: String, ongoing: Boolean): Notification {
        val builder =
            if (Build.VERSION.SDK_INT >= 26) {
                val channel = if (ongoing) "run_progress" else CHANNEL
                ctx.getSystemService(NotificationManager::class.java)
                    .createNotificationChannel(
                        NotificationChannel(
                            channel,
                            if (ongoing) "Run progress" else "Streak checks",
                            if (ongoing) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_DEFAULT,
                        )
                    )
                Notification.Builder(ctx, channel)
            } else Notification.Builder(ctx)
        if (ongoing) {
            builder.setOnlyAlertOnce(true)
            if (Build.VERSION.SDK_INT < 26) builder.setPriority(Notification.PRIORITY_LOW)
        }
        return builder
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Streak Saver")
            .setContentText(text.lineSequence().first())
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(
                PendingIntent.getActivity(
                    ctx,
                    0,
                    Intent(ctx, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE,
                )
            )
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .build()
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (Preview.enabled) return
        val key = intent.action ?: return
        if (!isRunAlarm(key)) {
            Schedule.arm(
                ctx,
                key == Intent.ACTION_TIME_CHANGED ||
                    key == Intent.ACTION_MY_PACKAGE_REPLACED ||
                    key == Intent.ACTION_TIMEZONE_CHANGED,
            )
        } else if (Schedule.due(ctx, key)) {
            Schedule.arm(ctx)
            val work = Intent(ctx, SyncService::class.java).setAction(key)
            try {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(work)
                else ctx.startService(work)
            } catch (_: IllegalStateException) {
                Schedule.finish(ctx, key, Run("Background run blocked by Android", true))
            }
        }
    }
}

class DelayedRun : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val mode = params.extras.getString("mode") ?: return false
        if (mode == LOW_BATTERY) {
            val db = Store(this)
            val day = params.extras.getLong("day")
            val ids = db.lowBatteryTargets(day)
            if (Preview.enabled || ids.isEmpty() || cookies() == null) return false
            if (!db.prefs.edit().putLong("low_battery_day", day).commit()) return false
            Engine.submit(this, LOW_BATTERY, ids) {
                jobFinished(params, false)
                val notifications = getSystemService(NotificationManager::class.java)
                if (it.alert == null) notifications.cancel(4)
                else if (notifications.areNotificationsEnabled())
                    notifications.notify(
                        4,
                        Schedule.notice(this, "Low battery · " + it.alert, false),
                    )
            }
            return true
        }
        if (!Schedule.due(this, mode)) return false
        Engine.submit(this, mode) {
            jobFinished(params, false)
            Schedule.finish(this, mode, it)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (params.jobId != LOW_JOB) Schedule.arm(this)
        return false
    }
}

class SyncService : Service() {
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val mode = intent?.action
        if (mode == null || !isRunAlarm(mode)) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        startForeground(1, Schedule.notice(this, "Checking today’s conversations…", true))
        if (lock == null)
            lock =
                getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "StreakSaver:sync")
                    .apply { acquire(600000L) }
        Engine.submit(this, mode) {
            Schedule.finish(this, mode, it)
            stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        lock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }
}
