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
    account(true)
    body.card {
        line("Daily Automation Progress", 18, fg, true)
        put(
            box(true).apply {
                fun metric(name: String, value: Int, tint: Int) {
                    put(
                        box().apply {
                            put(
                                box(true).apply {
                                    if (name == "Sent today") put(label("✓", 22, tint, true))
                                    else put(flame(tint, 22))
                                    put(label(value.toString(), 23, fg, true), gap = 4)
                                }
                            )
                            line(name, 13, muted, gap = 4)
                        },
                        1f,
                    )
                }
                metric("Streaks", contacts.count { it.live }, orange)
                metric("Sent today", enabledFriends.size - due.size, success)
                metric("Fading", contacts.count { it.live && it.optLong("active") <= now() }, muted)
            },
            gap = 16,
        )
        put(
            com.google.android.material.progressindicator.LinearProgressIndicator(context).apply {
                isIndeterminate = false
                trackThickness = dp(6)
                trackCornerRadius = dp(3)
                trackColor = inset
                max = maxOf(1, enabledFriends.size)
                progress = enabledFriends.size - due.size
                setIndicatorColor(accent)
            },
            gap = 9,
        )
        fun info(a: String, b: String, c: String, d: String) {
            put(
                box(true).apply {
                    put(
                        box().apply {
                            line(a, 13, muted)
                            line(b, 15, fg, true, 3)
                        },
                        1f,
                    )
                    put(
                        box().apply {
                            put(label(c, 13, muted).apply { gravity = Gravity.END })
                            put(label(d, 15, fg, true).apply { gravity = Gravity.END }, gap = 3)
                        },
                        1f,
                    )
                },
                gap = 10,
            )
        }
        val last = store.history().firstOrNull()?.runTime() ?: p.legacyTime("last_run")
        val next = listOf(SEND, RETRY).map { p.number("alarm_" + it) }.filter { it > 0 }.minOrNull()
        info("Remaining", due.size.toString(), "Last run", stamp(last) + "  ›")
        getChildAt(childCount - 1).apply {
            minimumHeight = dp(54)
            contentDescription = "Last run, " + stamp(last) + ". Open history"
            press { runResults() }
        }
        if (p.flag("is_scheduled"))
            info(
                "Next scheduled run",
                next?.let { stamp(it) } ?: "Pending",
                "Evening check",
                clock(atMinute(p.eveningMinutes())),
            )
    }
    if (p.flag("is_scheduled") && BackgroundStatus(this).needsReview)
        body.button("Review background settings", icon = R.drawable.ic_battery) {
            automationSettings()
        }
    body.card {
        line("Streak message", 18, fg, true)
        val field =
            EditText(context).apply {
                setText(p.getString("message_text", DEFAULT))
                hint = "Write a message"
                minLines = 2
                maxLines = 5
                textSize = 16f
                setTextColor(fg)
                setHintTextColor(muted)
                pad(12, 12)
                background = shape(inset, 15)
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
    if (Engine.progress.isNotEmpty()) body.note(Engine.progress.lineSequence().first())
    if (Engine.busy)
        body.button("Stop after this chat") { if (Engine.busy) Engine.stop = true else draw() }
    else if (enabledFriends.isEmpty()) body.button("Choose friends", true) { go(1) }
    else if (due.isEmpty())
        body.button("See who got it", true, R.drawable.ic_check) { runResults() }
    else {
        fun send(ids: Set<String>) {
            if (ids.isEmpty()) {
                tip("Choose at least one friend")
                return
            }
            val restore =
                if (p.flag("auto_restore", true)) " Eligible streaks may use a restore." else ""
            confirm(
                "Send now?",
                "Check ${ids.size} chats and skip anyone already messaged today.$restore",
                "Send",
            ) {
                execute(SEND, ids)
            }
        }
        body.button("Send now", true, R.drawable.ic_send) { send(due.map { it.id }.toSet()) }
        body.button("Choose recipients", icon = R.drawable.ic_friends) {
            val checked = BooleanArray(due.size)
            alert()
                .setTitle("Choose recipients")
                .setMultiChoiceItems(due.map { it.title }.toTypedArray(), checked) { _, i, on ->
                    checked[i] = on
                }
                .setPositiveButton("Continue") { _, _ ->
                    send(due.filterIndexed { i, _ -> checked[i] }.map { it.id }.toSet())
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }
    body.button("Daily automation", icon = R.drawable.ic_clock) { automationSettings() }
}

fun MainActivity.automationSettings() {
    go(2)
    scroll.apply { post { fullScroll(View.FOCUS_DOWN) } }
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
