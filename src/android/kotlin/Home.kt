package com.jon2g.tiktokstreaksaver

import android.text.*
import android.view.*
import android.widget.*
import org.json.*

const val DEFAULT = "Hey! Keeping our streak alive! 🔥"

fun MainActivity.home() {
    val contacts = store.friends()
    val enabledFriends = contacts.filter { it.enabled && !it.group }
    val due = enabledFriends.filterNot { it.sent }
    val streaks = label("", 21, fg, true)
    val fading = label("", 21, fg, true)
    val status = label("", 13, muted)
    fun updateProgress(rows: List<JSONObject>) {
        streaks.showValue(rows.count { it.live }.toString())
        fading.showValue(rows.count { it.live && !it.activeStreak }.toString())
        status.showValue(Engine.progress.lineSequence().first())
    }
    body.put(profileRow(true))
    body.card(vertical = 20, gap = 18) {
        line("Daily Automation Progress", 17, fg, true)
        put(
            box(true).apply {
                fun metric(name: String, value: TextView, tint: Int) {
                    put(
                        box().apply {
                            put(
                                box(true).apply {
                                    put(flame(tint, 23))
                                    put(value, gap = 4)
                                }
                            )
                            line(name, 12, muted, gap = 6)
                        },
                        1f,
                    )
                }
                metric("Streaks", streaks, orange)
                metric("Fading", fading, muted)
            },
            gap = 18,
        )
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
            info("Evening check", clock(atMinute(p.eveningMinutes())))
        }
    }
    body.card(vertical = 18, gap = 18) {
        line("Streak message", 17, fg, true)
        val field =
            EditText(context).apply {
                setText(p.getString("message_text", DEFAULT))
                hint = "Write a message"
                minLines = 2
                maxLines = 5
                textSize = 17f
                setTextColor(fg)
                setHintTextColor(muted)
                pad(12, 12)
                background = shape(inset, 16)
                gravity = Gravity.START or Gravity.TOP
                isEnabled = !p.flag("randomize_normal_messages")
                addTextChangedListener(
                    object : TextWatcher {
                        override fun afterTextChanged(s: Editable) {
                            p.edit().putString("message_text", s.toString()).apply()
                        }

                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    }
                )
            }
        put(field, gap = 12)
        option("Randomize messages", !field.isEnabled) { on ->
            p.edit().putBoolean("randomize_normal_messages", on).apply()
            field.isEnabled = !on
        }
    }
    body.put(status, gap = 4)
    updateCheck = { updateProgress(store.friends()) }
    updateProgress(contacts)
    if (Engine.busy && !Engine.refreshing)
        body.button("Stop after this chat") { if (Engine.busy) Engine.stop = true else draw() }
    else if (enabledFriends.isEmpty()) body.button("Add a friend", true) { go(1) }
    else if (due.isEmpty()) body.button("See who got it", true) { runResults() }
    else {
        fun send(ids: Set<String>, fromPicker: Boolean = false) {
            if (!ready()) return
            if (ids.isEmpty()) {
                tip("Choose at least one friend")
                return
            }
            val restore =
                if (p.flag("auto_restore", true)) " Eligible streaks may use a restore." else ""
            confirm(
                if (fromPicker) "Send to selected chats (${ids.size})?"
                else "Check chats and send?",
                "Skip anyone you already messaged today, including directly in TikTok.$restore",
                "Send now",
            ) {
                val targets = if (fromPicker) store.pickerIds(ids) else ids
                // An empty ID set would ask the engine to send to everyone.
                if (targets.isEmpty()) tip("No selected chats are available")
                else execute(SEND, targets)
            }
        }
        body.button("Send now", true) { send(due.map { it.id }.toSet()) }
        if (due.any { it.inRecipientPicker })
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
                            val ids =
                                choices.filterIndexed { i, _ -> checked[i] }.map { it.id }.toSet()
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
