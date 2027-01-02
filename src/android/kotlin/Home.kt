package com.samuelnotfound.tiktokstreaksaver

import android.view.*
import android.widget.*
import org.json.*

const val DEFAULT = "Hey! Keeping our streak alive! 🔥"

fun MainActivity.home() {
    val run = Engine.runProgress ?: if (Engine.foregroundMode == SEND)
        RunProgress(p.flag("web_sender"), emptyList(), "Checking conversations…") else null
    val contacts = store.friends()
    val enabledFriends = contacts.filter { it.enabled }
    val due = store.candidates()
    val streaks = label("", 21, fg, true)
    val active = label("", 21, fg, true)
    val waiting = label("", 21, fg, true)
    val latest = store.history().firstOrNull()
    val last = latest?.runTime() ?: p.legacyTime("last_run")
    val summary = latest?.str("summary").orEmpty()
    val status = label("", 13, muted)
    fun updateProgress(rows: List<JSONObject>) {
        val progress = dailyProgress(rows)
        streaks.showValue(progress.streaks.toString())
        active.showValue(progress.active.toString())
        waiting.showValue(progress.waiting.toString())
        status.showValue(if (run != null || Engine.refreshing || Engine.foregroundMode != null || Engine.progress == summary) "" else Engine.progress)
    }
    body.put(profileRow(true))
    body.card(vertical = 20, gap = 18) {
        line("Daily Automation Progress", 17, fg, true)
        fun LinearLayout.metric(name: String, value: TextView, icon: Int, tint: Int) {
            put(
                box().apply {
                    put(
                        box(true).apply {
                            put(symbol(icon, tint, 22))
                            put(value, gap = 4)
                        }
                    )
                    line(name, 12, muted, gap = 6)
                },
                1f,
            )
        }
        put(
            box(true).apply {
                metric("Streaks", streaks, R.drawable.ic_friends, muted)
                metric("Active", active, R.drawable.ic_flame, orange)
                metric("Waiting", waiting, R.drawable.ic_clock, muted)
            },
            gap = 18,
        )
        if (run != null) {
            showRun(this, run)
            return@card
        }
        fun info(title: String, value: String, tap: (() -> Unit)? = null) {
            put(
                box(true).apply {
                    minimumHeight = dp(46)
                    put(label(title, 15, muted), 1f)
                    put(label(value, 15, fg, true))
                    if (tap != null) {
                        put(symbol(R.drawable.ic_chevron, muted, 16), gap = 4)
                        press(tap)
                    }
                }
            )
        }
        info("Last run", stamp(last)) { runResults() }
        if (isToday(last) && summary.isNotBlank()) {
            put(label(summary, 14, muted).apply {
                setLineSpacing(dp(5).toFloat(), 1f)
                press { runResults() }
            })
        }
        if (p.flag("is_scheduled")) {
            val next = p.nextRegisteredRun()
            val fallback = if (p.route(SEND) == AlarmRoute.FAILED) "Not scheduled" else "Pending"
            info("Next scheduled run", next?.let { stamp(it) } ?: fallback)
        }
    }
    backgroundNotice()
    body.put(status, gap = 4)
    updateCheck = { updateProgress(store.friends()) }
    updateProgress(contacts)
    if (run != null) return
    if (Engine.busy && !Engine.refreshing)
        body.button("Stop after this chat") { if (Engine.busy) Schedule.stop(this@home) else draw() }
    else if (enabledFriends.isEmpty()) body.button("Add a friend", true) { go(1) }
    else if (due.isEmpty()) {
        body.put(label("All set for today", 16, muted, true).apply {
            gravity = Gravity.CENTER
            pad(0, 12)
        }, gap = 8)
    }
    else {
        fun send(ids: Set<String>, fromPicker: Boolean = false) {
            val targets = store.pickerIds(ids)
            // An empty set means a scheduled run over every friend.
            if (targets.isNotEmpty()) execute(SEND, targets, includeSkipped = !fromPicker)
            else if (fromPicker) tip("Choose at least one friend") else draw()
        }
        body.button("Send now", true) { send(due.map { it.id }.toSet()) }
        if (store.retryableIds().isNotEmpty()) {
            body.button("Retry failed") {
                val failed = store.retryableIds()
                if (failed.isNotEmpty()) send(failed, fromPicker = true) else draw()
            }
        }
        body.put(
            textButton("Choose recipients") {
                val choices = store.candidates()
                if (choices.isEmpty()) {
                    draw()
                    return@textButton
                }
                val checked = BooleanArray(choices.size)
                alert()
                    .setTitle("Choose chats")
                    .setMultiChoiceItems(choices.map { it.title }.toTypedArray(), checked) {
                        _,
                        i,
                        on ->
                        checked[i] = on
                    }
                    .setPositiveButton("Send now") { _, _ ->
                        val ids = choices.filterIndexed { i, _ -> checked[i] }.map { it.id }.toSet()
                        send(store.pickerIds(ids), fromPicker = true)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            },
            gap = 5,
        )
    }
}

fun JSONObject.runTime(): Long =
    optLong("time").takeIf { it > 0 } ?: parseTime(str("RunTime")) ?: 0L

fun MainActivity.history() {
    val past = store.history()
    if (past.isEmpty())
        body.card {
            line("No runs yet", 17, fg, true)
            note("Confirmed messages and checks will appear here.")
        }
    for (h in past) body.card {
        val summary =
            h.str("summary").ifBlank {
                if (h.optBoolean("Success")) "Completed" else "Needs attention"
            }
        val details =
            h.str("details").ifBlank {
                h.optJSONArray("FriendResults")
                    ?.rows()
                    ?.joinToString("\n") {
                        it.str("Username") +
                            " · " +
                            if (it.optBoolean("Success")) "Confirmed"
                            else it.str("ErrorMessage").ifBlank { "Skipped" }
                    }
                    .orEmpty()
            }
        line(stamp(h.runTime()), 14, muted)
        action(summary) {
            alert()
                .setTitle("Run details")
                .setMessage(listOf(summary, details).filter { it.isNotBlank() }.joinToString("\n\n"))
                .setPositiveButton("Done", null)
                .show()
        }
    }
}
