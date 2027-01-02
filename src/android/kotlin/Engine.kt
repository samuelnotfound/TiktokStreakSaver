package com.samuelnotfound.tiktokstreaksaver

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject

class Run(val summary: String, val retry: Boolean = false, val alert: String? = summary)

// All syncs are serialized. A read-only refresh can never fall through to a write.
object Engine {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val jobs = AtomicInteger()
    val busy
        get() = jobs.get() > 0

    @Volatile
    var refreshing = false
        private set

    var refreshingAll = false
        private set

    @Volatile var progress = ""
    @Volatile var stop = false
    @Volatile var stopAfterChat = false
    var runProgress: RunProgress? = null
        private set
    var progressChanged: (() -> Unit)? = null
    fun publishRun(value: RunProgress) {
        main.post {
            runProgress = value
            progressChanged?.invoke()
        }
    }
    var updated: (() -> Unit)? = null
    var foregroundMode: String? = null
        private set
    var restoreProgress: String? = null
        private set
    var restoreResult: String? = null

    fun restoring(manual: Boolean, message: String) {
        main.post {
            if (manual) restoreProgress = message
            progress = message
            updated?.invoke()
        }
    }

    private val pendingUpdate = AtomicBoolean()
    private val publish = Runnable {
        pendingUpdate.set(false)
        if (refreshing || foregroundMode != null) updated?.invoke()
    }

    fun showPartialResults() {
        if (pendingUpdate.compareAndSet(false, true)) main.postDelayed(publish, 550)
    }

    fun directoryReady(store: Store) {
        main.post {
            if (store.prefs.flag("auth_required")) return@post
            preloadPhotos(store)
            updated?.invoke()
        }
    }

    // The store merges profile changes with any check already in progress.
    fun applyProfile(store: Store, id: String, username: String, profile: JSONObject?) {
        if (!store.prefs.flag("auth_required") && store.updatePublicProfile(id, username, profile)) {
            store.friends().firstOrNull { it.id == id }?.let { preloadFriendPhoto(store, it) }
            updated?.invoke()
        }
    }

    internal fun submit(
        ctx: Context,
        mode: String,
        ids: Set<String> = emptySet(),
        foreground: Boolean = false,
        includeSkipped: Boolean = false,
        work: ScheduledWork? = null,
        complete: (Run) -> Unit = {},
    ) {
        if (Preview.enabled || (busy && readOnlyCheck(mode))) return
        val app = ctx.applicationContext
        jobs.incrementAndGet()
        if (foreground) {
            stop = false
            foregroundMode = mode
        }
        if (readOnlyCheck(mode)) {
            refreshing = true
            refreshingAll = ids.isEmpty()
        }
        if (mode == RESTORE) restoreProgress = "Checking eligibility with TikTok…"
        worker.execute {
            if (!foreground) stop = false
            stopAfterChat = false
            val run =
                try {
                    Sync(app, mode, ids, includeSkipped, work).execute()
                } catch (_: Exception) {
                    Run("Couldn’t complete the check. See TikTok before retrying.", true)
                }
            main.post {
                runProgress = null
                if (readOnlyCheck(mode)) {
                    refreshing = false
                    refreshingAll = false
                }
                if (foreground && foregroundMode == mode) foregroundMode = null
                jobs.decrementAndGet()
                main.removeCallbacks(publish)
                pendingUpdate.set(false)
                if (mode == RESTORE) {
                    restoreProgress = null
                    restoreResult = run.summary
                }
                progress = run.summary
                complete(run)
                updated?.invoke()
            }
        }
    }
}

private class Sync(val ctx: Context, val mode: String, requested: Set<String>, val includeSkipped: Boolean,
                   val work: ScheduledWork?) {
    private var networkFailure = false
    private var restoreIssues = 0
    val db = Store(ctx)
    val p = db.prefs
    val rows = db.friends()
    private val ids = work?.select(rows, p) ?: requested
    private var retryCurrent = false
    val read = readOnlyCheck(mode)
    val results = mutableListOf<String>()
    private val deliveries = JSONObject()
    private val issues = mutableListOf<String>()
    private var restoreResult: String? = null
    var retry = false
    val outcomes = mutableListOf<DeliveryOutcome>()
    var ptr = 0L
    private var retryReader = 0L
    val session = cookies()
    // Freeze the mode for the whole run, including scheduled jobs.
    private val web: WebSender? = if (!read && mode != RESTORE && p.flag("web_sender")) WebSender(ctx, ::valid) else null
    private var tracking: RunProgress? = null
    private fun stage(label: String, outcome: DeliveryOutcome? = null) {
        val current = tracking ?: return
        val update = current.copy(
            stage = label, outcomes = if (outcome == null) current.outcomes else current.outcomes + outcome
        )
        tracking = update
        Engine.publishRun(update)
    }

    fun valid(): Boolean =
        !Engine.stop &&
            (work == null || work.valid(p)) &&
            session != null &&
            // Loading the website can rotate unrelated cookies in the shared store.
            (if (web == null) cookies() == session else sessionID(cookies()) == sessionID(session)) &&
            !p.flag("auth_required") &&
            (mode != LOW_BATTERY ||
                p.flag("is_scheduled") &&
                    p.flag("send_on_battery_low", true) &&
                    p.number("low_battery_day") == midnight())

    fun execute(): Run {
        if (!valid()) return Run("Log in to TikTok again to continue.")
        // An empty manual selection means all recipients. An exhausted saved
        // selection must never take that path, even if all its rows disappeared.
        if (work?.remaining != null && ids.isEmpty()) return Run("No remaining chats", alert = null)
        ptr = Native.open(session!!.toByteArray())
        if (ptr == 0L) return Run("Log in to TikTok again to continue.")
        try {
            var status = ""
            if (!read && mode != RESTORE) tracking = RunProgress(web != null, emptyList())
            if (
                ids.isEmpty() &&
                    mode !in listOf(RESTORE, PULL, ACTIVITY) &&
                    (mode == IMPORT || now() >= p.number("next_import"))
            ) {
                Engine.progress = "Finding streaks on TikTok…"
                stage(Engine.progress)
                if (read) Engine.showPartialResults()
                val json = Native.directory(ptr)?.decodeToString().orEmpty()
                if (!valid()) return Run("Session changed")
                if (json == "login") {
                    p.edit().putBoolean("auth_required", true).apply()
                    return Run("Log in to TikTok again to continue.")
                }
                status =
                    if (json.startsWith("{"))
                        db.merge(JSONObject(json), rows, includeRemoved = mode == IMPORT)
                    else "Couldn’t refresh streaks. Saved friends kept."
                if (read) Engine.directoryReady(db)
            }
            // Import first so counts include new friends. Both calls share one Rust streak snapshot.
            if (mode != RESTORE) {
                Engine.progress = "Checking streaks…"
                stage(Engine.progress)
                Engine.showPartialResults()
                val pins =
                    rows
                        .filter { !it.group && (ids.isEmpty() || it.id in ids) }
                        .map { it.peer }
                        .filter { it.toLongOrNull() != null }
                        .distinct()
                        .joinToString(",")
                if (pins.isNotEmpty()) {
                    val fresh = Native.counts(ptr, pins.toByteArray())?.decodeToString()
                    if (!valid()) return Run("Session changed")
                    if (fresh?.startsWith("[") == true) {
                        db.applyCounts(rows, JSONArray(fresh))
                        Engine.showPartialResults()
                    }
                }
            }
            if (read && mode != ACTIVITY) return Run(status)
            val autoRestore = p.flag("auto_restore", true)
            val queue = rows.filter { it.needsChat(mode, ids, autoRestore) }
            if (work != null && !work.bind(p, queue))
                return Run("Couldn’t save scheduled progress. Sending paused.", true)
            if (!read && mode != RESTORE) {
                val queued = queue.mapTo(mutableSetOf()) { it.id }
                val selection = if (includeSkipped || ids.isEmpty()) null else ids
                outcomes.addAll(skippedOutcomes(rows, queued, selection))
            }
            val skippedBeforeRun = outcomes.size
            if (!read && mode != RESTORE && queue.isNotEmpty()) {
                tracking = RunProgress(web != null, queue.map { it.title })
            }
            for ((index, f) in queue.withIndex()) {
                if (Engine.stopAfterChat && tracking != null) {
                    Engine.stop = true
                    break
                }
                if (!valid()) break
                if (work != null && !Schedule.online(ctx)) {
                    networkFailure = true
                    retry = true
                    issues.add("You’re offline.")
                    break
                }
                Engine.progress = if (read) "Checking activity…"
                                  else "Checking ${index+1} of ${queue.size}"
                if (!read) Engine.showPartialResults()
                // A failed chat is recorded separately. valid() still stops the run on sign-out or cancellation.
                val prior = outcomes.size
                retryCurrent = false
                stage("Checking today’s messages…")
                process(f)
                if (outcomes.size > prior) {
                    stage("Checking today’s messages…", outcomes.last())
                    deliveries.recordDelivery(f, outcomes.last())
                    if (work != null && !work.completed(p, f.id, retryCurrent)) {
                        if (!work.cancelled) issues.add("Couldn’t save scheduled progress.")
                        retry = true
                        break
                    }
                }
                if (read) Engine.showPartialResults()
            }
            if (read)
                return Run(
                    if (Engine.stop) "Check stopped" else if (!valid()) "Session ended" else status
                )
            val label = if (mode == RESTORE) {
                restoreResult ?: results.lastOrNull() ?: "No eligible streak"
            } else {
                val checked = outcomes.size - skippedBeforeRun
                DeliveryOutcome.summary(
                    outcomes,
                    stopped = if (Engine.stop || checked < queue.size) checked to queue.size else null,
                    login = p.flag("auth_required"),
                    network = networkFailure,
                    restoreIssues = restoreIssues,
                )
            }
            db.record(label, results, deliveries)
            val alert = when {
                mode == RESTORE -> null
                Engine.stop || p.flag("auth_required") || outcomes.size - skippedBeforeRun < queue.size ->
                    (listOf(label.lineSequence().first()) + issues).joinToString("\n")
                issues.isNotEmpty() -> issues.joinToString("\n")
                else -> null
            }
            return Run(label, retry && !Engine.stop, alert)
        } finally {
            web?.close()
            if (retryReader != 0L) Native.close(retryReader)
            Native.close(ptr)
        }
    }

    // Rust resumes incomplete pagination. Only read-only checks get another
    // independent inbox here, so a retry cannot resubmit a message.
    private fun prepare(f: JSONObject, restoreCheck: Boolean): List<String>? {
        val day = midnight()
        fun lookup(handle: Long, saved: String) =
            Native.prepare(
                    handle,
                    (if (f.group) f.title else f.handle).toByteArray(),
                    f.peer.toByteArray(),
                    if (f.group) 1 else 0,
                    day,
                    prepareMode(if (restoreCheck) RESTORE else mode, f.group),
                    saved.toByteArray(),
                )
                ?.decodeToString()
                ?.split('|')

        val first = lookup(ptr, f.str("SavedDm")) ?: return null
        val partial = retryPartialRead(mode, f, first, day)
        if (!valid() || (!partial && !retryPrivateRead(mode, f.group, first.first()))) return first
        if (retryReader == 0L) {
            retryReader = Native.open(session!!.toByteArray())
            if (retryReader == 0L) return first
            if (f.peer.isNotEmpty()) Native.counts(retryReader, f.peer.toByteArray())
        }
        if (!valid() || midnight() != day) return first
        val retry = lookup(retryReader, "") ?: return first
        if (partial) return combineActivity(first, retry)
        return if (retry.first() in listOf("inbox", "unavailable") &&
            first.first() in listOf("network", "partial")) first else retry
    }

    private fun process(f: JSONObject): Boolean {
        fun failed(reason: String, submitted: Boolean = false): Boolean {
            if (reason == "network" && !submitted) networkFailure = true
            if (reason == "login") p.edit().putBoolean("auth_required", true).apply()
            val invalidated = !submitted && f.discardInvalidDm(reason)
            if (read) {
                f.put(
                    "readIssue",
                    when (reason) {
                        "network" -> "Couldn’t reach TikTok"
                        "missing" -> "Chat missing from inbox"
                        "username" -> "TikTok didn’t return a username"
                        "unavailable", "inbox", "partial", "incomplete" -> "Activity hasn’t updated yet"
                        "membership" -> "TikTok didn’t confirm chat membership"
                        "account" -> "Couldn’t match this chat yet"
                        "ambiguous",
                        "duplicate" -> "More than one chat matches this friend"
                        "rejected" -> "TikTok declined the chat request"
                        else -> "Chat didn’t load"
                    },
                )
                db.saveCheck(rows)
            }
            if (!read) {
                if (invalidated) db.saveCheck(rows)
                val delivery = DeliveryOutcome.failure(reason, submitted)
                val checking = mode == RESTORE
                if (!checking) outcomes.add(delivery)
                val prefix =
                    if (delivery == DeliveryOutcome.NOT_SENT && !checking) "Not sent. " else ""
                results.add(
                    f.title +
                        " \u00b7 " +
                        prefix +
                        when (reason) {
                            "unconfirmed" ->
                                if (submitted) "Send unconfirmed. Check TikTok."
                                else "Earlier send unconfirmed. No repeat sent."
                            "missing" -> "Chat not in inbox"
                            "web_missing" -> "Chat not found on TikTok’s website"
                            "web_login" -> "Sign in to TikTok again to use WebView"
                            "web_page" -> "Couldn’t load TikTok messages in WebView"
                            "web_chat" -> "The open chat didn’t match this recipient"
                            "web_draft" -> "WebView found an existing draft and left it alone"
                            "web_editor" -> "Couldn’t enter the message in WebView"
                            "username" -> "TikTok didn’t return a username"
                            "unavailable" -> "Could not load the inbox. Try again."
                            "inbox" -> "Only part of the inbox loaded"
                            "membership" -> "TikTok didn’t confirm chat membership"
                            "account",
                            "ambiguous",
                            "duplicate" -> "Couldn’t verify the account"
                            "login" -> "Log in again"
                            "incomplete" -> "Couldn’t verify today’s activity"
                            "network" -> "Couldn’t reach TikTok"
                            "partial" -> "Only part of today’s chat loaded"
                            "rejected" ->
                                if (submitted) "TikTok declined the message"
                                else "TikTok declined the chat request"
                            else -> "Check failed"
                        }
                )
                if (!checking) issues.add(results.last())
                if (
                    !submitted &&
                        reason in
                            listOf(
                                "incomplete",
                                "network",
                                "missing",
                                "inbox",
                                "unavailable",
                                "username",
                            )
                ) {
                    retry = true
                    retryCurrent = true
                }
            }
            return false
        }
        val priorEnd = f.optLong("end")
        val marker = "hold_" + f.id
        for (pass in 0..1) {
            val restoreCheck = mode == RESTORE ||
                (!read && pass == 0 && p.flag("auto_restore", true) && f.restorable)
            val parts = prepare(f, restoreCheck) ?: return failed("incomplete")
            if (!valid()) return false
            if (parts[0] != "ok") return failed(parts[0])
            if (parts.size !in 11..15) return failed("incomplete")
            val activity = parts.subList(3, 11).map { it.toLongOrNull() ?: return failed("incomplete") }
            if (parts.size >= 13 && parts[12] !in listOf("0", "1")) return failed("incomplete")
            val restored = if (parts.size == 14 || (parts.size == 15 && parts[13].isNotEmpty())) parts[13].toLongOrNull() ?: return failed("incomplete") else 0L
            if (!f.group) {
                val peer = parts[1]
                val user = parts[2]
                if (
                    (peer.toLongOrNull() ?: 0L) <= 0L ||
                        user.isEmpty() ||
                        (if (f.peer.isEmpty()) !user.equals(f.handle, true) else f.peer != peer)
                )
                    return failed("account")
                if (
                    rows.any {
                        it.id != f.id &&
                            !it.group &&
                            (it.peer == peer || it.handle.equals(user, true))
                    }
                )
                    return failed("duplicate")
                if (!user.equals(f.handle, true)) f.put("PreviousUsername", f.handle)
                f.put("TikTokId", peer).put("Username", user)
            }
            f.recordRestore(restored, parts.getOrNull(12) == "1", activity[0])
            if (!f.group && parts.size >= 12 && parts[11].isNotEmpty()) f.put("SavedDm", parts[11])
            f.put("verifiedMine", maxOf(f.optLong("verifiedMine"), activity[0]))
            if (!restoreCheck) {
                f.put("completeDay", parts.getOrNull(12) == "1")
                if (!f.group && parts.size == 15 && parts[12] == "1")
                    f.put("beforeToday", parts[14]).put("historyDay", midnight())
            }
            for ((i, key) in
                listOf("mine", "theirs", "last", "days", "active", "end", "until", "remaining")
                    .withIndex()) {
                if (i >= 3 && (activity[3] < 0 || (activity[3] == 0L && f.live))) continue
                if (key in listOf("mine", "theirs", "last") && f.optLong(key) > activity[i])
                    continue
                f.put(key, activity[i])
            }
            if (activity[3] <= 0) f.remove("remaining")
            if (!restoreCheck) {
                f.remove("readIssue")
                f.put("checked", now())
            }
            val peerHold = f.peerHold
            if (f.sent) p.edit().remove(marker).remove(peerHold).apply()
            db.saveCheck(rows)
            if (read) return true
            if (
                pass == 0 &&
                    (mode == RESTORE || p.flag("auto_restore", true)) &&
                    !f.restoredToday && f.restorable
            ) {
                val key = "restore_" + f.peer
                val end = f.optLong("end")
                if (mode == RESTORE && end != priorEnd) return failed("account")
                if (p.number(key) < end && valid() && p.edit().putLong(key, end).commit() && valid()) {
                    Engine.restoring(mode == RESTORE, "Restoring the streak with ${f.title}…\nWaiting for TikTok to confirm.")
                    stage("Restoring streak…")
                    val reply = Native.restore(ptr, f.peer.toLong(), end)?.decodeToString()
                    if (reply == "ok" && valid()) {
                        f.put("restored", now())
                        db.saveCheck(rows)
                    }
                    if (reply in listOf("ineligible", "account", "network", "login", "incomplete"))
                        p.edit().remove(key).commit()
                    val result = f.title + " · " + restoreOutcome(reply)
                    results.add(result)
                    if (mode == RESTORE) {
                        restoreResult = result
                        Engine.restoring(true, "Updating the streak and remaining restores for ${f.title}…")
                    }
                    if (reply == "ok" && valid()) {
                        // Rust has already refreshed the streak. Do not open history or send after a restore.
                        val counts = Native.counts(ptr, f.peer.toByteArray())?.decodeToString()
                        if (valid() && counts?.startsWith("[") == true) db.applyCounts(rows, JSONArray(counts))
                        if (mode != RESTORE) outcomes.add(DeliveryOutcome.RESTORED)
                        return true
                    }
                    if (mode != RESTORE && reply != "ok") {
                        restoreIssues++
                        issues.add(result)
                    }
                    if (mode == RESTORE || !f.covered) continue
                }
                if (mode == RESTORE && p.number(key) >= end)
                    results.add(f.title + " · Already attempted. Check TikTok.")
            }
            if (mode == RESTORE) return true
            if (f.activeStreak || f.covered) {
                f.skipOutcome()?.let { outcomes.add(it) }
                return true
            }
            // Restore-only preparation cannot authorize a message. Check history on the next pass.
            if (restoreCheck) continue
            if (f.pendingSend(p)) return failed("unconfirmed")
            val text =
                if (p.flag("randomize_normal_messages"))
                    listOf("Streak 🔥", "Hey!", "🔥", "Keeping our streak alive!", "Daily streak")
                        .random()
                else
                    p.getString("message_text", "Hey! Keeping our streak alive! 🔥")
                        .orEmpty()
                        .trim()
            if (text.isBlank() || '\u0000' in text || !valid()) return failed("incomplete")
            val browser = web
            if (browser != null) {
                stage("Finding chat…")
                val target = Native.webTarget(ptr)?.decodeToString() ?: return failed("account")
                if (!target.startsWith("ok|")) return failed(target)
                val name = target.removePrefix("ok|")
                if (name.isBlank() || !valid()) return failed("account")
                val opened = runCatching { browser.prepare(name, f.group, text) }.getOrDefault("web_page")
                if (opened != "ok") {
                    browser.close()
                    return failed(opened)
                }
            }
            if (
                !valid() ||
                    !p.edit().putLong(marker, now()).putLong(peerHold, now()).commit()
            )
                return failed("incomplete")
            // Android may stop a job while the durable send marker is being written.
            if (!valid()) {
                p.edit().remove(marker).remove(peerHold).commit()
                return false
            }
            stage("Sending message…")
            val reply = if (browser == null) {
                Native.send(ptr, text.toByteArray())?.decodeToString() ?: "unconfirmed"
            } else {
                val started = now()
                val submission = runCatching { browser.submit() }.getOrDefault("unconfirmed")
                if (submission.startsWith("web_")) {
                    p.edit().remove(marker).remove(peerHold).commit()
                    browser.close()
                    return failed(submission)
                }
                stage("Confirming in TikTok…")
                // Never fall back to Native.send after a possible dispatch.
                val verified = Native.confirmWeb(ptr, text.toByteArray(), started)?.decodeToString() == "ok"
                if (!verified) browser.close()
                if (verified) "ok" else "unconfirmed"
            }
            if (reply != "ok") {
                if (reply == "rejected") p.edit().remove(marker).remove(peerHold).commit()
                return failed(reply, submitted = true)
            }
            val confirmed = now()
            f.put("mine", confirmed).put("last", confirmed).put("verifiedMine", confirmed)
            db.saveCheck(rows)
            p.edit().remove(marker).remove(peerHold).commit()
            results.add(f.title + " · Confirmed")
            outcomes.add(DeliveryOutcome.CONFIRMED)
            return true
        }
        return true
    }
}
