package com.samuelnotfound.tiktokstreaksaver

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
            "contains" -> data.containsKey(args[0])
            "edit" -> e
            else -> data[args[0]] ?: args[1]
        }
    } as SharedPreferences
}

private fun recoveryTests() {
    val start = midnight()
    val at = start + 8 * 3600
    val a = friend("alpha", "", false).put("TikTokId", "111")
    val b = friend("beta", "", false).put("TikTokId", "222")
    val c = friend("friends", "friends", true)
    val d = friend("delta", "", false)
    val rows = listOf(a, b, c, d)
    fun prefs() = memory().apply {
        edit().putBoolean("is_scheduled", true).putLong("alarm_" + SEND, at).apply()
    }
    val state = prefs()
    state.edit().putString("route_" + SEND, "FAILED").putLong("low_job_failed", start).apply()
    check(state.schedulingIssues() == listOf(RunIssue.REGISTRATION, RunIssue.LOW_POWER))
    check(state.nextRegisteredRun() == null && state.recoveryLabel(false) == "Ready")
    state.edit().putString("route_" + SEND, "JOB").putBoolean("send_on_battery_low", false).apply()
    check(state.schedulingIssues().isEmpty() && state.nextRegisteredRun() == at)
    val firstJob = recoverySlot(emptySet())
    val secondJob = recoverySlot(setOf(firstJob))
    check(firstJob != secondJob && recoverySlot(setOf(secondJob)) == firstJob)
    val firstAttempt = state.claimWork(SEND, at)!!
    check(firstAttempt.bind(state, rows))
    val backup = state.claimWork(RECOVER, at + 600, firstAttempt.token)!!
    state.edit().putBoolean("recovery_failed", true).apply()
    check(state.schedulingIssues() == listOf(RunIssue.RECOVERY))
    check(state.recoveryLabel(false) == "Unavailable")
    check(backup.completed(state, a.id, false))
    val again = state.claimWork(RECOVER, at + 1200, backup.token)!!
    check(again.select(rows, state) == setOf(b.id, c.id, d.id))
    state.clearWork()
    check(!again.valid(state) && state.claimWork(RECOVER, at + 1800, again.token) == null)
    check(state.schedulingIssues().isEmpty())
    println("Scheduling warnings, repeated recovery and cancellation passed.")

    val p = prefs()
    val running = checkNotNull(p.claimWork(SEND, at))
    check(!running.resumed && p.savedWork()?.remaining == null)
    check(p.claimWork(SEND, at) == null)
    check(running.bind(p, rows))
    check(running.completed(p, a.id, false))
    check(running.completed(p, b.id, true))
    check(running.completed(p, c.id, false))
    check(p.savedWork()?.remaining == 2)
    val extra = friend("new", "", false)
    check(p.savedWork()!!.select(rows + extra, p) == setOf(b.id, d.id))
    // Process dies between submitting and receiving confirmation.
    p.edit().putLong("hold_" + b.id, start + 1).apply()
    val pending = p.savedWork()!!
    check(pending.select(rows, p) == setOf(d.id))
    check(p.waitForRecovery(pending, offline = false, interrupted = true, at = at))
    check(p.claimWork(RECOVER, at, pending.token) == null)
    check(p.claimWork(RECOVER, at + 62, "stale") == null)
    val resumed = checkNotNull(p.claimWork(RECOVER, at + 62, pending.token))
    check(resumed.resumed && !running.valid(p) && !running.completed(p, d.id, false))
    check(!p.waitForRecovery(running, true, true, at))
    check(p.claimWork(RETRY, at + 3600) == null)
    check(resumed.select(rows, p) == setOf(d.id))
    val changed = JSONObject(d.toString()).put("Username", "changed")
    check(resumed.select(listOf(changed), p)!!.isEmpty())
    check(resumed.select(listOf(JSONObject(d.toString()).put("IsEnabled", false)), p)!!.isEmpty())
    check(!resumed.bind(p, listOf(extra)))
    check(resumed.bind(p, listOf(d)) && resumed.completed(p, d.id, false))
    check(p.savedWork() == null && p.claimWork(RECOVER, at + 61, resumed.token) == null)
    println("Restart resumes only the unfinished queue. Sent, held, changed and newly added chats stay out.")

    val network = prefs()
    var ticket = network.claimWork(SEND, at)!!
    check(network.waitForRecovery(ticket, true, false, at))
    check(network.number("alarm_" + RETRY) == at + 3600)
    check(network.recoveryLabel(false) == "Waiting for internet")
    ticket = network.claimWork(RECOVER, at + 10, ticket.token)!!
    check(network.retryCount() == 1L && network.number("alarm_" + RETRY) == 0L)
    check(network.waitForRecovery(ticket, true, false, at + 11))
    check(network.claimWork(RECOVER, at + 12, ticket.token) == null)
    ticket = network.claimWork(RECOVER, at + 1811, ticket.token)!!
    check(network.waitForRecovery(ticket, false, false, at + 1812))
    check(network.recoveryLabel(false) == "Retry scheduled")
    check(network.claimWork(RETRY, at + 1820) == null)
    ticket = network.claimWork(RETRY, at + 5412)!!
    check(network.retryCount() == 3L)
    check(!network.waitForRecovery(ticket, true, false, at + 5413))
    check(network.savedWork() == null)
    println("Reconnect beats the hourly fallback, obeys the 30-minute throttle and shares the daily retry limit.")

    val low = prefs()
    val early = low.claimWork(LOW_BATTERY, at, low = listOf(b))!!
    check(low.savedWork()!!.select(rows, low) == setOf(b.id))
    check(!low.waitForRecovery(early, false, false, nextMidnight(start) - 10))
    check(low.number("alarm_" + SEND) == at && low.savedWork() == null)
    check(low.claimWork(LOW_BATTERY, at, low = listOf(b)) == null)
    for (flag in listOf("auth_required", "is_scheduled")) {
        val state = prefs()
        val old = state.claimWork(SEND, at)!!
        state.edit().putBoolean(flag, flag == "auth_required").apply()
        check(!old.valid(state) && state.savedWork() == null && state.claimWork(RECOVER, at, old.token) == null)
    }
    val stale = prefs()
    val original = stale.claimWork(SEND, at)!!
    val record = JSONObject(stale.getString("scheduled_work", null)!!).put("day", start - 86400)
    stale.edit().putString("scheduled_work", record.toString()).apply()
    check(stale.savedWork() == null)
    stale.edit().putString("scheduled_work", "malformed").apply()
    check(stale.savedWork() == null)
    stale.clearWork()
    check(!original.valid(stale))
    println("User cancellation, logout, stale dates, low battery and damaged recovery records passed.")
}

fun main() {
    check(sessionID("lang=en; sessionid=sample; region=a") == sessionID("sessionid=sample; region=b"))
    check(sessionID("sessionid=one; sessionid=two") == null)
    check(sessionID("sessionid=one; sessionid=") == null)
    check(sessionID("sessionid=") == null && sessionID(null) == null)
    check(sessionID("sessionid=one") != sessionID("sessionid=two"))
    recoveryTests()
    val scheduling = memory()
    check(scheduling.flag("enhanced_scheduling", true))
    for (enhanced in listOf(false, true)) for (exact in listOf(false, true)) {
        val attempts = mutableListOf<AlarmRoute>()
        val route = alarmRoute(enhanced, exact) { attempts.add(it); it != AlarmRoute.CLOCK }
        check((AlarmRoute.CLOCK in attempts) == (enhanced && exact))
        check(route == if (exact) AlarmRoute.EXACT else AlarmRoute.JOB)
        check(attempts.none { it == AlarmRoute.EXACT && !exact })
    }
    check(alarmRoute(true, true) { true } == AlarmRoute.CLOCK)
    check(alarmRoute(true, true) { it == AlarmRoute.JOB } == AlarmRoute.JOB)
    check(alarmRoute(true, true) { false } == AlarmRoute.FAILED)
    scheduling.edit().putLong("alarm_" + SEND, 100).putString("route_" + SEND, "FAILED").apply()
    check(scheduling.nextRegisteredRun() == null)
    println("Enhanced scheduling defaults, opt-out, fallback and failure reporting passed.")
    for (bits in 0 until 32) {
        val issues = runIssues(
            restricted = bits and 1 != 0, optimized = bits and 2 != 0, saver = bits and 4 != 0,
            exact = bits and 8 == 0, notifications = bits and 16 == 0,
        )
        check(issues.size == bits.countOneBits())
        check((RunIssue.RESTRICTED in issues) == (bits and 1 != 0))
        check((RunIssue.OPTIMIZED in issues) == (bits and 2 != 0))
        check((RunIssue.SAVER in issues) == (bits and 4 != 0))
        check((RunIssue.ALARMS in issues) == (bits and 8 != 0))
        check((RunIssue.ALERTS in issues) == (bits and 16 != 0))
    }
    println("All 32 combinations of power, background, alarm and notification settings passed.")
    val root = kotlin.io.path.createTempDirectory("streak-photos").toFile()
    try {
        val first = PhotoFiles(root)
        val picture = byteArrayOf(42, 63)
        first.write("12", picture)
        val restarted = PhotoFiles(root)
        check(restarted.read("12").contentEquals(picture))
        check(restarted.read("13") == null)
        restarted.write("12", byteArrayOf())
        restarted.write("12", ByteArray(262145))
        check(restarted.read("12").contentEquals(picture))
        restarted.write("../outside", picture)
        check(!java.io.File(root, "outside.jpg").exists())
        restarted.write("12", byteArrayOf(5))
        check(restarted.read("12").contentEquals(byteArrayOf(5)))
        restarted.write("13", picture)
        restarted.remove("12")
        check(restarted.read("12") == null && restarted.read("13").contentEquals(picture))
        restarted.clear()
        check(PhotoFiles(root).read("13") == null)
        println("Photo persistence, replacements, ID isolation, removal and sign-out passed.")
    } finally {
        root.deleteRecursively()
    }
    for ((days, rgb) in listOf(
        3 to 0xff9500, 29 to 0xff9500, 30 to 0xff4b2b, 99 to 0xff4b2b,
        100 to 0xff3d8b, 199 to 0xff3d8b, 200 to 0xa45cff, 299 to 0xa45cff,
        300 to 0x2f9bff, 1000 to 0x2f9bff,
    )) {
        check(flameColor(days, false) == (0xff000000.toInt() or rgb))
        check(flameColor(days, true) == 0xff8b8f96.toInt())
    }
    println("Flame color tiers and fading overrides passed.")
    val manualStore = Store(memory())
    val found = JSONObject().put("id", "1234").put("name", "Sam").put("username", "sam")
        .put("avatar", "https://example.test/face.jpg")
    check(manualStore.addChat("Sam", false, true, found))
    val added = manualStore.friends().single()
    check(added.listName == "Sam" && added.peer == "1234" && added.avatar.endsWith("/face.jpg"))
    check(!manualStore.addChat("other", false, true, found))
    check(!manualStore.addChat("alias", false, true, JSONObject(found.toString()).put("username", "alias")))
    added.put("accepted", now()).put("mine", now())
    check(!added.live && added.sent && added.todayAction == "Accepted by TikTok today")
    check(!added.inRecipientPicker && added.optLong("verifiedMine") == 0L)
    check(DeliveryOutcome.summary(listOf(DeliveryOutcome.ACCEPTED)) == "1 accepted by TikTok")
    for (mode in listOf(SEND, LOW_BATTERY, RETRY)) {
        check(prepareMode(mode, false) == 2)
        check(prepareMode(mode, true) != 3)
    }
    check(prepareMode(RESTORE, false) == 3)
    check(prepareMode(ACTIVITY, false) == 1)
    println("Manual lookup, duplicate identities, non-streak receipts and send checks passed.")
    val today = midnight()
    check(parseTime("2026-12-10T17:38:00.1234567+08:00") == parseTime("2026-12-10T09:38:00Z"))
    check(parseTime("2026-12-10T17:38:00+08:00") != null)
    check(parseTime("2026-02-30T17:38:00Z") == null && parseTime("2026-12-10T17:38:00BAD") == null)
    val badge = friend("first", "", false).put("mine", now()).put("verifiedMine", today - 1)
    check(badge.todayAction == null)
    val confirmed = now()
    badge.put("restored", today - 1).put("verifiedMine", confirmed).put("mine", confirmed)
    check(badge.todayAction == "Message sent today")
    badge.recordRestore(confirmed, false, 0)
    check(badge.todayAction == "Sent and restored today" && badge.sent)
    badge.recordRestore(confirmed, true, 0)
    check(badge.todayAction == "Streak restored today" && !badge.sent)
    badge.put("mine", nextMidnight(today))
    check(!badge.sent)
    badge.put("LastReply", now()).put("remaining", 2).put("avatar","old").put("days", 8)
    check(!badge.changeTarget("FIRST") && badge.restoredToday)
    check(badge.changeTarget("second") && !badge.restoredToday && badge.avatar.isBlank())
    check(!badge.has("LastReply") && !badge.has("remaining") && !badge.has("days"))
    badge.put("TikTokId", "123")
    check(!badge.changeTarget("third") && badge.handle == "second")
    println("Daily checks distinguish a confirmed send, a restore and an unverified timestamp.")
    val tomorrow = nextMidnight(today)
    check(nextCheckDelayMs(tomorrow * 1000 - 125, today) == 125L)
    check(nextCheckDelayMs(today * 1000, today) == 30_000L)
    check(refreshDue(today - 1, today, today, false))
    check(!refreshDue(today, today + 1, today, false))
    check(refreshDue(today, today + 1, today, true))
    check(restoreOutcome("ok") == "Streak restored")
    check(restoreOutcome("ineligible").contains("eligible"))
    check(restoreOutcome("network").contains("No restore was requested"))
    check(restoreOutcome("unconfirmed").contains("not confirmed"))
    check(restoreOutcome(null).contains("not confirmed"))
    println("Midnight and pull bypass throttling. Restore results distinguish unconfirmed attempts.")
    for (size in listOf(0, 320, 607, 1080, 2400)) {
        for (zoom in LoginZoom.MIN..LoginZoom.MAX step LoginZoom.STEP) {
            val measured = LoginZoom.viewport(size, zoom)
            check(measured * zoom >= size * 100 && (measured - 1) * zoom < size * 100)
        }
    }
    check(LoginZoom.viewport(360, 50) == 720 && LoginZoom.viewport(360, 100) == 360)
    println("Login viewport fills the available screen at every zoom level.")
    val streaks = (1..12).map { id ->
        friend("friend$id", "", false).put("days", 8).put("end", now() + 3600)
            .put("active", if (id == 1) now() - 1 else now() + 1800)
            .put("checked", now()).put("completeDay", true)
            .put("verifiedMine", now()).put("theirs", if (id <= 6) now() else 0L)
    }
    check(dailyProgress(streaks) == DailyProgress(12, 11, 1))
    val restoreOnly = friend("restorable", "", false).put("TikTokId", "13")
        .put("days", 18).put("end", now() - 60).put("until", now() + 600)
        .put("remaining", 1).put("mine", now())
    check(!restoreOnly.inRecipientPicker && restoreOnly.needsChat(SEND, emptySet(), true))
    check(!restoreOnly.needsChat(SEND, emptySet(), false))
    val selected = setOf(streaks.last().id)
    for (mode in listOf(READ, IMPORT, PULL)) {
        check(streaks.none { it.needsChat(mode, emptySet(), true) || it.needsChat(mode, selected, true) })
    }
    check(dailyProgress(listOf(restoreOnly)) == DailyProgress(1, 0, 1))
    check(streaks.none { it.needsChat(SEND, emptySet(), true) })
    streaks.first().put("verifiedMine", 0)
    check(streaks.none { it.needsChat(ACTIVITY, emptySet(), true) })
    check(streaks.filter { it.needsChat(ACTIVITY, selected, true) } == listOf(streaks.last()))
    val plain = friend("plain", "", false)
    for (mode in listOf(SEND, LOW_BATTERY, RETRY)) {
        check(streaks.filter { it.needsChat(mode, emptySet(), true) } == listOf(streaks.first()))
        check(streaks.none { it.needsChat(mode, selected, true) })
        check(plain.needsChat(mode, emptySet(), true))
        check(!JSONObject(plain.toString()).put("mine", now()).needsChat(mode, emptySet(), true))
    }
    streaks.first().put("verifiedMine", now())
    check(streaks.first().todayLabel == "Sent")
    check(!JSONObject(restoreOnly.toString()).put("mine", 0).put("restored", now()).needsChat(SEND, emptySet(), true))
    check(streaks.drop(1).all { it.todayLabel == null })
    check(JSONObject(streaks.first().toString()).put("IsEnabled", false).todayLabel == null)
    check(friend("new", "", false).put("restored", now()).todayLabel == "Restored")
    println("12 refreshed friends, zero history reads. Only the fading chat needs a send check.")
    // After midnight only the restored chat is bright. The other eleven have no messages.
    val afterMidnight = streaks.mapIndexed { i, row ->
        JSONObject(row.toString()).put("active", if (i == 0) now() + 1800 else now() - 1)
            .put("verifiedMine", if (i == 0) now() else today - 1).put("theirs", 0)
    }
    check(dailyProgress(afterMidnight) == DailyProgress(12, 1, 11))
    afterMidnight[1].put("active", now() + 1800)
    check(dailyProgress(afterMidnight) == DailyProgress(12, 2, 10))
    streaks[6].put("completeDay", false)
    streaks[7].put("readIssue", "network")
    streaks[8].put("mine", now()).remove("verifiedMine")
    streaks[9].put("verifiedMine", midnight() - 1)
    streaks[10].put("IsGroup", true)
    streaks[11].put("end", now() - 1)
    // Missing history for a bright flame should not be treated as a failed refresh.
    check(dailyProgress(streaks) == DailyProgress(10, 9, 1))
    val grayChats = (1..5).map { n ->
        friend("test$n", "", false).put("days", 9).put("end", now() + 3600).put("active", now() - 1)
            .put("TikTokId", n.toString()).put("checked", now()).put("verifiedMine", now()).put("completeDay", n <= 3)
    }
    check(grayChats.all { it.live && !it.activeStreak })
    check(dailyProgress(grayChats) == DailyProgress(5, 0, 5))
    check(grayChats.none { it.needsChat(SEND, emptySet(), true) })
    val partialRead = "ok|4|test4|${now()}|0|${now()}|9|1|4000000000|0|1||0".split('|')
    val fresh = "ok|4|test4|0|${now()}|${now()}|9|1|4000000000|0|1||1".split('|')
    check(!retryPartialRead(READ, grayChats[3], partialRead, midnight()))
    check(!retryPartialRead(READ, grayChats[4], partialRead, midnight()))
    for (mode in listOf(SEND, RESTORE, LOW_BATTERY, RETRY))
        check(!retryPartialRead(mode, grayChats[3], partialRead, midnight()))
    val combined = combineActivity(partialRead, fresh)
    check(combined[3] == partialRead[3] && combined[4] == fresh[4] && combined[12] == "1")
    check(combineActivity(partialRead, listOf("network")) == partialRead)
    check(combineActivity(partialRead, listOf("membership")) == listOf("membership"))
    grayChats[3].put("theirs", now())
    grayChats[4].put("completeDay", true)
    check(dailyProgress(grayChats) == DailyProgress(5, 0, 5))
    println("Home counts every gray flame independently of messages and pending checks.")
    val retries = PhotoRetries()
    check(retries.claim("1", "expired", 10))
    check(!retries.claim("1", "expired", 11))
    check(retries.claim("1", "expired", 310))
    check(retries.claim("1", "replacement", 311))
    retries.clear()
    check(retries.claim("1", "replacement", 312))
    checkPublicProfiles()
    checkAddDuringRefresh()
    check(!isRunAlarm("evening") && !isRunAlarm("unknown"))
    check(isRunAlarm(SEND) && isRunAlarm(RETRY))
    check(readOnlyCheck(READ) && readOnlyCheck(IMPORT))
    for (mode in listOf(READ, IMPORT, PULL, ACTIVITY)) {
        check(retryPrivateRead(mode, false, "inbox"))
        check(retryPrivateRead(mode, false, "incomplete"))
        check(!retryPrivateRead(mode, true, "inbox"))
        for (reason in
            listOf("ok", "login", "rejected", "membership", "account", "ambiguous")) check(
            !retryPrivateRead(mode, false, reason)
        )
    }
    for (mode in listOf(SEND, RETRY, LOW_BATTERY, RESTORE)) {
        check(!readOnlyCheck(mode) && !retryPrivateRead(mode, false, "inbox"))
    }
    println("Refresh checks can recover read-only activity without retrying writes.")
    val blocked = DeliveryOutcome.failure("inbox", false)
    check(DeliveryOutcome.summary(List(4) { blocked }) == "4 failed")
    check(DeliveryOutcome.failure("unconfirmed", false) == DeliveryOutcome.HELD)
    check(DeliveryOutcome.failure("rejected", true) == DeliveryOutcome.REJECTED)
    check(
        DeliveryOutcome.summary(
            listOf(blocked, DeliveryOutcome.CONFIRMED, DeliveryOutcome.failure("unconfirmed", true))
        ) == "✓ 1 message sent\n1 failed\n1 send unconfirmed"
    )
    val activeOnly = List(12) { DeliveryOutcome.ACTIVE }
    check(DeliveryOutcome.summary(activeOnly) == "🔥 12 streaks active. Nothing to send.")
    val mixed = activeOnly.take(3) + List(6) { DeliveryOutcome.CONFIRMED } + List(3) { DeliveryOutcome.ALREADY_SENT }
    check(DeliveryOutcome.summary(mixed) == "🔥 3 active streaks skipped\n✓ 6 messages sent\n↗ 3 already messaged today")
    check(DeliveryOutcome.summary(listOf(DeliveryOutcome.RESTORED)) == "↻ 1 streak restored")
    check(DeliveryOutcome.summary(listOf(DeliveryOutcome.HELD)) == "1 on hold after an unconfirmed send")
    check(DeliveryOutcome.summary(emptyList(), stopped = 6 to 12) == "Run stopped. 6 of 12 chats checked.")
    check(DeliveryOutcome.summary(emptyList(), login = true) == "Log in to TikTok again to continue.")
    check(DeliveryOutcome.summary(emptyList(), network = true) == "Couldn’t reach TikTok.")
    val previouslySent = friend("done", "", false).put("mine", now())
    val bright = friend("bright", "", false).put("days", 8).put("end", now()+3600).put("active", now()+1800)
    val disabledFriend = friend("off", "", false).put("mine", now()).put("IsEnabled", false)
    val scopeRows = listOf(previouslySent, bright, disabledFriend, restoreOnly)
    val queued = setOf(restoreOnly.id)
    check(skippedOutcomes(scopeRows, queued, null) == listOf(DeliveryOutcome.ALREADY_SENT, DeliveryOutcome.ACTIVE))
    check(skippedOutcomes(scopeRows, queued, setOf(bright.id)) == listOf(DeliveryOutcome.ACTIVE))
    check(skippedOutcomes(scopeRows, queued, queued).isEmpty())
    println("Run summaries, selected recipients, held sends and stopped checks passed.")
    val p = memory()
    val first = 100_000L
    p.edit().putLong("alarm_" + SEND, first).putLong("interval_hours", 1).apply()
    check(p.claimWork(SEND, first) == null)
    p.initializeSchedule()
    check(p.flag("is_scheduled"))
    p.edit().putBoolean("is_scheduled", false).apply()
    p.initializeSchedule()
    check(!p.flag("is_scheduled"))
    p.edit().putBoolean("is_scheduled", true).apply()
    p.edit().putLong("alarm_evening", first).apply()
    check(p.claimWork("evening", first) == null)
    check(p.claimWork(SEND, first - 120) == null)
    check(p.claimWork(SEND, first) != null)
    check(p.claimWork(SEND, first) == null)
    check(p.nextInterval(first + 10) == first + 3600)
    println("Single delivery, retired alarm rejection and interval scheduling passed.")
    val imageStore = Store(memory())
    val linked = friend("river", "", false).put("TikTokId", "765").put("avatar", "expired")
    imageStore.save(listOf(linked))
    val snapshot = imageStore.friends()
    val image = JSONObject().put("id", "765").put("username", "river").put("avatar", "fresh").put("name", "River")
    check(imageStore.updatePublicProfile(linked.id, "river", image))
    imageStore.saveCheck(snapshot)
    check(imageStore.friends().single().avatar == "fresh")
    println("New picture survives an in-flight message check.")
    val db = Store(p)
    fun updateProfile(id: String, avatar: String): String {
        val profile = JSONObject().put("id", id).put("avatar", avatar)
        db.merge(JSONObject().put("account", profile), mutableListOf())
        return JSONObject(p.getString("profile", "{}")!!).str("avatar")
    }
    check(updateProfile("42", "picture-a") == "picture-a")
    check(updateProfile("42", "") == "picture-a")
    check(updateProfile("42", "picture-b") == "picture-b")
    check(updateProfile("43", "").isEmpty())
    println("Profile photos survive partial refreshes and stay bound to one account.")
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
    saved[0].put("SavedDm", "verified-chat")
    db.save(saved)
    merge(true)
    val result = db.friends()
    check(result[0].str("SavedDm") == "verified-chat")
    check(!result[0].discardInvalidDm("network"))
    check(result[0].discardInvalidDm("rejected") && result[0].str("SavedDm").isEmpty())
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
    check(readded.all { it.str("SavedDm").isEmpty() })
    check(readded.size == 2)
    readded[1].put("TikTokId", "77")
    db.save(readded)
    merge(true)
    check(db.friends()[1].peer == "77" && db.friends().size == 2)
    val group = friend("Weekend", "Weekend", true).put("last", now())
    check(!group.covered && !group.restorable && group.inRecipientPicker)
    val expired = entry(15, "test", now() - 10).put("TikTokId", "15").put("until", now() + 90)
    check(expired.restorable)
    check(!expired.put("remaining", 0).restorable)
    check(!expired.put("remaining", -1).restorable)
    val chat = friend("river", "River", false)
    check(chat.listName == "River" && chat.restoreLabel.isEmpty())
    check(friend("hidden_handle", "", false).listName == "@hidden_handle")
    check(chat.put("remaining", 0).restoreLabel == "0 restores left")
    check(chat.put("remaining", 1).restoreLabel == "1 restore left")
    check(chat.put("remaining", 2).restoreLabel == "2 restores left")
    check(group.put("remaining", 2).restoreLabel.isEmpty())
    fun label() = chat.subtitle({ "1:44 AM" }, { "Yesterday" })
    check(label().isEmpty())
    chat.put("checked", now())
    check(label() == "Activity hasn’t updated yet")
    chat.put("completeDay", true)
    check(label() == "No messages today")
    chat.remove("checked")
    chat.put("readIssue", "Chat missing from inbox")
    check(label() == "Chat missing from inbox")
    chat.put("theirs", now())
    check(label() == "Last from them · 1:44 AM")
    chat.remove("theirs")
    chat.put("mine", now())
    check(label() == "Waiting for a reply")
    chat.put("theirs", now())
    check(label() == "Last from them · 1:44 AM")
    check(group.subtitle({ "" }, { "" }) == "Active today")
    val prior = java.util.Calendar.getInstance().apply { timeInMillis = midnight()*1000; add(java.util.Calendar.DATE, -1) }.timeInMillis / 1000
    val other = friend("other", "", false).put("historyDay", midnight())
    check(other.put("beforeToday", "1,$prior,1").yesterdayLabel == "Failed to reply yesterday")
    check(other.put("beforeToday", "1,1,$prior").yesterdayLabel == "You didn’t reply yesterday")
    check(other.put("beforeToday", "1,$prior,$prior").yesterdayLabel == null)
    check(other.put("beforeToday", "$prior,$prior,0").yesterdayLabel == null)
    check(other.put("beforeToday", "1,1,$prior").put("historyDay", prior).yesterdayLabel == null)
    val sample = friend("sun", "Sunny", false)
    val yellow =
        friend("lake", "Lake", false)
            .put("days", 12)
            .put("active", now() + 3600)
            .put("end", now() + 86400)
            .put("readIssue", "Only part of the inbox loaded")
    check(yellow.activeStreak && !yellow.sent && !yellow.inRecipientPicker)
    val gray =
        friend("rain", "Rain", false).put("days", 5).put("active", now()).put("end", now() + 3600)
    check(gray.live && gray.inRecipientPicker && sample.inRecipientPicker)
    val disabled = friend("off", "", false).put("IsEnabled", false)
    check(listOf(sample, yellow, gray, disabled, group).map { it.friendSection } == listOf(
        FriendSection.OTHER, FriendSection.ACTIVE, FriendSection.FADING, FriendSection.DISABLED, FriendSection.OTHER
    ))
    check(!disabled.needsChat(SEND, emptySet(), true))
    check(disabled.needsChat(ACTIVITY, setOf(disabled.id), true))
    check(group.needsChat(ACTIVITY, setOf(group.id), true))
    check(!group.needsChat(RESTORE, setOf(group.id), true))
    for (mode in listOf(SEND, RETRY, LOW_BATTERY)) {
        check(group.needsChat(mode, emptySet(), true))
        check(!group.needsChat(mode, setOf(sample.id), true))
    }
    check(!JSONObject(group.toString()).put("IsEnabled", false).inRecipientPicker)
    val myGroup = JSONObject(group.toString()).put("mine", now())
    check(myGroup.covered && !myGroup.inRecipientPicker && myGroup.skipOutcome() == DeliveryOutcome.ALREADY_SENT)
    println("Another group member's activity does not count as our send.")
    val paused = JSONObject(gray.toString()).put("IsEnabled", false).put("verifiedMine", now())
    check(paused.friendSection == FriendSection.DISABLED && !paused.inRecipientPicker && paused.todayAction != null)
    paused.put("active", now() + 120)
    check(paused.friendSection == FriendSection.DISABLED)
    paused.put("IsEnabled", true)
    check(paused.friendSection == FriendSection.ACTIVE)
    val choices = listOf(sample, yellow, gray, disabled, group, chat)
    db.save(choices)
    check(db.pickerIds(choices.map { it.id }.toSet()) == setOf(sample.id, gray.id, group.id))
    check(db.lowBatteryTargets(midnight()) == setOf(sample.id, yellow.id, gray.id, group.id))
    gray.put("active", now() + 120)
    db.save(choices)
    check(db.pickerIds(setOf(gray.id)).isEmpty())
    check(db.pickerIds(setOf(gray.id, sample.id)) == setOf(sample.id))
    println("Choose chats excludes yellow streaks even with an incomplete inbox.")
    db.save(listOf(sample, group, chat, disabled))
    val day = midnight()
    check(db.lowBatteryTargets(day) == setOf(sample.id, group.id))
    check(db.lowBatteryTargets(day - 86400).isEmpty())
    p.edit().putBoolean("send_on_battery_low", false).apply()
    check(db.lowBatteryTargets(day).isEmpty())
    p.edit().putBoolean("send_on_battery_low", true).putBoolean("is_scheduled", false).apply()
    check(db.lowBatteryTargets(day).isEmpty())
    p.edit().putBoolean("is_scheduled", true).putLong("low_battery_day", day).apply()
    check(db.lowBatteryTargets(day).isEmpty())
    println("Low-battery opt-out, eligibility and once-per-day checks passed.")
    fun logAttempt(f: JSONObject, outcome: DeliveryOutcome) {
        val report = JSONObject()
        report.recordDelivery(f, outcome)
        db.record("test", emptyList(), report)
    }
    logAttempt(sample, DeliveryOutcome.NOT_SENT)
    logAttempt(group, DeliveryOutcome.REJECTED)
    logAttempt(disabled, DeliveryOutcome.NOT_SENT)
    logAttempt(chat, DeliveryOutcome.NOT_SENT)
    check(db.retryableIds() == setOf(sample.id, group.id))
    p.edit().putLong(group.peerHold, now()).apply()
    check(db.retryableIds() == setOf(sample.id))
    p.edit().remove(group.peerHold).apply()
    logAttempt(group, DeliveryOutcome.CONFIRMED)
    check(db.retryableIds() == setOf(sample.id))
    for (outcome in listOf(DeliveryOutcome.UNCONFIRMED, DeliveryOutcome.HELD, DeliveryOutcome.RESTORED, DeliveryOutcome.ACCEPTED)) {
        logAttempt(sample, DeliveryOutcome.NOT_SENT)
        logAttempt(sample, outcome)
        check(db.retryableIds().isEmpty())
    }
    logAttempt(sample, DeliveryOutcome.NOT_SENT)
    val changed = JSONObject(sample.toString()).put("Username", "other")
    db.save(listOf(changed))
    check(db.retryableIds().isEmpty())
    println("Retry failed excludes changed, inactive, covered, held and unconfirmed chats.")
    val pinned = friend("river", "My name", false).put("TikTokId", "12").put("IsEnabled", false)
    db.save(listOf(pinned))
    val partial =
        JSONObject()
            .put("available", true)
            .put("friends", JSONArray())
            .put("skipped", 1)
            .put("missing", JSONArray(listOf(entry(12, "").put("reason", "username"))))
    db.merge(partial, db.friends())
    val kept = db.friends().single()
    check(kept.live && kept.handle == "river" && !kept.enabled && kept.title == "My name")
    check(p.getString("import_issues", "").isNullOrEmpty())
    kept.put("theirs", now())
    val reply = kept.optLong("theirs")
    val untouched = friend("other", "Other", false).put("TikTokId", "19").put("days", 8)
    val contacts = listOf(kept, untouched)
    check(db.applyCounts(contacts, JSONArray(listOf(entry(12, "").put("days", 44)))) == setOf(kept.id))
    check(kept.optInt("days") == 44 && kept.optLong("theirs") == reply && !kept.enabled)
    check(untouched.optInt("days") == 8 && kept.handle == "river")
    check(db.applyCounts(contacts, JSONArray(listOf(entry(12, ""), entry(12, "").put("days", 99)))).isEmpty())
    db.applyCounts(contacts, JSONArray(listOf(JSONObject().put("id", "12").put("days", 1))))
    check(kept.optInt("days") == 44 && kept.optLong("theirs") == reply)
    println("Saved ID checks preserve replies and reject ambiguous counts.")
    println("Missing profile preserves the linked streak and settings.")
    println("Reply labels passed.")
    println("Re-import, saved settings, account checks, daily skips and restore limits passed.")
}

private fun checkAddDuringRefresh() {
    val prefs = memory()
    val ui = Store(prefs)
    val worker = Store(prefs)
    val running = worker.friends()
    check(ui.addChat("river", false, true))
    check(!ui.addChat("RIVER", false, true))
    check(ui.addChat("river", true, false))
    worker.saveCheck(running)
    check(running.isEmpty())
    val next = worker.friends()
    check(next.size == 2 && next.first().enabled && next.last().group && !next.last().enabled)
    val row = next.first()
    val photo =
        JSONObject()
            .put("username", "river")
            .put("id", "12")
            .put("name", "River")
            .put("avatar", "https://p.tiktokcdn.com/12.jpg")
    check(ui.updatePublicProfile(row.id, row.handle, photo))
    row.put("days", 14).put("TikTokId", "12")
    worker.saveCheck(next)
    val updated = ui.friends().first()
    check(
        updated.title == "River" &&
            updated.avatar.endsWith("12.jpg") &&
            updated.optInt("days") == 14
    )
    val importing = worker.friends()
    check(ui.addChat("alex", false, true))
    importing.add(friend("Alex", "Alex", false).put("TikTokId", "13"))
    worker.saveCheck(importing)
    check(ui.friends().single { it.handle.equals("alex", true) }.peer == "13")
    println("New chats and profile photos survive in-progress checks without duplicates.")
}

private fun checkPublicProfiles() {
    val db = Store(memory())
    val manual = friend("river", "", false)
    val chatId = manual.id
    val group = friend("river", "River group", true)
    db.save(listOf(manual, group))
    val html =
        """<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">
        {"__DEFAULT_SCOPE__":{"webapp.user-detail":{"userInfo":{"user":{
          "id":"1234567890123456789","uniqueId":"River","nickname":"River Lee",
          "avatarThumb":"https://p.tiktokcdn.com/avatar.jpg"
        }}}}}</script>"""
    val profile = checkNotNull(publicUser(html, "river"))
    check(publicUser(html, "other") == null)
    check(publicUser("bad data", "river") == null)
    check(!db.updatePublicProfile(group.id, "river", profile))
    check(db.updatePublicProfile(chatId, "river", profile))
    fun saved() = db.friends().first()
    check(saved().title == "River Lee" && saved().avatar.endsWith("avatar.jpg"))
    check(saved().peer.isEmpty() && saved().enabled && !saved().sent)
    check(!db.updatePublicProfile(chatId, "river", null))
    check(saved().title == "River Lee" && saved().avatar.endsWith("avatar.jpg"))
    check(saved().optLong("profileNext") > now())
    val custom = saved().put("DisplayName", "Custom").put("IsEnabled", false)
    db.save(listOf(custom))
    check(db.updatePublicProfile(chatId, "river", JSONObject(profile.toString()).put("avatar", "")))
    check(saved().title == "Custom" && !saved().enabled && saved().avatar.endsWith("avatar.jpg"))
    db.save(listOf(saved().put("TikTokId", "42")))
    check(!db.updatePublicProfile(chatId, "river", profile))
    check(saved().avatar.isEmpty() && saved().peer == "42")
    db.save(listOf(manual.put("Username", "other")))
    check(!db.updatePublicProfile(chatId, "river", profile))
    db.save(listOf(friend("river", "", false)))
    check(!db.updatePublicProfile(chatId, "river", profile))
    check(saved().title == "@river" && saved().avatar.isEmpty())
    println("Public display name, avatar, custom labels and stale profile results passed.")
}
