package com.jon2g.tiktokstreaksaver

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.*
import android.widget.*
import kotlin.math.abs
import org.json.*

fun MainActivity.addChatButton() =
    ImageButton(this, null, 0).apply {
        contentDescription = "Add chat"
        setImageResource(R.drawable.ic_add)
        setColorFilter(accent)
        scaleType = ImageView.ScaleType.CENTER
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        val circle =
            shape(panel, 20).apply {
                setStroke(maxOf(1, dp(1) / 2), if (dark) 0x20ffffff else 0x12000000)
            }
        background =
            InsetDrawable(RippleDrawable(ColorStateList.valueOf(0x23888888), circle, null), dp(4))
        setOnClickListener { showAddMenu(it) }
    }

private fun MainActivity.showAddMenu(anchor: View) {
    val list =
        box().apply {
            pad(5, 5)
            minimumWidth = dp(224)
        }
    val popup =
        PopupWindow(
                list,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                true,
            )
            .apply {
                setBackgroundDrawable(
                    shape(panel, 22).apply {
                        setStroke(maxOf(1, dp(1) / 2), if (dark) 0x20ffffff else 0x12000000)
                    }
                )
                elevation = dp(10).toFloat()
                isOutsideTouchable = true
                inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            }
    fun item(title: String, icon: Int, action: () -> Unit): View {
        val row =
            box(true).apply {
                minimumHeight = dp(48)
                pad(13, 6)
                put(label(title, 16), 1f)
                put(symbol(icon, fg, 21), gap = 18)
                press {
                    popup.dismiss()
                    action()
                }
            }
        list.put(row)
        return row
    }
    item("Add friend", R.drawable.ic_add_friend) { editChat(null, false) }
    item("Add group", R.drawable.ic_friends) { editChat(null, true) }
    val importRow = item("Import from TikTok", R.drawable.ic_import_chats) { refresh(true) }
    updateImportItem = {
        importRow.isEnabled = !Engine.busy
        importRow.alpha = if (importRow.isEnabled) 1f else 0.45f
    }
    updateImportItem?.invoke()
    popup.setOnDismissListener { updateImportItem = null }
    // END positioning needs the menu's pixel width before the window is attached.
    val available = (anchor.rootView.width - dp(40)).coerceAtLeast(anchor.width)
    list.measure(
        View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.AT_MOST),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
    )
    popup.width = list.measuredWidth
    popup.showAsDropDown(
        anchor,
        if (anchor.layoutDirection == View.LAYOUT_DIRECTION_RTL) dp(4) else -dp(4),
        dp(3),
        Gravity.END,
    )
}

fun MainActivity.friends() {
    val rows = store.friends()
    if (!Preview.enabled)
        rows
            .filter { !it.group && it.has("profileNext") && now() >= it.optLong("profileNext") }
            .forEach { requestProfile(store, it) }
    val restores = label("", 15, muted, true)
    val updates = mutableMapOf<String, (JSONObject) -> Unit>()
    fun updateRestores(current: List<JSONObject>) {
        val quotas =
            current
                .filterNot { it.group }
                .map { it.optInt("remaining", -1) }
                .filter { it >= 0 }
                .distinct()
        restores.showValue(quotas.singleOrNull()?.let { "$it restores left" }.orEmpty())
    }
    updateRestores(rows)
    body.put(restores, gap = 8)
    updateCheck = {
        val current = store.friends()
        if (
            current.size != rows.size ||
                current.indices.any { i ->
                    val old = rows[i]
                    val fresh = current[i]
                    old.id != fresh.id ||
                        old.title != fresh.title ||
                        old.avatar != fresh.avatar ||
                        old.handle != fresh.handle ||
                        old.peer != fresh.peer
                }
        ) {
            // Render imported names and photos without waiting for the last chat check.
            draw()
        } else {
            updateRestores(current)
            for (f in current) updates[f.id]?.invoke(f)
        }
    }
    val issues = p.getString("import_issues", "").orEmpty()
    if (issues.isNotEmpty())
        body.form {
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
            note("Tap + to add a friend or group, or import from TikTok.")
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
                    put(portrait(f.title, f.avatar, 44, f.peer, f.group))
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
                            if (!f.group && f.displayName.isNotEmpty())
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

private val pendingProfiles = mutableSetOf<Pair<String, String>>()

private fun requestProfile(store: Store, row: JSONObject) {
    val key = row.id to row.handle
    if (!pendingProfiles.add(key)) return
    fetchPublicProfile(row.handle) { profile ->
        pendingProfiles.remove(key)
        Engine.applyProfile(store, key.first, key.second, profile)
    }
}

fun MainActivity.editChat(original: JSONObject?, group: Boolean) {
    val pinned = !original?.peer.isNullOrBlank()
    val input =
        EditText(this).apply {
            hint = if (group) "Exact group name" else "Username"
            setText(original?.handle.orEmpty())
            isEnabled = !pinned
            isSingleLine = true
            setTextColor(fg)
            setHintTextColor(muted)
        }
    val name =
        EditText(this).apply {
            hint = original?.displayName?.ifBlank { null } ?: "Display name (optional)"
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
            if (!group && original != null) put(name)
            if (original != null || group) option("Include in daily runs", include) { include = it }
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
                if (original != null) "Edit chat" else if (group) "Add group" else "Add friend"
            )
            .setView(form)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
    if (original != null) dlg.setNeutralButton("Delete") { _, _ -> remove(original) }
    val shown = dlg.show()
    shown.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        if (original != null && !ready()) return@setOnClickListener
        val handle = input.text.toString().trim().let { if (group) it else it.trimStart('@') }
        if (handle.isEmpty() || !group && !handle.matches(Regex("[a-zA-Z0-9_.]+"))) {
            input.error = "Enter a valid name"
            return@setOnClickListener
        }
        if (original == null) {
            if (!store.addChat(handle, group, include)) {
                input.error = "Already in Friends"
                return@setOnClickListener
            }
            shown.dismiss()
            draw()
            return@setOnClickListener
        }
        val list = store.friends()
        if (
            list.any { it.id != original.id && it.group == group && it.handle.equals(handle, true) }
        ) {
            input.error = "Already in Friends"
            return@setOnClickListener
        }
        val f =
            list.firstOrNull { it.id == original.id && it.peer == original.peer }
                ?: return@setOnClickListener
        val changed = !f.handle.equals(handle, true) && f.peer.isEmpty()
        if (changed) {
            listOf(
                    "mine",
                    "theirs",
                    "last",
                    "checked",
                    "LastMessageSent",
                    "publicProfile",
                    "avatar",
                )
                .forEach { f.remove(it) }
        }
        if (!group && (changed || f.avatar.isBlank() || f.displayName.isBlank()))
            f.put("profileNext", 0)
        f.put("IsEnabled", include)
        if (!pinned) f.put("Username", handle)
        f.put("DisplayName", if (group) handle else name.text.toString().trim())
        p.edit().remove("excluded_streak_handle_" + handle.lowercase()).apply()
        store.save(list)
        shown.dismiss()
        draw()
    }
}
