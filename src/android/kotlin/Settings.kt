package com.jon2g.tiktokstreaksaver

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.NumberPicker
import org.json.JSONObject

fun MainActivity.settings() {
    body.section("TikTok account")
    body.card {
        val a = JSONObject(p.getString("profile", "{}") ?: "{}")
        put(
            profileRow(
                a,
                a.str("name").ifBlank { a.str("username").ifBlank { "TikTok account" } },
                a.str("username"),
                false,
            )
        )
        rule()
        action("Refresh profile", color = accent) {
            p.edit().remove("next_import").apply()
            lastCheck = 0
            refresh()
        }
        action("Sign out", color = accent) { logout() }
    }
    body.section("Sending")
    body.card {
        action("Streak message") { go(0) }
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
    body.card {
        option("Auto-restore streaks", p.flag("auto_restore", true)) {
            p.edit().putBoolean("auto_restore", it).apply()
        }
        note("A daily run can spend a restore on an eligible friendship. Groups are excluded.")
    }
    body.section("Evening check")
    body.card {
        option("Remind me about missing replies", p.flag("evening_remind", true)) {
            p.edit().putBoolean("evening_remind", it).apply()
        }
        option("Message quiet groups", p.flag("quiet_groups", true)) {
            p.edit().putBoolean("quiet_groups", it).apply()
        }
        action("Check time", clock(atMinute(p.eveningMinutes()))) { chooseTime(true) }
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
    body.section("Daily automation")
    body.card {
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
                    NumberPicker(this@settings).apply {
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
        if (
            Build.VERSION.SDK_INT >= 31 &&
                !getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        ) {
            action("Allow exact alarms", color = accent) {
                runCatching {
                    startActivity(
                        Intent(
                            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:" + packageName),
                        )
                    )
                }
            }
            note(
                "Without this permission, Android chooses when to start a check after the selected time."
            )
        }
    }
    body.card {
        action("Privacy policy") { privacy() }
        action("GitHub") {
            runCatching {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://github.com/Jon2G/TiktokStreakSaver"),
                    )
                )
            }
        }
        note("Version " + packageManager.getPackageInfo(packageName, 0).versionName)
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
