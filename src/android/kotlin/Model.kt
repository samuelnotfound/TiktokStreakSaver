package com.samuelnotfound.tiktokstreaksaver

import android.content.Context
import android.content.SharedPreferences
import android.text.format.DateFormat
import android.webkit.CookieManager
import java.text.SimpleDateFormat
import java.util.*
import org.json.*

const val SEND = "daily"
fun isRunAlarm(mode: String) = mode == SEND || mode == RETRY
const val READ = "read"
const val PULL = "pull"
const val ACTIVITY = "activity"
const val IMPORT = "import"
const val RESTORE = "restore"
const val RETRY = "retry"
const val LOW_BATTERY = "low_battery"

object LoginZoom {
    const val MIN = 50
    const val MAX = 150
    const val STEP = 10

    // Measure a larger viewport when zooming out so the extra space is usable.
    fun viewport(pixels: Int, percent: Int) = (pixels * 100 + percent - 1) / percent
}

fun prepareMode(mode: String, group: Boolean): Int = when {
    mode == RESTORE && !group -> 3
    readOnlyCheck(mode) -> 1
    !group && mode in listOf(SEND, RETRY, LOW_BATTERY) -> 2
    else -> 0
}

fun readOnlyCheck(mode: String) = mode in listOf(READ, IMPORT, PULL, ACTIVITY)

fun retryPrivateRead(mode: String, group: Boolean, reason: String) =
    !group &&
        readOnlyCheck(mode) &&
        reason in setOf("inbox", "unavailable", "network", "partial", "incomplete")

fun now() = System.currentTimeMillis() / 1000

fun midnight() =
    Calendar.getInstance()
        .apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        .timeInMillis / 1000

fun Context.clock(time: Long) = DateFormat.getTimeFormat(this).format(Date(time * 1000))

fun Context.stamp(time: Long) =
    if (time <= 0) "Never"
    else if (
        time >= midnight() &&
            time <
                Calendar.getInstance()
                    .apply {
                        timeInMillis = midnight() * 1000
                        add(Calendar.DATE, 1)
                    }
                    .timeInMillis / 1000
    )
        clock(time)
    else
        SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(time * 1000)) +
            " · " +
            clock(time)

fun SharedPreferences.number(k: String, d: Long = 0) = (all[k] as? Number)?.toLong() ?: d

// Establish the default only for a signed-in installation. Never override an explicit opt-out.
fun SharedPreferences.initializeSchedule() {
    if (!contains("is_scheduled")) edit().putBoolean("is_scheduled", true).apply()
}

fun SharedPreferences.flag(k: String, d: Boolean = false) = getBoolean(k, d)

fun SharedPreferences.nextInterval(at: Long): Long {
    val from = number("last_daily", legacyTime("last_run").takeIf { it > 0 } ?: at)
    return maxOf(at + 1, from + number("interval_hours", 23).coerceIn(1, 23) * 3600)
}

fun JSONArray.rows() = (0 until length()).mapNotNull { optJSONObject(it) }

fun JSONObject.str(k: String) = if (isNull(k)) "" else optString(k)

val JSONObject.group
    get() = optBoolean("IsGroup")
val JSONObject.id
    get() = str("Id")
val JSONObject.peer
    get() = str("TikTokId")

fun JSONObject.discardInvalidDm(status: String): Boolean =
    status in setOf("rejected", "membership", "account", "ambiguous", "missing") &&
        remove("SavedDm") != null

val JSONObject.handle
    get() = str("Username")
// A successful profile lookup must not delay recovery of a subsequently expired image.
// Bound repeated failures for the same URL, and forget them when the session ends.
class PhotoRetries {
    private val attempts = mutableMapOf<String, Pair<String, Long>>()

    fun claim(id: String, url: String, at: Long): Boolean {
        val previous = attempts[id]
        if (previous != null && previous.first == url && at - previous.second in 0L until 300L) return false
        attempts[id] = url to at
        return true
    }

    fun forget(id: String) { attempts.remove(id) }
    fun clear() { attempts.clear() }
}

// Public profile data is cosmetic. Only a verified conversation or streak links a peer.
private val JSONObject.publicProfile
    get() =
        optJSONObject("publicProfile")?.takeIf {
            !group &&
                handle.equals(it.str("username"), true) &&
                (peer.isBlank() || peer == it.str("id"))
        }
val JSONObject.displayName
    get() = str("DisplayName").ifBlank { publicProfile?.str("name").orEmpty() }
val JSONObject.avatar
    get() = str("avatar").ifBlank { publicProfile?.str("avatar").orEmpty() }
val JSONObject.title
    get() = displayName.ifEmpty { if (group) handle else "@$handle" }
val JSONObject.listName
    get() = displayName.ifBlank { if (group) handle else if (handle.isNotEmpty()) "@$handle" else "TikTok friend" }
val JSONObject.restoreLabel: String
    get() {
        val left = optInt("remaining", -1)
        return when {
            group || left < 0 -> ""
            left == 1 -> "1 restore left"
            else -> "$left restores left"
        }
    }

fun publicUser(html: String, username: String): JSONObject? {
    val marker = "id=\"__UNIVERSAL_DATA_FOR_REHYDRATION__\""
    val start = html.indexOf(marker)
    if (start < 0) return null
    val body = html.indexOf('>', start + marker.length) + 1
    val end = html.indexOf("</script>", body)
    if (body == 0 || end <= body) return null
    val data = runCatching { JSONObject(html.substring(body, end)) }.getOrNull()
    val user =
        data
            ?.optJSONObject("__DEFAULT_SCOPE__")
            ?.optJSONObject("webapp.user-detail")
            ?.optJSONObject("userInfo")
            ?.optJSONObject("user") ?: return null
    val id = user.str("id")
    val handle = user.str("uniqueId").ifBlank { user.str("unique_id") }
    if ((id.toLongOrNull() ?: 0) <= 0 || !handle.equals(username, true)) return null
    val name = user.str("nickname").trim().take(128)
    val avatar =
        listOf("avatarMedium", "avatarThumb", "avatarLarger", "avatarUrl")
            .map { user.str(it) }
            .firstOrNull { it.startsWith("https://") && it.length <= 4096 }
            .orEmpty()
    if (name.isEmpty() && avatar.isEmpty()) return null
    return JSONObject()
        .put("id", id)
        .put("username", handle)
        .put("name", name)
        .put("avatar", avatar)
}

val JSONObject.enabled
    get() = optBoolean("IsEnabled", true)
val JSONObject.live
    get() = !group && optInt("days") >= 3 && optLong("end") > now()
val JSONObject.activeStreak
    get() = live && optLong("active") > now()

enum class FriendSection(val title: String) {
    ACTIVE("Active streaks"),
    FADING("Fading streaks"),
    OTHER("Other chats"),
    DISABLED("Disabled"),
}

val JSONObject.friendSection
    get() = when {
        !enabled -> FriendSection.DISABLED
        !live -> FriendSection.OTHER
        activeStreak -> FriendSection.ACTIVE
        else -> FriendSection.FADING
    }

// Only live streaks show a flame. Fading takes precedence over the day tier.
fun flameColor(days: Int, fading: Boolean): Int = when {
    fading -> 0xff8b8f96.toInt()
    days >= 300 -> 0xff2f9bff.toInt()
    days >= 200 -> 0xffa45cff.toInt()
    days >= 100 -> 0xffff3d8b.toInt()
    days >= 30 -> 0xffff4b2b.toInt()
    else -> 0xffff9500.toInt()
}

fun isToday(value: Long, start: Long = midnight()) = value >= start && value < nextMidnight(start)

val JSONObject.sent
    get() = isToday(optLong("mine")) || isToday(optLong("verifiedMine")) || isToday(optLong("accepted"))
val JSONObject.restoredToday
    get() = !group && isToday(optLong("restored"))
val JSONObject.todayAction: String?
    get() {
        if (group) return null
        val sentToday = isToday(optLong("verifiedMine"))
        return when {
            sentToday && restoredToday -> "Sent and restored today"
            sentToday -> "Message sent today"
            isToday(optLong("accepted")) -> if (restoredToday) "Accepted by TikTok and restored today" else "Accepted by TikTok today"
            restoredToday -> "Streak restored today"
            else -> null
        }
    }

// A gray or missing flame alone cannot identify who missed a day.
val JSONObject.yesterdayLabel: String?
    get() {
        if (group || friendSection != FriendSection.OTHER) return null
        val today = midnight()
        if (optLong("historyDay") != today) return null
        val yesterday = Calendar.getInstance().apply {
            timeInMillis = today * 1000
            add(Calendar.DATE, -1)
        }.timeInMillis / 1000
        val times = str("beforeToday").split(',').map { it.toLongOrNull() ?: return null }
        if (times.size != 3 || times[0] !in 1 until yesterday || times.any { it !in 0 until today }) return null
        val mine = times[1] >= yesterday
        val theirs = times[2] >= yesterday
        return when {
            mine && !theirs -> "Failed to reply yesterday"
            theirs && !mine -> "You didn’t reply yesterday"
            else -> null
        }
    }

val JSONObject.todayLabel: String?
    get() {
        if (group || !enabled || activeStreak) return null
        val sentToday = isToday(optLong("verifiedMine")) || isToday(optLong("accepted"))
        return when {
            restoredToday && sentToday -> "Sent · Restored"
            restoredToday -> "Restored"
            sentToday -> "Sent"
            else -> null
        }
    }

// A changed handle is a different target until a TikTok ID is pinned.
fun JSONObject.changeTarget(newHandle: String): Boolean {
    if (peer.isNotEmpty()) return false
    val changed = !handle.equals(newHandle, ignoreCase = !group)
    put("Username", newHandle)
    if (!changed) return false
    for (key in listOf("mine", "theirs", "last", "checked", "accepted", "verifiedMine", "completeDay",
        "beforeToday", "historyDay", "LastMessageSent", "LastChatCheck", "LastReply", "LastGroupActivity", "SavedDm",
        "publicProfile", "avatar", "PreviousUsername", "readIssue", "restored", "days",
        "active", "end", "until", "remaining", "profileNext")) remove(key)
    return true
}


data class DailyProgress(val streaks: Int, val active: Int, val waiting: Int)

// Refreshes never open chats. A single explicit activity request can also inspect a paused chat.
fun JSONObject.needsChat(mode: String, ids: Set<String>, autoRestore: Boolean): Boolean {
    if (mode == ACTIVITY) return ids.singleOrNull() == id
    if (mode == RESTORE) return !group && ids.singleOrNull() == id
    if (mode !in listOf(SEND, RETRY, LOW_BATTERY) || ids.isNotEmpty() && id !in ids) return false
    return inRecipientPicker || (autoRestore && enabled && !restoredToday && restorable)
}

fun nextMidnight(start: Long): Long = Calendar.getInstance().apply {
    timeInMillis = start * 1000
    add(Calendar.DATE, 1)
}.timeInMillis / 1000

fun nextCheckDelayMs(nowMs: Long, today: Long): Long =
    (nextMidnight(today) * 1000 - nowMs).coerceIn(1L, 30_000L)

enum class RunIssue(val label: String, val advice: String) {
    REGISTRATION("Schedule not registered", "Android couldn’t register the next alarm or job. Tap to try again."),
    RECOVERY("Recovery unavailable", "Android couldn’t save a backup job. Tap to try again."),
    LOW_POWER("Early send delayed", "Android couldn’t queue the low-battery check. Tap to retry."),
    RESTRICTED("Background use is restricted", "Allow background activity in the app’s battery settings."),
    OPTIMIZED("Disable battery restrictions", "Allow Streak Saver to work while your phone is idle. This may use more battery."),
    SAVER("Battery Saver is on", "Turn off Battery Saver if scheduled runs start late."),
    ALARMS("Exact alarms are off", "Allow alarms and reminders so Android can start a run on time."),
    ALERTS("Notifications are off", "Allow notifications for failed sends and offline alerts."),
}

fun runIssues(restricted: Boolean, optimized: Boolean, saver: Boolean, exact: Boolean, notifications: Boolean) =
    buildList {
        if (restricted) add(RunIssue.RESTRICTED)
        if (optimized) add(RunIssue.OPTIMIZED)
        if (saver) add(RunIssue.SAVER)
        if (!exact) add(RunIssue.ALARMS)
        if (!notifications) add(RunIssue.ALERTS)
    }

fun refreshDue(lastCheck: Long, now: Long, dayStart: Long, requested: Boolean) =
    requested || lastCheck < dayStart || lastCheck > now || now - lastCheck >= 30

fun restoreOutcome(status: String?) =
    when (status) {
        "ok" -> "Streak restored"
        "ineligible" -> "TikTok says this streak isn’t eligible for a restore."
        "login" -> "Log in to TikTok again."
        "network", "account", "incomplete" -> "Couldn’t verify this streak. No restore was requested."
        else -> "Restore not confirmed. Check the chat in TikTok before trying again."
    }

// An older build cached a restore notice as a DM. Correct that exact timestamp
// only on a complete read. Never erase newer sends or infer a send from a restore.
fun JSONObject.recordRestore(timestamp: Long, complete: Boolean, outgoing: Long) {
    if (group || timestamp <= 0 || !isToday(timestamp)) return
    put("restored", maxOf(optLong("restored"), timestamp))
    if (complete && !isToday(outgoing) && optLong("verifiedMine") == timestamp) {
        put("verifiedMine", outgoing)
        if (optLong("mine") == timestamp) put("mine", outgoing)
    }
}

fun retryPartialRead(mode: String, f: JSONObject, parts: List<String>, day: Long): Boolean {
    if (f.group || !readOnlyCheck(mode) || parts.firstOrNull() != "ok" ||
        parts.size !in 11..15 || parts.getOrNull(12) == "1" || f.peer.isBlank() || f.peer != parts[1]) return false
    val tomorrow = nextMidnight(day)
    val mine = maxOf(f.optLong("verifiedMine"), parts[3].toLongOrNull() ?: 0)
    return mine !in day until tomorrow
}

fun combineActivity(first: List<String>, retry: List<String>): List<String> {
    if (retry.firstOrNull() in setOf("network", "unavailable", "partial", "incomplete", "inbox")) return first
    if (retry.firstOrNull() != "ok" || retry.size !in 11..15 || retry[1] != first[1]) return retry
    // Both reads are for the pinned peer. Keep evidence from either read.
    return retry.toMutableList().apply {
        if (first.size >= 14 && first[13].isNotEmpty() && size >= 13) {
            if (size == 13) add(first[13])
            else this[13] = maxOf(first[13].toLongOrNull() ?: 0L, this[13].toLongOrNull() ?: 0L).toString()
        }
        for (i in 3..5) this[i] = maxOf(first[i].toLongOrNull() ?: 0L, retry[i].toLongOrNull() ?: 0L).toString()
    }
}

fun dailyProgress(rows: List<JSONObject>): DailyProgress {
    val streaks = rows.count { it.live || it.restorable }
    val active = rows.count { it.activeStreak }
    return DailyProgress(streaks, active, streaks - active)
}

// Re-evaluate this after fetching streaks, including on scheduled runs.
val JSONObject.inRecipientPicker
    get() = enabled && !sent && !restoredToday && !activeStreak
val JSONObject.covered
    get() = sent || restoredToday
val JSONObject.restorable
    get() =
        !group &&
            peer.isNotBlank() &&
            optInt("remaining", -1) > 0 &&
            optInt("days") >= 3 &&
            optLong("end") in 1..now() &&
            optLong("until") > now()

fun JSONObject.subtitle(clock: (Long) -> String, stamp: (Long) -> String): String {
    val today = midnight()
    if (!group && optLong("end") in 1..now() && optLong("until") > now())
        return "Restore by " + stamp(optLong("until"))
    if (group) {
        if (sent || isToday(optLong("last"), today)) return "Active today"
    } else {
        if (isToday(optLong("theirs"), today)) return "Last from them · " + clock(optLong("theirs"))
        if (sent) return "Waiting for a reply"
    }
    val checked = optLong("checked")
    if (checked == 0L) return str("readIssue")
    if (checked < today) return "Last checked " + stamp(checked)
    if (!group && !optBoolean("completeDay")) return "Activity hasn’t updated yet"
    return if (group) "Quiet at last check" else "No messages today"
}

internal fun sessionID(header: String?): String? {
    val session = header?.split(';')?.map { it.trim() }
        ?.filter { it.startsWith("sessionid=") }?.distinct()?.singleOrNull()
    return session?.takeIf { it.length > 10 }
}

fun cookies(): String? {
    val all =
        CookieManager.getInstance().getCookie("https://im-api-sg.tiktok.com/v1/message/send")
            ?: return null
    return all.takeIf { sessionID(it) != null }
}

fun friend(handle: String, name: String, group: Boolean) =
    JSONObject()
        .put("Id", UUID.randomUUID().toString())
        .put("Username", handle)
        .put("DisplayName", name)
        .put("IsGroup", group)
        .put("IsEnabled", true)

// Old installations can store fractional seconds and an explicit UTC offset.
// The sender only needs epoch seconds. Use the same strict parser on API 24 and later.
private val savedTime = Regex("""(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d)(?:\.\d{1,9})?(Z|[+-](?:[01]\d|2[0-3]):[0-5]\d)?""")

fun parseTime(iso: String): Long? {
    val (wall, offset) = savedTime.matchEntire(iso)?.destructured ?: return null
    val pattern = "yyyy-MM-dd'T'HH:mm:ss" + if (offset.isEmpty()) "" else "XXX"
    return runCatching {
        SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
            .parse(wall + offset)?.time?.div(1000)
    }.getOrNull()
}

fun SharedPreferences.legacyTime(k: String): Long {
    val ticks = number(k)
    if (ticks <= 0) return 0
    val wall = ticks / 10000L - 62135596800000L
    return (wall - TimeZone.getDefault().getOffset(wall)) / 1000
}

class Store(val prefs: SharedPreferences) {
    constructor(
        context: Context
    ) : this(
        context.getSharedPreferences(context.packageName + "_preferences", Context.MODE_PRIVATE)
    )

    private fun list(k: String) =
        JSONArray(prefs.getString(k, "[]").orEmpty().ifBlank { "[]" }).rows().toMutableList()

    fun friends() =
        list("friends_list").onEach { f ->
            for ((old, key) in
                listOf(
                    "LastChatCheck" to "checked",
                    "LastReply" to "theirs",
                    "LastGroupActivity" to "last",
                )) if (!f.has(key) && f.has(old)) f.put(key, f.optLong(old))
            if (!f.has("mine") && f.str("LastMessageSent").isNotEmpty()) {
                val iso = f.str("LastMessageSent")
                val old = iso.toDoubleOrNull()?.let { it.toLong() + 978307200 } ?: parseTime(iso)
                if (old != null) f.put("mine", old)
            }
        }

    fun save(rows: List<JSONObject>) {
        check(prefs.edit().putString("friends_list", JSONArray(rows).toString()).commit())
    }

    fun addChat(handle: String, group: Boolean, enabled: Boolean, profile: JSONObject? = null): Boolean =
        synchronized(prefs) {
            val rows = friends()
            if (rows.any { it.group == group && it.handle.equals(handle, true) }) return false
            val row = friend(handle, if (group) handle else "", group).put("IsEnabled", enabled)
            if (!group) {
                row.put("profileNext", 0)
                if (profile != null) {
                    val id = profile.str("id")
                    if ((id.toLongOrNull() ?: 0L) <= 0L || !profile.str("username").equals(handle, true) ||
                        rows.any { !it.group && it.peer == id }) return false
                    row.put("TikTokId", id).put("DisplayName", profile.str("name"))
                        .put("avatar", profile.str("avatar"))
                    if (row.avatar.isNotBlank() && row.displayName.isNotBlank()) row.remove("profileNext")
                }
            }
            rows.add(row)
            val edit = prefs.edit().putString("friends_list", JSONArray(rows).toString())
            if (!group) edit.remove("excluded_streak_handle_" + handle.lowercase())
            if (row.peer.isNotEmpty()) edit.remove("excluded_streak_" + row.peer)
            edit.apply()
            true
        }

    // A running check owns a snapshot. Keep new chats out of that run's queue,
    // but retain them and any newly downloaded profiles when it writes back.
    fun saveCheck(rows: List<JSONObject>) =
        synchronized(prefs) {
            val byId = rows.associateBy { it.id }
            val added =
                friends().filter { saved ->
                    val current = byId[saved.id]
                    if (current == null) {
                        rows.none {
                            it.group == saved.group && it.handle.equals(saved.handle, true)
                        }
                    } else {
                        if (
                            current.handle.equals(saved.handle, true) &&
                                saved.optLong("profileNext") > current.optLong("profileNext")
                        ) {
                            current.put("profileNext", saved.optLong("profileNext"))
                            saved.publicProfile?.let {
                                current.put("publicProfile", it)
                                if (current.peer == it.str("id") && it.str("avatar").isNotBlank())
                                    current.put("avatar", it.str("avatar"))
                            }
                        }
                        false
                    }
                }
            save(rows + added)
        }

    fun updatePublicProfile(rowId: String, username: String, profile: JSONObject?): Boolean =
        synchronized(prefs) {
            val rows = friends()
            val row = rows.firstOrNull { it.id == rowId && !it.group } ?: return false
            if (!row.handle.equals(username, true)) return false
            if (
                profile == null ||
                    !username.equals(profile.str("username"), true) ||
                    (row.peer.isNotEmpty() && row.peer != profile.str("id"))
            ) {
                row.put("profileNext", now() + 300)
                save(rows)
                return false
            }
            val complete = profile.str("avatar").isNotBlank() && profile.str("name").isNotBlank()
            val previous = row.publicProfile
            if (previous?.str("id") == profile.str("id")) {
                for (key in listOf("avatar", "name")) if (profile.str(key).isBlank())
                    profile.put(key, previous.str(key))
            }
            if (row.peer == profile.str("id") && profile.str("avatar").isNotBlank())
                row.put("avatar", profile.str("avatar"))
            row.put("publicProfile", profile)
            row.put("profileNext", now() + if (complete) 21600 else 300)
            save(rows)
            true
        }

    fun candidates(): List<JSONObject> {
        val auto = prefs.flag("auto_restore", true)
        return friends().filter { it.needsChat(SEND, emptySet(), auto) }
    }

    fun pickerIds(selected: Set<String>): Set<String> =
        candidates().filter { it.id in selected }.map { it.id }.toSet()

    fun lowBatteryTargets(day: Long): Set<String> {
        if (
            day != midnight() ||
                !prefs.flag("is_scheduled") ||
                !prefs.flag("send_on_battery_low", true) ||
                prefs.flag("auth_required") ||
                prefs.number("low_battery_day") == day ||
                prefs.legacyTime("battery_anticipation_date") == day
        )
            return emptySet()
        return friends()
            .filter { it.enabled && !it.restoredToday && !it.sent && it.id.isNotBlank() }
            .map { it.id }
            .toSet()
    }

    fun history() = list("run_history")

    // Newest typed result wins per chat, even across several partial retries.
    // Never infer a retry from translated text, an old row ID or an uncertain attempt.
    fun retryableIds(): Set<String> {
        val runs = history()
        return friends().filter { f ->
            if (!f.inRecipientPicker || f.id.isBlank() || f.pendingSend(prefs)) return@filter false
            val result = runs.firstNotNullOfOrNull { it.optJSONObject("deliveries")?.optJSONObject(f.id) }
                ?: return@filter false
            isToday(result.optLong("time")) && result.str("target") == f.retryTarget &&
                result.str("outcome") in setOf(DeliveryOutcome.NOT_SENT.name, DeliveryOutcome.REJECTED.name)
        }.map { it.id }.toSet()
    }

    fun record(summary: String, results: List<String>, deliveries: JSONObject = JSONObject()) {
        val h = history()
        h.add(
            0,
            JSONObject()
                .put("time", now())
                .put("summary", summary)
                .put("deliveries", deliveries)
                .put("details", results.joinToString("\n")),
        )
        prefs.edit().putString("run_history", JSONArray(h.take(50)).toString()).apply()
    }

    // An absent ID is not evidence of an ended streak. Only refresh the metrics
    // of a uniquely pinned friend, without touching the chat's reply status.
    fun applyCounts(rows: List<JSONObject>, counts: JSONArray): Set<String> {
        val refreshed = mutableSetOf<String>()
        val byId = counts.rows().groupBy { it.str("id") }
        for (f in rows) {
            if (f.group || f.peer.isEmpty()) continue
            val fresh = byId[f.peer]?.singleOrNull() ?: continue
            if (fresh.optInt("days", -1) < 0 || fresh.optLong("end", -1) < 0 ||
                fresh.optLong("active", -1) < 0) continue
            refreshed.add(f.id)
            for (key in listOf("days", "active", "end", "until", "remaining")) {
                if (fresh.has(key)) f.put(key, fresh.opt(key))
            }
        }
        saveCheck(rows)
        return refreshed
    }

    fun merge(
        dir: JSONObject,
        rows: MutableList<JSONObject>,
        includeRemoved: Boolean = false,
    ): String {
        dir.optJSONObject("account")?.let {
            val old = JSONObject(prefs.getString("profile", "{}") ?: "{}")
            if (it.str("id").isNotEmpty() && it.str("id") == old.str("id")) {
                for (key in listOf("avatar", "name")) {
                    if (it.str(key).isBlank()) it.put(key, old.str(key))
                }
            }
            prefs.edit().putString("profile", it.toString()).apply()
        }
        if (!dir.optBoolean("available")) return "Streaks unavailable. Your list is unchanged."
        var skipped = dir.optInt("skipped")
        var needsPhoto = false
        var added = 0
        val issues = mutableListOf<String>()
        val changes = prefs.edit()
        val verified = dir.getJSONArray("friends").rows()
        val pending = dir.optJSONArray("missing")?.rows() ?: emptyList()
        for (entry in verified + pending) {
            val id = entry.str("id")
            val user = entry.str("username")
            if (id.isEmpty() || entry.optLong("end") <= now()) continue
            val matches =
                rows.filter {
                    !it.group &&
                        (it.peer == id || user.isNotEmpty() && it.handle.equals(user, true))
                }
            if (matches.size > 1 || matches.any { it.peer.isNotEmpty() && it.peer != id }) {
                skipped++
                continue
            }
            var dest = matches.firstOrNull()
            if (user.isEmpty()) {
                if (dest == null || entry.str("reason") != "username" || dest.peer != id) {
                    if (!includeRemoved && prefs.flag("excluded_streak_" + id)) skipped--
                    else
                        issues.add(
                            entry.optInt("days").toString() +
                                " days · " +
                                if (entry.str("reason") == "username")
                                    "Waiting for TikTok to return the username"
                                else "Conflicting account details."
                        )
                    continue
                }
                skipped--
            }
            if (dest == null) {
                val byId = "excluded_streak_" + id
                val byHandle = "excluded_streak_handle_" + user.lowercase()
                if (!includeRemoved && (prefs.flag(byId) || prefs.flag(byHandle))) continue
                if (includeRemoved) changes.remove(byId).remove(byHandle)
                dest = friend(user, entry.str("name"), false)
                rows.add(dest)
                added++
            }
            if (user.isNotEmpty()) {
                if (dest.peer == id && !dest.handle.equals(user, true))
                    dest.put("PreviousUsername", dest.handle)
                dest.put("Username", user).put("TikTokId", id)
                if (dest.str("DisplayName").isEmpty()) dest.put("DisplayName", entry.str("name"))
                if (entry.str("avatar").isNotEmpty()) dest.put("avatar", entry.str("avatar"))
                else needsPhoto = true
                if (dest.displayName.isBlank() || dest.avatar.isBlank()) {
                    if (includeRemoved || !dest.has("profileNext")) dest.put("profileNext", 0)
                    needsPhoto = true
                }
            }
            for (k in listOf("days", "active", "end", "until", "remaining")) dest.put(
                k,
                entry.opt(k),
            )
        }
        saveCheck(rows)
        if (skipped > issues.size) issues.add("Check saved usernames for conflicting accounts.")
        changes
            .putString("import_issues", issues.joinToString("\n"))
            .putLong("next_import", now() + if (skipped > 0 || needsPhoto) 300 else 21600)
            .apply()
        return (if (added == 0) "Streaks checked" else "Added $added") +
            if (skipped > 0) " · $skipped need a username or account check" else ""
    }
}

val JSONObject.retryTarget: String
    get() = if (group) "group:$title" else if (peer.isNotBlank()) "id:$peer" else "user:$handle"

val JSONObject.peerHold: String
    get() = if (group) "group_hold_" + title.lowercase() else "peer_hold_" + peer

fun JSONObject.pendingSend(prefs: SharedPreferences): Boolean {
    val today = midnight()
    return prefs.number("hold_" + id) >= today || prefs.number(peerHold) >= today ||
        prefs.legacyTime("pending_send_" + id) >= today
}

fun JSONObject.recordDelivery(friend: JSONObject, outcome: DeliveryOutcome) {
    put(friend.id, JSONObject().put("target", friend.retryTarget).put("time", now()).put("outcome", outcome.name))
}

enum class DeliveryOutcome {
    CONFIRMED, ACCEPTED, NOT_SENT, REJECTED, UNCONFIRMED, HELD,
    ACTIVE, ALREADY_SENT, RESTORED, ALREADY_RESTORED;

    companion object {
        fun failure(reason: String, submitted: Boolean) =
            when {
                !submitted && reason == "unconfirmed" -> HELD
                !submitted -> NOT_SENT
                reason == "rejected" -> REJECTED
                else -> UNCONFIRMED
            }

        fun summary(
            outcomes: List<DeliveryOutcome>,
            stopped: Pair<Int, Int>? = null,
            login: Boolean = false,
            network: Boolean = false,
            restoreIssues: Int = 0,
        ): String {
            val active = outcomes.count { it == ACTIVE }
            val sent = outcomes.count { it == CONFIRMED }
            val restored = outcomes.count { it == RESTORED }
            val failed = outcomes.count { it == NOT_SENT || it == REJECTED }
            val uncertain = outcomes.count { it == UNCONFIRMED }
            val held = outcomes.count { it == HELD }
            return buildList {
                if (login) add("Log in to TikTok again to continue.")
                else if (stopped != null) {
                    val (checked, total) = stopped
                    add("Run stopped. $checked of $total " + if (total == 1) "chat checked." else "chats checked.")
                } else if (network) add("Couldn’t reach TikTok.")
                if (active > 0) {
                    val noun = if (active == 1) "streak" else "streaks"
                    if (active == outcomes.size && isEmpty() && restoreIssues == 0)
                        add("🔥 $active $noun active. Nothing to send.")
                    else add("🔥 $active active $noun skipped")
                }
                if (sent > 0) add("✓ $sent " + if (sent == 1) "message sent" else "messages sent")
                if (restored > 0) add("↻ $restored " + if (restored == 1) "streak restored" else "streaks restored")
                outcomes.count { it == ALREADY_SENT }.takeIf { it > 0 }?.let { add("↗ $it already messaged today") }
                outcomes.count { it == ALREADY_RESTORED }.takeIf { it > 0 }?.let { add("↻ $it already restored today") }
                outcomes.count { it == ACCEPTED }.takeIf { it > 0 }?.let { add("$it accepted by TikTok") }
                if (failed > 0) add("$failed failed")
                if (uncertain > 0) add("$uncertain " + if (uncertain == 1) "send unconfirmed" else "sends unconfirmed")
                if (held > 0) add("$held on hold after an unconfirmed send")
                if (restoreIssues > 0) add("$restoreIssues " + if (restoreIssues == 1) "restore not confirmed" else "restores not confirmed")
            }.joinToString("\n").ifEmpty { "No chats to check." }
        }
    }
}

fun skippedOutcomes(rows: List<JSONObject>, queued: Set<String>, selection: Set<String>?): List<DeliveryOutcome> =
    rows.filter { it.id !in queued && (selection == null || it.id in selection) }
        .mapNotNull { it.skipOutcome() }

// These results describe a skip. They never add a friend to the send queue.
fun JSONObject.skipOutcome(): DeliveryOutcome? = when {
    !enabled -> null
    activeStreak -> DeliveryOutcome.ACTIVE
    restoredToday -> DeliveryOutcome.ALREADY_RESTORED
    sent -> DeliveryOutcome.ALREADY_SENT
    else -> null
}

object Native {
    init {
        System.loadLibrary("bridge")
    }

    external fun open(cookies: ByteArray): Long

    external fun close(ptr: Long)

    external fun counts(ptr: Long, ids: ByteArray): ByteArray?

    external fun directory(ptr: Long): ByteArray?
    external fun profile(ptr: Long, name: ByteArray, fallback: Int): ByteArray?

    external fun prepare(
        ptr: Long,
        name: ByteArray,
        id: ByteArray,
        group: Int,
        midnight: Long,
        mode: Int,
        savedDm: ByteArray,
    ): ByteArray?

    external fun send(ptr: Long, text: ByteArray): ByteArray?

    external fun webTarget(ptr: Long): ByteArray?
    external fun confirmWeb(ptr: Long, text: ByteArray, started: Long): ByteArray?

    external fun restore(ptr: Long, id: Long, end: Long): ByteArray?
}
