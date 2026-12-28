package com.jon2g.tiktokstreaksaver

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import android.text.format.DateFormat
import android.view.Gravity
import android.widget.EditText
import android.widget.NumberPicker

fun MainActivity.settings() {
    body.section("TikTok account")
    body.form {
        put(profileRow(false).apply { pad(0, 8) })
        action("Refresh profile", color = accent) {
            p.edit().remove("next_import").apply()
            lastCheck = 0
            refresh()
        }
        action("Sign out", color = accent) { logout() }
    }
    body.section("Sending")
    body.form {
        action("Message") { messageOptions() }
        val choices = arrayOf("Mixed", "Friends first", "Groups first")
        val keys = listOf("mixed", "friends_first", "groups_first")
        val which = keys.indexOf(p.getString("chat_priority", "mixed")).coerceAtLeast(0)
        action("Chat order", choices[which]) {
            alert()
                .setTitle("Chat order")
                .setSingleChoiceItems(choices, which) { dlg, i ->
                    p.edit().putString("chat_priority", keys[i]).apply()
                    dlg.dismiss()
                    draw()
                }
                .show()
        }
        option("Continue after a failed chat", p.flag("skip_unreachable_users", true)) {
            p.edit().putBoolean("skip_unreachable_users", it).apply()
        }
    }
    body.form {
        option("Auto-restore streaks", p.flag("auto_restore", true)) {
            p.edit().putBoolean("auto_restore", it).apply()
        }
    }
    body.footer(
        "May use a limited TikTok restore for an eligible friend during a send. Groups are excluded."
    )
    body.section("Evening check")
    body.form {
        option("Remind me about missing replies", p.flag("evening_remind", true)) {
            p.edit().putBoolean("evening_remind", it).apply()
        }
        option("Message quiet groups", p.flag("quiet_groups", true)) {
            p.edit().putBoolean("quiet_groups", it).apply()
        }
        action("Check now", color = accent) {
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
    body.form {
        action("Daily automation") { automationSettings() }
        action("Privacy policy") { privacy() }
        action("GitHub", color = accent) {
            runCatching {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://github.com/Jon2G/TiktokStreakSaver"),
                    )
                )
            }
        }
        put(
            box(true).apply {
                minimumHeight = dp(48)
                put(label("Version"), 1f)
                put(
                    label(
                        packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(),
                        16,
                        muted,
                    )
                )
            }
        )
    }
}

fun MainActivity.dailyAutomation() {
    body.form {
        option("Scheduled runs", p.flag("is_scheduled")) { on ->
            p.edit().putBoolean("is_scheduled", on).apply()
            rearm()
            if (
                on &&
                    Build.VERSION.SDK_INT >= 33 &&
                    !getSystemService(NotificationManager::class.java).areNotificationsEnabled()
            )
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 10)
        }
        option("Fixed daily time", p.flag("use_fixed_time")) { on ->
            p.edit().putBoolean("use_fixed_time", on).apply()
            rearm()
        }
        if (p.flag("use_fixed_time"))
            action("Send time", clock(atMinute(p.dailyMinutes()))) { chooseTime(false) }
        else
            action("Run interval", "${p.number("interval_hours",23)} h") {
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
        option("Send on low battery", p.flag("send_on_battery_low", true)) { on ->
            p.edit().putBoolean("send_on_battery_low", on).apply()
            if (!on) getSystemService(android.app.job.JobScheduler::class.java).cancel(LOW_JOB)
        }
    }
    body.footer(
        "When scheduled runs are on, Android’s low-battery warning can trigger an early send to friends still due today."
    )
    body.section("Evening check")
    body.form { action("Check time", clock(atMinute(p.eveningMinutes()))) { chooseTime(true) } }
    backgroundSettings()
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
            option("Randomize messages", randomize) { on ->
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
