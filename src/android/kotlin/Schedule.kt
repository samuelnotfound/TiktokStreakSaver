package com.samuelnotfound.tiktokstreaksaver

import android.app.*
import android.app.job.*
import android.content.*
import android.os.*
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Network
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
    // Accessed only from main-thread lifecycle callbacks.
    private val runningJobs = mutableSetOf<Int>()
    internal var active: ScheduledWork? = null
        private set
    private var monitor: ConnectivityManager.NetworkCallback? = null
    private val main by lazy { Handler(Looper.getMainLooper()) }

    fun online(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    // The persisted job also works after process death. While alive, a validated
    // connection can wake a job that Android backed off on a captive network.
    private fun monitorNetwork(ctx: Context, waiting: Boolean) {
        val app = ctx.applicationContext
        val cm = app.getSystemService(ConnectivityManager::class.java)
        if (!waiting) {
            monitor?.let { runCatching { cm.unregisterNetworkCallback(it) } }
            monitor = null
        } else if (monitor == null) {
            val listener = object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return
                    main.post {
                        if (monitor !== this || active != null || !online(app)) return@post
                        val p = Store(app).prefs
                        if (!p.flag("work_network") || p.number("work_due") > now()) return@post
                        val work = p.savedWork() ?: return@post
                        if (p.getString("network_wake", null) == work.token) return@post
                        p.edit().putString("network_wake", work.token).apply()
                        scheduleRecovery(app, p, work, force = true)
                    }
                }
            }
            runCatching { cm.registerDefaultNetworkCallback(listener) }.onSuccess { monitor = listener }
        }
    }

    private fun scheduleRecovery(ctx: Context, p: SharedPreferences, work: ScheduledWork?, force: Boolean = false) {
        val jobs = ctx.getSystemService(JobScheduler::class.java)
        monitorNetwork(ctx, work != null && active == null && p.flag("work_network"))
        // A job cannot replace itself while it is running. Use the other slot
        // for its backup so a second process death still has a way to recover.
        val slot = recoverySlot(runningJobs)
        if (work == null) {
            for (id in RECOVERY_JOBS) if (id !in runningJobs) jobs.cancel(id)
            if (p.contains("recovery_failed")) p.edit().remove("recovery_failed").apply()
            return
        }
        // A newly claimed run gets a backup job before networking starts. If
        // the process dies, Android can consume its saved scope without UI.
        val waiting = p.flag("work_wait")
        val due = p.number("work_due")
        val registered = runCatching {
            val old = jobs.getPendingJob(slot)?.extras
            if (!force && old?.getString("token") == work.token &&
                old.getLong("due") == due && old.getBoolean("waiting") == waiting) true
            else {
                val delay = if (waiting) maxOf(0L, due - now()) else 10 * 60L
                jobs.schedule(JobInfo.Builder(slot, ComponentName(ctx, DelayedRun::class.java))
                    .setPersisted(true)
                    .setMinimumLatency(delay * 1000)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setExtras(PersistableBundle().apply {
                        putString("mode", RECOVER)
                        putString("token", work.token)
                        putLong("due", due)
                        putBoolean("waiting", waiting)
                    }).build()) == JobScheduler.RESULT_SUCCESS
            }
        }.getOrDefault(false)
        if (registered) {
            for (id in RECOVERY_JOBS) if (id != slot && id !in runningJobs) jobs.cancel(id)
        }
        p.edit().putBoolean("recovery_failed", !registered).apply()
    }

    private fun register(ctx: Context, key: String, jobId: Int, time: Long,
                         pi: PendingIntent, exact: Boolean, enhanced: Boolean): AlarmRoute {
        val alarms = ctx.getSystemService(AlarmManager::class.java)
        val jobs = ctx.getSystemService(JobScheduler::class.java)
        val route = alarmRoute(enhanced, exact) { candidate ->
            try {
                when (candidate) {
                    AlarmRoute.CLOCK -> {
                        val show = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java),
                            PendingIntent.FLAG_IMMUTABLE)
                        alarms.setAlarmClock(AlarmManager.AlarmClockInfo(time * 1000, show), pi)
                        true
                    }
                    AlarmRoute.EXACT -> {
                        alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time * 1000, pi)
                        true
                    }
                    AlarmRoute.JOB -> {
                        val existing = jobs.getPendingJob(jobId)
                        existing?.extras?.getLong("due") == time ||
                            jobs.schedule(JobInfo.Builder(jobId, ComponentName(ctx, DelayedRun::class.java))
                                .setMinimumLatency(maxOf(1, time - now()) * 1000)
                                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                                .setExtras(PersistableBundle().apply {
                                    putString("mode", key)
                                    putLong("due", time)
                                }).build()) == JobScheduler.RESULT_SUCCESS
                    }
                    AlarmRoute.FAILED -> false
                }
            } catch (_: RuntimeException) {
                false // Permission revoked, OEM restriction, or system quota.
            }
        }
        if (route == AlarmRoute.JOB) alarms.cancel(pi)
        if (route == AlarmRoute.EXACT || route == AlarmRoute.CLOCK) jobs.cancel(jobId)
        return route
    }

    fun arm(ctx: Context, reset: Boolean = false) {
        if (Preview.enabled) return
        val p = Store(ctx).prefs
        val enabled = p.autoEnabled()
        val saved = p.savedWork()
        if (active?.valid(p) == false) {
            active?.cancelled = true
            active = null
        }
        if (saved == null && active == null && (p.contains("work_token") || p.number("alarm_" + RETRY) > 0))
            p.clearWork()
        if (saved != null && active == null && !p.flag("work_wait")) {
            // Found an unfinished attempt on cold start or after reboot.
            p.waitForRecovery(saved, offline = !online(ctx), interrupted = true, at = now())
        }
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
            if (enabled && jobId in runningJobs) continue
            var whenAt = p.number("alarm_" + key)
            // An offline job can be overdue when connectivity returns. Keep it
            // through the same local day, even if Home re-arms the alarms first.
            if (!enabled || key == RETRY && (whenAt < midnight() || p.savedWork() == null)) whenAt = 0
            else if (key == SEND && (reset || whenAt <= 0 || whenAt < midnight() && p.flag("use_fixed_time"))) {
                whenAt = if (p.flag("use_fixed_time")) atMinute(p.dailyMinutes(), true)
                         else p.nextInterval(now())
            }
            val edit = p.edit().putLong("alarm_" + key, whenAt)
            if (whenAt == 0L) {
                alarm.cancel(pi)
                jobs.cancel(jobId)
                edit.remove("route_" + key)
            } else {
                val route = register(ctx, key, jobId, whenAt, pi, exact, p.flag("enhanced_scheduling", true))
                edit.putString("route_" + key, route.name)
            }
            edit.apply()
        }
        scheduleRecovery(ctx, p, p.savedWork())
    }

    internal fun claim(ctx: Context, trigger: String, params: JobParameters? = null): ScheduledWork? {
        if (Preview.enabled || active != null) return null
        val db = Store(ctx)
        val p = db.prefs
        val low = if (trigger == LOW_BATTERY) {
            val ids = db.lowBatteryTargets(params?.extras?.getLong("day") ?: return null)
            db.friends().filter { it.id in ids }
        } else emptyList()
        val work = p.claimWork(trigger, now(), params?.extras?.getString("token"), low) ?: return null
        active = work
        if (params != null) runningJobs.add(params.jobId)
        arm(ctx)
        return work
    }

    internal fun releaseJob(id: Int) { runningJobs.remove(id) }

    internal fun stop(ctx: Context) {
        Engine.stop = true
        active?.let { interrupt(ctx, it, user = true) }
    }

    internal fun interrupt(ctx: Context, work: ScheduledWork, user: Boolean = false) {
        if (active !== work) return
        work.cancelled = true
        active = null
        val p = Store(ctx).prefs
        if (user) p.clearWork()
        else p.waitForRecovery(work, offline = !online(ctx), interrupted = true, at = now())
        val app = ctx.applicationContext
        main.post { arm(app) }
    }

    internal fun finish(ctx: Context, work: ScheduledWork, run: Run) {
        if (active !== work) return
        active = null
        val p = Store(ctx).prefs
        val offline = run.retry && !online(ctx)
        val waiting = run.retry && !Engine.stop && work.valid(p) &&
            p.waitForRecovery(work, offline, interrupted = false, at = now())
        if (!waiting) p.clearWork()
        arm(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val id = if (work.mode == LOW_BATTERY) 4 else 2
        if (run.alert == null) nm.cancel(id)
        else if (nm.areNotificationsEnabled()) {
            val next = when {
                !waiting -> ""
                offline && !p.flag("recovery_failed") -> "\nWaiting for internet to retry."
                p.number("alarm_" + RETRY) > 0 && p.route(RETRY) != AlarmRoute.FAILED -> "\nRetrying in 1 hour."
                p.flag("recovery_failed") -> "\nCouldn’t schedule recovery. Open Streak Saver."
                else -> ""
            }
            nm.notify(id, notice(ctx, run.alert + next, false))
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
            val clockChanged = key == Intent.ACTION_TIME_CHANGED || key == Intent.ACTION_TIMEZONE_CHANGED
            Schedule.arm(ctx, reset = clockChanged)
            return
        }
        val work = Schedule.claim(ctx, key) ?: run {
            if (Schedule.active == null) Schedule.arm(ctx)
            return
        }
        if (!Schedule.online(ctx)) {
            Schedule.finish(ctx, work, Run("You’re offline.", true))
            return
        }
        try {
            val intent = Intent(ctx, SyncService::class.java).putExtra("token", work.token)
            val service = if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent)
                          else ctx.startService(intent)
            if (service == null) Schedule.interrupt(ctx, work)
        } catch (_: RuntimeException) {
            // Foreground service starts can be denied even with a delivered alarm.
            Schedule.interrupt(ctx, work)
        }
    }
}

class DelayedRun : JobService() {
    private val started = mutableMapOf<Int, ScheduledWork>()
    private val deferred = mutableMapOf<Int, JobParameters>()

    override fun onStartJob(params: JobParameters): Boolean {
        val trigger = params.extras.getString("mode") ?: return false
        if (Preview.enabled) return false
        if (trigger == RECOVER && (Schedule.active != null || !Schedule.online(this))) {
            // The backup must survive a slow run or a captive Wi-Fi network.
            if (Store(this).prefs.savedWork()?.token != params.extras.getString("token")) return false
            deferred[params.jobId] = params
            Handler(mainLooper).post {
                if (deferred[params.jobId] === params) {
                    deferred.remove(params.jobId)
                    jobFinished(params, true)
                }
            }
            return true
        }
        val work = Schedule.claim(this, trigger, params) ?: run {
            if (Schedule.active == null && trigger != LOW_BATTERY) {
                val app = applicationContext
                Handler(mainLooper).post { Schedule.arm(app) }
            }
            return false
        }
        started[params.jobId] = work
        Engine.submit(this, work.mode, work = work) { result ->
            if (started[params.jobId] === work) {
                started.remove(params.jobId)
                Schedule.releaseJob(params.jobId)
                jobFinished(params, false)
                if (Schedule.active === work) Schedule.finish(this, work, result)
                else Schedule.arm(this)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (deferred.remove(params.jobId) != null) return true
        val work = started.remove(params.jobId) ?: return false
        Schedule.releaseJob(params.jobId)
        val stoppedByUser = Build.VERSION.SDK_INT >= 31 && params.stopReason == JobParameters.STOP_REASON_USER
        if (Schedule.active === work) Schedule.interrupt(this, work, stoppedByUser || Engine.stop)
        else Handler(mainLooper).post { Schedule.arm(applicationContext) }
        // Recovery gets its own network job. Replaying this alarm would fail
        // the due-time check, because the original delivery was already claimed.
        return false
    }
}

class SyncService : Service() {
    private var lock: PowerManager.WakeLock? = null
    private var current: ScheduledWork? = null
    private val handler = Handler(Looper.getMainLooper())
    private val renew = object : Runnable {
        override fun run() {
            val work = current ?: return
            // Renew only while recipients are making progress. A stalled
            // network request must not keep the CPU awake indefinitely.
            if (work.cancelled || Engine.stop || System.nanoTime() - work.progressAt !in 0L..600_000_000_000L) return
            lock?.acquire(600_000L)
            handler.postDelayed(this, 480_000L)
        }
    }

    override fun onBind(intent: Intent): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val work = Schedule.active
        if (work == null || work.token != intent?.getStringExtra("token") || current === work) {
            if (current == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        try {
            startForeground(1, Schedule.notice(this, "Checking today’s conversations…", true))
        } catch (_: RuntimeException) {
            Schedule.interrupt(this, work)
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        releaseLock()
        current = work
        lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "StreakSaver:sync")
            .apply { setReferenceCounted(false) }
        renew.run()
        Engine.submit(this, work.mode, work = work) { result ->
            if (current === work) {
                current = null
                releaseLock()
                Schedule.finish(this, work, result)
                stopSelf()
            }
        }
        // The persisted recovery job handles process death with a saved scope.
        return START_NOT_STICKY
    }

    private fun releaseLock() {
        handler.removeCallbacks(renew)
        lock?.let { if (it.isHeld) it.release() }
        lock = null
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        current?.let { Schedule.interrupt(this, it) }
        current = null
        releaseLock()
        stopSelf()
    }

    override fun onDestroy() {
        current?.let { Schedule.interrupt(this, it, Engine.stop) }
        current = null
        releaseLock()
        super.onDestroy()
    }
}
