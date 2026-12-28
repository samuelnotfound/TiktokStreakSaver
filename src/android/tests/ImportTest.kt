package com.jon2g.tiktokstreaksaver

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.json.*

private fun memory(): SharedPreferences {
    val data = mutableMapOf<String, Any>()
    val preferences = SharedPreferences::class.java
    val editor = SharedPreferences.Editor::class.java
    val e =
        Proxy.newProxyInstance(editor.classLoader, arrayOf(editor)) { obj, m, args ->
            when (m.name) {
                "apply" -> null
                "commit" -> true
                "remove" -> {
                    data.remove(args[0])
                    obj
                }
                else -> {
                    check(m.name.startsWith("put"))
                    data[args[0] as String] = args[1]
                    obj
                }
            }
        }
    return Proxy.newProxyInstance(preferences.classLoader, arrayOf(preferences)) { _, m, args ->
        when (m.name) {
            "getAll" -> data
            "edit" -> e
            else -> data[args[0]] ?: args[1]
        }
    } as SharedPreferences
}

fun main() {
    val p = memory()
    val first = 100_000L
    p.edit().putLong("alarm_" + SEND, first).putLong("interval_hours", 1).apply()
    check(!p.claimAlarm(SEND, first))
    p.edit().putBoolean("is_scheduled", true).apply()
    check(!p.claimAlarm(SEND, first - 120))
    check(p.claimAlarm(SEND, first))
    check(!p.claimAlarm(SEND, first))
    check(p.nextInterval(first + 10) == first + 3600)
    println("Single delivery and interval scheduling passed.")
    val db = Store(p)
    fun entry(id: Int, user: String, end: Long = now() + 3600) =
        JSONObject()
            .put("id", id.toString())
            .put("username", user)
            .put("name", "Test")
            .put("days", 14)
            .put("end", end)
            .put("active", now() + 120)
            .put("remaining", 2)
    val data =
        JSONObject()
            .put("available", true)
            .put(
                "friends",
                JSONArray(listOf(entry(12, "river"), entry(13, "avery"), entry(14, "old", 1))),
            )
    fun merge(manual: Boolean) {
        db.merge(data, db.friends(), manual)
    }
    check(p.flag("auto_restore", true))
    p.edit()
        .putBoolean("auto_restore", false)
        .putBoolean("excluded_streak_12", true)
        .putBoolean("excluded_streak_handle_avery", true)
        .putBoolean("excluded_streak_14", true)
        .apply()
    merge(false)
    check(db.friends().isEmpty())
    merge(true)
    val saved = db.friends()
    check(saved.size == 2 && saved.all { it.live && it.enabled && it.optInt("remaining") == 2 })
    check(
        p.flag("excluded_streak_14") &&
            !p.flag("excluded_streak_12") &&
            !p.flag("excluded_streak_handle_avery")
    )
    saved[0].put("IsEnabled", false).put("DisplayName", "Favorite").put("mine", now())
    db.save(saved)
    merge(true)
    val result = db.friends()
    check(
        result.size == 2 && !result[0].enabled && result[0].title == "Favorite" && result[0].covered
    )
    check(!p.flag("auto_restore", true))
    db.save(emptyList())
    p.edit().putBoolean("excluded_streak_12", true).putBoolean("excluded_streak_13", true).apply()
    merge(false)
    check(db.friends().isEmpty())
    merge(true)
    val readded = db.friends()
    check(readded.size == 2)
    readded[1].put("TikTokId", "77")
    db.save(readded)
    merge(true)
    check(db.friends()[1].peer == "77" && db.friends().size == 2)
    val group = friend("Weekend", "Weekend", true).put("last", now())
    check(group.covered && !group.restorable)
    val expired = entry(15, "test", now() - 10).put("TikTokId", "15").put("until", now() + 90)
    check(expired.restorable)
    check(!expired.put("remaining", 0).restorable)
    check(!expired.put("remaining", -1).restorable)
    val chat = friend("river", "River", false)
    fun label() = chat.subtitle({ "1:44 AM" }, { "Yesterday" })
    check(label() == "Activity unavailable")
    chat.put("mine", now())
    check(label() == "Waiting for a reply")
    chat.put("theirs", now())
    check(label() == "Replied 1:44 AM")
    check(group.subtitle({ "" }, { "" }) == "Active today")
    println("Reply labels passed.")
    println("Re-import, saved settings, account checks, daily skips and restore limits passed.")
}
