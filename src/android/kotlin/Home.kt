package com.samuelnotfound.tiktokstreaksaver

import android.view.*
import android.widget.*
import org.json.*

const val DEFAULT = "Hey! Keeping our streak alive! 🔥"

fun MainActivity.home() {
    val contacts = store.friends()
    val enabledFriends = contacts.filter { it.enabled && !it.group }
    val due = enabledFriends.filter { it.inRecipientPicker }
    val streaks = label("", 21, fg, true)
    val active = label("", 21, fg, true)
    val waiting = label("", 21, fg, true)
    val unknown = label("", 14, muted).apply {
        minimumHeight = dp(44)
        gravity = Gravity.CENTER_VERTICAL
        setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, symbol(R.drawable.ic_chevron, muted, 16).drawable, null)
        press {
            val pending = store.friends().filter { it.pendingActivity() }
            if (pending.isEmpty() || Engine.busy) return@press
            val details = pending.joinToString("\n\n") { f ->
                val flame = if (f.activeStreak) "Active" else "Fading"
                val reason = f.str("readIssue").ifEmpty {
                    if (isToday(f.optLong("verifiedMine"))) "Sent today. Reply history is incomplete."
                    else "Today’s messages haven’t fully loaded."
                }
                "${f.listName} · $flame\n$reason"
            }
            alert().setTitle("Pending activity").setMessage(details)
                .setNegativeButton("Close", null)
                .setPositiveButton("Retry checks") { _, _ ->
                    if (!Engine.busy && loggedIn()) {
                        Engine.progress = "Checking conversations…"
                        Engine.submit(this@home, READ, pending.map { it.id }.toSet(), foreground = true)
                        showLoading()
                        updateCheck?.invoke()
                    }
                }.show()
        }
    }
    val status = label("", 13, muted)
    fun updateProgress(rows: List<JSONObject>) {
        val progress = dailyProgress(rows)
        streaks.showValue(progress.streaks.toString())
        active.showValue(progress.active.toString())
        waiting.showValue(progress.waiting.toString())
        unknown.showValue(
            when {
                p.flag(SKIP_HISTORY) || Engine.busy || progress.unverified == 0 -> ""
                progress.unverified == 1 -> "1 chat hasn’t updated yet"
                else -> "${progress.unverified} chats haven’t updated yet"
            }
        )
        status.showValue(if (Engine.refreshing || Engine.foregroundMode != null) "" else Engine.progress.lineSequence().first())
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
        put(unknown, gap = 8)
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
        val last = store.history().firstOrNull()?.runTime() ?: p.legacyTime("last_run")
        info("Last run", stamp(last)) { runResults() }
        if (p.flag("is_scheduled")) {
            val next =
                listOf(SEND, RETRY).map { p.number("alarm_" + it) }.filter { it > 0 }.minOrNull()
            info("Next scheduled run", next?.let { stamp(it) } ?: "Pending")
            if (!p.flag(SKIP_HISTORY)) info("Evening check", clock(atMinute(p.eveningMinutes())))
        }
    }
    body.put(status, gap = 4)
    updateCheck = { updateProgress(store.friends()) }
    updateProgress(contacts)
    if (Engine.busy && !Engine.refreshing)
        body.button("Stop after this chat") { if (Engine.busy) Engine.stop = true else draw() }
    else if (enabledFriends.isEmpty()) body.button("Add a friend", true) { go(1) }
    else if (due.isEmpty() && enabledFriends.any { !it.sent })
        body.button("View streaks", true) { go(1) }
    else if (due.isEmpty()) body.button("See who got it", true) {
        val sent = store.friends().filter { !it.group && it.sent }
        if (sent.isEmpty()) draw()
        else alert().setTitle("Messaged today")
            .setItems(sent.map { it.listName + " · " + clock(it.optLong("mine")) }.toTypedArray()) { _, index ->
                editChat(sent[index], false)
            }
            .setPositiveButton("Done", null).show()
    }
    else {
        fun send(ids: Set<String>, fromPicker: Boolean = false) {
            if (!ready()) return
            if (store.pickerIds(ids).isEmpty()) {
                if (fromPicker) tip("Choose at least one friend") else draw()
                return
            }
            val restore =
                if (p.flag("auto_restore", true)) " Eligible streaks may use a restore." else ""
            confirm(
                if (fromPicker) "Send to selected chats (${ids.size})?"
                else if (p.flag(SKIP_HISTORY)) "Send now?" else "Check chats and send?",
                if (p.flag(SKIP_HISTORY)) "The app will send without checking whether you’ve already messaged these friends in TikTok today.$restore"
                else "Known sends are skipped. If TikTok only loads part of a chat, you may send a duplicate.$restore",
                "Send now",
            ) {
                val targets = store.pickerIds(ids)
                // An empty ID set would ask the engine to send to everyone.
                if (targets.isEmpty()) tip("No selected chats are available")
                else execute(SEND, targets)
            }
        }
        body.button("Send now", true) { send(due.map { it.id }.toSet()) }
        body.put(
            textButton("Choose recipients") {
                val choices = store.friends().filter { it.inRecipientPicker }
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
                    .setPositiveButton("Continue") { _, _ ->
                        val ids = choices.filterIndexed { i, _ -> checked[i] }.map { it.id }.toSet()
                        send(store.pickerIds(ids), fromPicker = true)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            },
            gap = 5,
        )
    }
    if (p.flag("is_scheduled") && BackgroundStatus(this).needsReview)
        body.put(
            textButton("Review background settings", R.drawable.ic_battery) {
                go(2)
                scroll.post {
                    body.findViewWithTag<View>(BACKGROUND_SECTION)?.let {
                        scroll.scrollTo(0, it.top)
                    }
                }
            }
        )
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
                .setTitle(summary)
                .setMessage(details.ifBlank { "No chats needed a message." })
                .setPositiveButton("Done", null)
                .show()
        }
    }
}
