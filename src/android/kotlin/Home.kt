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
    body.put(profileRow(true))
    body.card(vertical = 20, gap = 18) {
        line("Daily Automation Progress", 17, fg, true)
        put(
            box(true).apply {
                fun metric(name: String, value: Int, tint: Int) {
                    put(
                        box().apply {
                            put(
                                box(true).apply {
                                    if (name == "Sent today")
                                        put(symbol(R.drawable.ic_check, tint, 21))
                                    else put(flame(tint, 21))
                                    put(label(value.toString(), 21, fg, true), gap = 4)
                                }
                            )
                            line(name, 12, muted, gap = 6)
                        },
                        1f,
                    )
                }
                metric("Streaks", contacts.count { it.live }, orange)
                metric("Sent today", enabledFriends.size - due.size, success)
                metric("Fading", contacts.count { it.live && it.optLong("active") <= now() }, muted)
            },
            gap = 18,
        )
        put(
            com.google.android.material.progressindicator.LinearProgressIndicator(context).apply {
                isIndeterminate = false
                trackThickness = dp(4)
                trackCornerRadius = dp(2)
                trackColor = inset
                max = maxOf(1, enabledFriends.size)
                progress = enabledFriends.size - due.size
                setIndicatorColor(accent)
            },
            gap = 18,
        )
        fun info(a: String, b: String, c: String, d: String) {
            put(
                box(true).apply {
                    put(
                        box().apply {
                            line(a, 12, muted)
                            line(b, 15, if (a == "Remaining") accent else fg, true, 4)
                        },
                        1f,
                    )
                    put(
                        box().apply {
                            put(label(c, 12, muted).apply { gravity = Gravity.END })
                            put(label(d, 15, fg).apply { gravity = Gravity.END }, gap = 3)
                        },
                        1f,
                    )
                },
                gap = 10,
            )
        }
        val last = store.history().firstOrNull()?.runTime() ?: p.legacyTime("last_run")
        val next = listOf(SEND, RETRY).map { p.number("alarm_" + it) }.filter { it > 0 }.minOrNull()
        info(
            "Remaining",
            if (due.size == 1) "1 chat" else "${due.size} chats",
            "Last run",
            stamp(last) + "  ›",
        )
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
    if (Engine.progress.isNotEmpty()) body.note(Engine.progress.lineSequence().first())
    if (Engine.busy && !Engine.refreshing)
        body.button("Stop after this chat") { if (Engine.busy) Engine.stop = true else draw() }
    else if (enabledFriends.isEmpty()) body.button("Add a friend", true) { go(1) }
    else if (due.isEmpty()) body.button("See who got it", true) { runResults() }
    else {
        fun send(ids: Set<String>) {
            if (!ready()) return
            if (ids.isEmpty()) {
                tip("Choose at least one friend")
                return
            }
            val restore =
                if (p.flag("auto_restore", true)) " Eligible streaks may use a restore." else ""
            confirm(
                "Send to ${ids.size} chats?",
                "Check ${ids.size} chats and skip anyone already messaged today.$restore",
                "Send now",
            ) {
                execute(SEND, ids)
            }
        }
        body.button("Send now", true) { send(due.map { it.id }.toSet()) }
        body.put(
            textButton("Choose recipients") {
                val checked = BooleanArray(due.size)
                alert()
                    .setTitle("Choose chats")
                    .setMultiChoiceItems(due.map { it.title }.toTypedArray(), checked) { _, i, on ->
                        checked[i] = on
                    }
                    .setPositiveButton("Continue") { _, _ ->
                        send(due.filterIndexed { i, _ -> checked[i] }.map { it.id }.toSet())
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            },
            gap = 5,
        )
    }
    body.put(textButton("Daily automation", R.drawable.ic_clock) { automationSettings() }, gap = 4)
    if (p.flag("is_scheduled") && BackgroundStatus(this).needsReview)
        body.put(
            textButton("Review background settings", R.drawable.ic_battery) { automationSettings() }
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
