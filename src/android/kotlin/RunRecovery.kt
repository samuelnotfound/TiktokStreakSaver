package com.samuelnotfound.tiktokstreaksaver

import android.content.SharedPreferences
import org.json.JSONObject

enum class AlarmRoute(val label: String) {
    CLOCK("Enhanced"), EXACT("Exact"), JOB("Network job"), FAILED("Not scheduled")
}

// Failure to register one route must not silently discard the run.
fun alarmRoute(enhanced: Boolean, exact: Boolean, register: (AlarmRoute) -> Boolean): AlarmRoute {
    if (exact && enhanced && register(AlarmRoute.CLOCK)) return AlarmRoute.CLOCK
    if (exact && register(AlarmRoute.EXACT)) return AlarmRoute.EXACT
    return if (register(AlarmRoute.JOB)) AlarmRoute.JOB else AlarmRoute.FAILED
}

fun SharedPreferences.route(key: String) =
    AlarmRoute.entries.firstOrNull { it.name == getString("route_" + key, null) }

fun SharedPreferences.nextRegisteredRun(): Long? =
    listOf(SEND, RETRY).filter { route(it) != AlarmRoute.FAILED }
        .map { number("alarm_" + it) }.filter { it > 0 }.minOrNull()

internal fun SharedPreferences.schedulingIssues(): List<RunIssue> = buildList {
    if (!autoEnabled()) return@buildList
    if (route(SEND) == AlarmRoute.FAILED || route(RETRY) == AlarmRoute.FAILED)
        add(RunIssue.REGISTRATION)
    if (flag("recovery_failed") && savedWork() != null) add(RunIssue.RECOVERY)
    if (flag("send_on_battery_low", true) && number("low_job_failed") == midnight()) add(RunIssue.LOW_POWER)
}

internal fun SharedPreferences.recoveryLabel(running: Boolean): String = when {
    !autoEnabled() -> "Off"
    flag("recovery_failed") -> "Unavailable"
    running -> "In progress"
    savedWork() == null -> "Ready"
    flag("work_network") -> "Waiting for internet"
    else -> "Retry scheduled"
}

internal const val RECOVER = "resume"
internal val RECOVERY_JOBS = listOf(204, 205)
internal fun recoverySlot(running: Set<Int>) = RECOVERY_JOBS.first { it !in running }
private const val RECORD = "scheduled_work"
private const val MAX_RETRIES = 3
private const val RECOVERY_THROTTLE = 30 * 60L

// The alarm and its checkpoint are claimed together. No credentials or message
// bodies are stored here. A missing scope means no chat has been processed yet.
internal class ScheduledWork(
    val token: String,
    val mode: String,
    val day: Long,
    private var targets: Map<String, String>?,
    val resumed: Boolean,
) {
    @Volatile var cancelled = false
    @Volatile var progressAt = System.nanoTime()
    val remaining: Int? get() = targets?.size

    fun valid(p: SharedPreferences) =
        !cancelled && day == midnight() && p.autoEnabled() && token == p.getString("work_token", "") &&
            (mode != LOW_BATTERY || p.flag("send_on_battery_low", true))

    fun select(rows: List<JSONObject>, p: SharedPreferences): Set<String>? {
        val scope = targets ?: return null
        return rows.filter { f ->
            f.enabled && scope[f.id] == f.retryTarget && !f.pendingSend(p)
        }.mapTo(mutableSetOf()) { it.id }
    }

    fun bind(p: SharedPreferences, queue: List<JSONObject>): Boolean {
        val previous = targets
        if (previous != null && queue.any { previous[it.id] != it.retryTarget }) return false
        targets = queue.associate { it.id to it.retryTarget }
        return save(p)
    }

    fun completed(p: SharedPreferences, id: String, retryable: Boolean): Boolean {
        if (!retryable) targets = targets?.minus(id)
        return save(p)
    }

    private fun save(p: SharedPreferences): Boolean = synchronized(p) {
        if (!valid(p)) return false
        progressAt = System.nanoTime()
        p.edit().putString(RECORD, encode()).commit()
    }

    fun restarted(nextToken: String) = ScheduledWork(nextToken, mode, day, targets, true)

    fun encode(): String = JSONObject().put("token", token).put("mode", mode).put("day", day)
        .put("discover", targets == null).put("targets", targets?.let { JSONObject(it) }).toString()
}

internal fun SharedPreferences.autoEnabled() = flag("is_scheduled") && !flag("auth_required")

internal fun SharedPreferences.savedWork(): ScheduledWork? {
    val encoded = getString(RECORD, null) ?: return null
    val record = runCatching { JSONObject(encoded) }.getOrNull() ?: return null
    val token = record.str("token")
    val mode = record.str("mode")
    if (token.isBlank() || (mode != SEND && mode != LOW_BATTERY)) return null
    val scope = record.optJSONObject("targets")?.let { obj ->
        obj.keys().asSequence().associateWith { obj.str(it) }
    }
    if (scope == null && (record.has("targets") || mode == LOW_BATTERY || !record.optBoolean("discover"))) return null
    val work = ScheduledWork(token, mode, record.optLong("day"), scope, true)
    return work.takeIf { it.valid(this) && it.remaining != 0 }
}

internal fun SharedPreferences.clearWork() = synchronized(this) {
    edit().remove(RECORD).remove("work_token").remove("alarm_" + RETRY)
        .remove("work_wait").remove("work_due").remove("work_network")
        .remove("recovery_failed").remove("network_wake").remove("route_" + RETRY).commit()
}

internal fun SharedPreferences.retryCount() =
    if (number("retry_day") == midnight()) number("retry_count") else 0L

// Only the caller holding the current token can finish or resume this attempt.
internal fun SharedPreferences.claimWork(
    trigger: String, at: Long, expected: String? = null, low: List<JSONObject> = emptyList()
): ScheduledWork? = synchronized(this) {
    if (!autoEnabled()) return null
    val day = midnight()
    val edit = edit()
    val token = java.util.UUID.randomUUID().toString()
    val work = when (trigger) {
        SEND -> {
            if (number("alarm_" + SEND) !in 1..at + 2) return null
            edit.remove("alarm_" + SEND).putLong("last_daily", at)
            ScheduledWork(token, SEND, day, null, false)
        }
        LOW_BATTERY -> {
            if (low.isEmpty() || !flag("send_on_battery_low", true) || number("low_battery_day") == day ||
                savedWork() != null) return null
            edit.putLong("low_battery_day", day).remove("low_job_failed")
            ScheduledWork(token, LOW_BATTERY, day, low.associate { it.id to it.retryTarget }, false)
        }
        RETRY, RECOVER -> {
            val prior = savedWork() ?: return null
            if (trigger == RETRY && number("alarm_" + RETRY) !in day..(at + 2)) return null
            if (trigger == RECOVER && (expected != prior.token || number("work_due") > at + 2)) return null
            val count = retryCount()
            if (count >= MAX_RETRIES) return null
            edit.putLong("retry_day", day).putLong("retry_count", count + 1)
            if (flag("work_network")) edit.putLong("network_resume", at)
            prior.restarted(token)
        }
        else -> return null
    }
    if (!edit.remove("alarm_" + RETRY).remove("work_wait").remove("work_network")
            .remove("work_due").putString("work_token", token).putString(RECORD, work.encode()).commit())
        return null
    work
}

internal fun SharedPreferences.waitForRecovery(work: ScheduledWork, offline: Boolean, interrupted: Boolean, at: Long): Boolean =
    synchronized(this) {
        if (getString("work_token", "") != work.token) return false
        val tomorrow = nextMidnight(work.day)
        val hour = at + 3600
        val earliest = when {
            offline -> maxOf(at, number("network_resume") + RECOVERY_THROTTLE)
            interrupted -> at + 60
            else -> hour
        }
        if (savedWork() == null || retryCount() >= MAX_RETRIES || earliest >= tomorrow) {
            clearWork()
            return false
        }
        val edit = edit().putLong("work_due", earliest).putBoolean("work_wait", true)
            .putBoolean("work_network", offline)
        if (hour < tomorrow && work.mode != LOW_BATTERY) edit.putLong("alarm_" + RETRY, hour)
        edit.commit()
    }
