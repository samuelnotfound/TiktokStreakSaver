package com.jon2g.tiktokstreaksaver

import android.app.AlertDialog
import android.text.TextUtils
import android.view.*
import android.widget.*
import kotlin.math.abs
import org.json.*

fun MainActivity.friends() {
    val rows = store.friends()
    val streakCount = label("", 15, orange, true)
    val restores = label("", 15, muted, true)
    val updates = mutableMapOf<String, (JSONObject) -> Unit>()
    val importButton =
        textButton("Import from TikTok", R.drawable.ic_import_chats) { refresh(true) }
            .apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                iconGravity = com.google.android.material.button.MaterialButton.ICON_GRAVITY_START
                pad(0, 8)
            }
    fun updateSummary(current: List<JSONObject>) {
        importButton.isEnabled = !Engine.busy
        streakCount.showValue("${current.count { it.live }} streaks")
        val quotas =
            current
                .filterNot { it.group }
                .map { it.optInt("remaining", -1) }
                .filter { it >= 0 }
                .distinct()
        restores.showValue(quotas.singleOrNull()?.let { "$it restores left" }.orEmpty())
    }
    updateSummary(rows)
    updateCheck = {
        val current = store.friends()
        if (current.size != rows.size || current.any { it.id !in updates }) {
            // A directory import added or removed rows.
            draw()
        } else {
            updateSummary(current)
            for (f in current) updates[f.id]?.invoke(f)
        }
    }
    body.form {
        put(
            box(true).apply {
                minimumHeight = dp(46)
                put(flame(orange, 19))
                put(streakCount, 1f, 6)
                put(restores)
            }
        )
        put(importButton)
        val issues = p.getString("import_issues", "").orEmpty()
        if (issues.isNotEmpty())
            action("Review missing streaks") {
                alert()
                    .setTitle("Streaks to check")
                    .setMessage(issues)
                    .setPositiveButton("Done", null)
                    .show()
            }
    }
    if (rows.isEmpty()) {
        body.card {
            line("Add a chat", 18, fg, true)
            note("Tap + for a username or group.")
        }
        return
    }
    body.card {
        for ((i, f) in rows.withIndex()) {
            if (i > 0) rule()
            val icon = flame(orange, 17)
            val days = label("", 15, fg, true)
            val status = label("", 13, muted)
            val remaining = label("", 13, muted)
            fun update(current: JSONObject) {
                val live = current.live
                icon.visibility = if (live) View.VISIBLE else View.GONE
                if (live) icon.setColorFilter(if (current.activeStreak) orange else muted)
                days.showValue(if (live) current.optInt("days").toString() else "")
                status.showValue(current.subtitle({ clock(it) }, { stamp(it) }))
                val left = current.optInt("remaining", -1)
                remaining.showValue(if (!current.group && left >= 0) "$left restores left" else "")
            }
            updates[f.id] = ::update
            update(f)
            val row =
                box(true).apply {
                    pad(0, 6)
                    put(portrait(f.title, f.str("avatar"), 44, f.peer, f.group))
                    put(
                        box().apply {
                            put(
                                box(true).apply {
                                    put(
                                        label(f.title, 17, fg, true).apply {
                                            maxLines = 1
                                            ellipsize = TextUtils.TruncateAt.END
                                        },
                                        1f,
                                    )
                                    put(icon)
                                    put(days, gap = 3)
                                }
                            )
                            if (!f.group && f.str("DisplayName").isNotEmpty())
                                line("@" + f.handle, 14, muted)
                            if (f.str("PreviousUsername").isNotEmpty())
                                note("Previously @" + f.str("PreviousUsername"))
                            put(status, gap = 4)
                            put(remaining, gap = 4)
                        },
                        1f,
                        10,
                    )
                    val enabled =
                        switch(f.enabled, f.title) { on ->
                            if (!ready()) {
                                draw()
                                return@switch
                            }
                            val latest = store.friends()
                            latest.firstOrNull { it.id == f.id }?.put("IsEnabled", on)
                            store.save(latest)
                        }
                    put(enabled, gap = 5)
                    press { if (ready()) editChat(f, f.group) }
                }
            put(SwipeRow(this@friends, row) { remove(f) })
            if (f.restorable) {
                val target = if (f.group) f.title else "@${f.handle}"
                addView(
                    pill("Restore streak") {
                            confirm(
                                "Use one restore for $target?",
                                "This spends one of your limited restores.",
                                "Use restore",
                            ) {
                                execute(RESTORE, setOf(f.id))
                            }
                        }
                        .apply {
                            setTextColor(accent)
                            minHeight = dp(48)
                        }
                )
            }
        }
    }
}

// A swipe only reveals an action. Neither dragging nor cancelling edits the saved list.
private class SwipeRow(val host: MainActivity, val content: View, remove: () -> Unit) :
    FrameLayout(host) {
    private val widthPx = host.dp(96)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var offset = 0f
    private var dragging = false
    private var open = false
    private val button =
        host.pill("Delete", true) {
            close()
            remove()
        }

    init {
        button.setBackgroundColor(0xffd92439.toInt())
        button.visibility = INVISIBLE
        addView(
            button,
            LayoutParams(
                host.dp(90),
                LayoutParams.WRAP_CONTENT,
                Gravity.RIGHT or Gravity.CENTER_VERTICAL,
            ),
        )
        content.setBackgroundColor(host.panel)
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private fun close() {
        open = false
        button.visibility = INVISIBLE
        content.animate().translationX(0f).setDuration(135).start()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = ev.x
                startY = ev.y
                offset = content.translationX
                dragging = false
                if (open && startX < width - widthPx) {
                    close()
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - startX
                if (abs(dx) > slop && abs(dx) > abs(ev.y - startY) && (dx < 0 || open)) {
                    dragging = true
                    content.animate().cancel()
                    parent.requestDisallowInterceptTouchEvent(true)
                    button.visibility = VISIBLE
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!dragging) return true
        val shift = (offset + ev.x - startX).coerceIn(-widthPx.toFloat(), 0f)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> content.translationX = shift
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                parent.requestDisallowInterceptTouchEvent(false)
                if (ev.actionMasked == MotionEvent.ACTION_UP && shift < -widthPx * 0.35f) {
                    open = true
                    content.animate().translationX(-widthPx.toFloat()).setDuration(135).start()
                } else close()
            }
        }
        return true
    }
}

fun MainActivity.remove(f: JSONObject) {
    if (!ready()) return
    val target = if (f.group) f.title else "@${f.handle}"
    confirm(
        "Remove $target?",
        "Scheduled messages will stop. Your TikTok chat stays intact.",
        "Remove",
    ) {
        deleteChat(f)
    }
}

fun MainActivity.deleteChat(f: JSONObject) {
    if (!ready()) return
    val list = store.friends()
    val current = list.firstOrNull { it.id == f.id } ?: return
    if (!current.group) {
        val e = p.edit()
        if (current.peer.isNotEmpty()) e.putBoolean("excluded_streak_" + current.peer, true)
        else e.putBoolean("excluded_streak_handle_" + current.handle.lowercase(), true)
        e.apply()
    }
    store.save(list.filterNot { it.id == f.id })
    draw()
}

fun MainActivity.editChat(original: JSONObject?, group: Boolean) {
    val pinned = !original?.peer.isNullOrBlank()
    val input =
        EditText(this).apply {
            hint = if (group) "Exact group name" else "TikTok username"
            setText(original?.handle.orEmpty())
            isEnabled = !pinned
            isSingleLine = true
            setTextColor(fg)
            setHintTextColor(muted)
        }
    val name =
        EditText(this).apply {
            hint = "Display name (optional)"
            setText(original?.str("DisplayName").orEmpty())
            isSingleLine = true
            setTextColor(fg)
            setHintTextColor(muted)
        }
    var include = original?.enabled ?: true
    val form =
        box().apply {
            pad(22, 8)
            put(input)
            if (!group) put(name)
            option("Include in daily runs", include) { include = it }
            val last = original?.optLong("mine") ?: 0L
            if (last > 0) note("Last message " + stamp(last))
            if (pinned)
                note(
                    "Linked to the original TikTok account. Handle changes are checked automatically."
                )
        }
    val dlg =
        alert()
            .setTitle(
                if (original != null) "Edit chat" else if (group) "Add group" else "Add username"
            )
            .setView(form)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
    if (original != null) dlg.setNeutralButton("Delete") { _, _ -> remove(original) }
    val shown = dlg.show()
    shown.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        if (!ready()) return@setOnClickListener
        val handle = input.text.toString().trim().let { if (group) it else it.trimStart('@') }
        if (handle.isEmpty() || !group && !handle.matches(Regex("[a-zA-Z0-9_.]+"))) {
            input.error = "Enter a valid name"
            return@setOnClickListener
        }
        val list = store.friends()
        if (
            list.any {
                it.id != original?.id && it.group == group && it.handle.equals(handle, true)
            }
        ) {
            input.error = "Already in Friends"
            return@setOnClickListener
        }
        val f =
            if (original == null) friend(handle, "", group).also { list.add(it) }
            else
                list.firstOrNull { it.id == original.id && it.peer == original.peer }
                    ?: return@setOnClickListener
        if (!f.handle.equals(handle, true) && f.peer.isEmpty()) {
            listOf("mine", "theirs", "last", "checked", "LastMessageSent").forEach { f.remove(it) }
        }
        f.put("IsEnabled", include)
        if (!pinned) f.put("Username", handle)
        f.put("DisplayName", if (group) handle else name.text.toString().trim())
        p.edit().remove("excluded_streak_handle_" + handle.lowercase()).apply()
        store.save(list)
        shown.dismiss()
        draw()
    }
}
