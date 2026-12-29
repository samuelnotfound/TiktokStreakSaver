package com.samuelnotfound.tiktokstreaksaver

import android.app.*
import android.os.Build
import android.text.format.DateFormat
import android.view.Gravity
import android.widget.EditText
import android.widget.NumberPicker

fun MainActivity.settings() {
    body.section("TikTok account")
    body.form {
        put(profileRow(false).apply { pad(0, 8) })
        action("Refresh profile", color = accent, icon = R.drawable.ic_refresh) {
            p.edit().remove("next_import").apply()
            lastCheck = 0
            refresh()
        }
        action("Sign out", color = accent, icon = R.drawable.ic_signout) { logout() }
    }
    body.section("Sending")
    body.form {
        action("Message", icon = R.drawable.ic_message) { messageOptions() }
        val choices = arrayOf("Mixed", "Friends first", "Groups first")
        val keys = listOf("mixed", "friends_first", "groups_first")
        val which = keys.indexOf(p.getString("chat_priority", "mixed")).coerceAtLeast(0)
        action("Chat order", choices[which], icon = R.drawable.ic_order) {
            alert()
                .setTitle("Chat order")
                .setSingleChoiceItems(choices, which) { dlg, i ->
                    p.edit().putString("chat_priority", keys[i]).apply()
                    dlg.dismiss()
                    draw()
                }
                .show()
        }
        option(
            "Continue after a failed chat",
            p.flag("skip_unreachable_users", true),
            icon = R.drawable.ic_skip,
        ) {
            p.edit().putBoolean("skip_unreachable_users", it).apply()
        }
        option("Skip message history", p.flag(SKIP_HISTORY), icon = R.drawable.ic_send) { on ->
            p.edit().putBoolean(SKIP_HISTORY, on).apply()
            Schedule.arm(this@settings)
            draw()
            if (!on) refresh(immediate = true)
        }
        put(label("By default, the app skips friends you’ve already messaged today. With this setting on, the app skips that check and sends the message anyway.", 13, muted).apply {
            setPaddingRelative(dp(35), 0, 0, dp(8))
        })
        option("Auto-restore streaks", p.flag("auto_restore", true), icon = R.drawable.ic_restore) {
            p.edit().putBoolean("auto_restore", it).apply()
        }
    }
    body.footer(
        "Auto-restore can use a limited TikTok restore for a friend during a send."
    )
    dailyAutomation()
    body.section("Evening check")
    if (p.flag(SKIP_HISTORY)) body.footer("Turn off Skip message history to check replies and quiet groups.")
    else eveningOptions()
    backgroundSettings()
    body.section("About")
    body.form {
        action("Privacy policy", icon = R.drawable.ic_privacy) { openProject("/blob/main/PRIVACY.md") }
        action("GitHub", color = accent, icon = R.drawable.ic_external) { openProject() }
        put(box(true).apply {
            minimumHeight = dp(58)
            put(symbol(R.drawable.ic_info, accent, 22))
            put(label("Version"), 1f, 13)
            put(label(packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(), 16, muted))
        })
    }
}

private fun MainActivity.eveningOptions() {
    body.form {
        action("Check time", clock(atMinute(p.eveningMinutes())), icon = R.drawable.ic_clock) {
            chooseTime(true)
        }
        option(
            "Remind me about missing replies",
            p.flag("evening_remind", true),
            icon = R.drawable.ic_moon,
        ) {
            p.edit().putBoolean("evening_remind", it).apply()
        }
        option("Message quiet groups", p.flag("quiet_groups", true), icon = R.drawable.ic_friends) {
            p.edit().putBoolean("quiet_groups", it).apply()
        }
        action("Check now", color = accent, icon = R.drawable.ic_check_circle) {
            confirm(
                "Check now?",
                "Check replies. Enabled quiet groups may get a message if group sending is on.",
                "Check now",
            ) {
                execute(CHECK)
            }
        }
    }
    body.footer("Checking now can send to enabled groups with no messages today.")
}

private fun MainActivity.dailyAutomation() {
    body.section("Daily automation")
    body.form {
        option("Scheduled runs", p.flag("is_scheduled"), icon = R.drawable.ic_bell) { on ->
            p.edit().putBoolean("is_scheduled", on).apply()
            rearm()
            if (
                on &&
                    Build.VERSION.SDK_INT >= 33 &&
                    !getSystemService(NotificationManager::class.java).areNotificationsEnabled()
            )
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 10)
        }
        option("Fixed daily time", p.flag("use_fixed_time"), icon = R.drawable.ic_timer) { on ->
            p.edit().putBoolean("use_fixed_time", on).apply()
            rearm()
        }
        if (p.flag("use_fixed_time"))
            action("Send time", clock(atMinute(p.dailyMinutes())), icon = R.drawable.ic_clock) {
                chooseTime(false)
            }
        else
            action(
                "Run interval",
                "${p.number("interval_hours",23)} h",
                icon = R.drawable.ic_repeat,
            ) {
                val picker =
                    NumberPicker(this@dailyAutomation).apply {
                        minValue = 1
                        maxValue = 23
                        value = p.number("interval_hours", 23).toInt()
                    }
                alert()
                    .setTitle("Hours between runs")
                    .setView(picker)
                    .setPositiveButton("Save") { _, _ ->
                        p.edit().putLong("interval_hours", picker.value.toLong()).apply()
                        rearm()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        option(
            "Send on low battery",
            p.flag("send_on_battery_low", true),
            icon = R.drawable.ic_power,
        ) { on ->
            p.edit().putBoolean("send_on_battery_low", on).apply()
            if (!on) getSystemService(android.app.job.JobScheduler::class.java).cancel(LOW_JOB)
        }
    }
    body.footer(
        "When scheduled runs are on, Android’s low-battery warning can trigger an early send to friends still due today."
    )
}

private fun MainActivity.messageOptions() {
    var randomize = p.flag("randomize_normal_messages")
    val message =
        EditText(this).apply {
            hint = "Streak message"
            setText(p.getString("message_text", DEFAULT))
            setTextColor(fg)
            setHintTextColor(muted)
            gravity = Gravity.START or Gravity.TOP
            minLines = 3
            maxLines = 8
            pad(12, 12)
            background = shape(inset, 16)
            isEnabled = !randomize
        }
    val form =
        box().apply {
            pad(22, 8)
            put(message)
            option("Randomize messages", randomize, icon = R.drawable.ic_shuffle) { on ->
                randomize = on
                message.isEnabled = !on
            }
            note("When enabled, each chat gets a message from the built-in list.")
        }
    val dialog =
        alert()
            .setTitle("Message")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val value = message.text.toString()
        if (!randomize && value.isBlank()) {
            message.error = "Write a message first"
            return@setOnClickListener
        }
        p.edit()
            .putString("message_text", value.ifBlank { DEFAULT })
            .putBoolean("randomize_normal_messages", randomize)
            .apply()
        dialog.dismiss()
    }
}

fun MainActivity.rearm() {
    Schedule.arm(this, true)
    draw()
}

fun MainActivity.chooseTime(evening: Boolean) {
    val value = if (evening) p.eveningMinutes() else p.dailyMinutes()
    TimePickerDialog(
            this,
            { _, h, m ->
                val e = p.edit()
                if (evening) e.putLong("evening_minutes", h * 60L + m)
                else
                    e.putLong("fixed_time_hour", h.toLong())
                        .putLong("fixed_time_minute", m.toLong())
                e.apply()
                rearm()
            },
            value / 60,
            value % 60,
            DateFormat.is24HourFormat(this),
        )
        .show()
}
