package com.samuelnotfound.tiktokstreaksaver

import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDragHandleView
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
    val importRow = item("Import from TikTok", R.drawable.ic_import_chats) { refresh(includeRemoved = true) }
    val issues = p.getString("import_issues", "").orEmpty()
    if (issues.isNotEmpty()) {
        item("Review missing streaks", R.drawable.ic_info) {
            alert()
                .setTitle("Streaks to check")
                .setMessage(issues)
                .setPositiveButton("Done", null)
                .show()
        }
    }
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
    val sections = rows.map { it.friendSection }
    val updates = mutableMapOf<String, (JSONObject) -> Unit>()
    updateCheck = {
        val current = store.friends()
        if (
            current.size != rows.size ||
                current.indices.any { i ->
                    val old = rows[i]
                    val fresh = current[i]
                    old.id != fresh.id || sections[i] != fresh.friendSection ||
                        old.title != fresh.title ||
                        old.avatar != fresh.avatar ||
                        old.handle != fresh.handle ||
                        old.peer != fresh.peer
                }
        ) {
            // Render imported names and photos without waiting for the last chat check.
            draw()
        } else {
            for (f in current) updates[f.id]?.invoke(f)
        }
    }
    if (rows.isEmpty()) {
        body.card {
            line("Add a chat", 18, fg, true)
            note("Tap + to add a friend or group, or import from TikTok.")
        }
        return
    }
    var revealed: SwipeRow? = null
    for (section in FriendSection.entries) {
        val members = rows.filterIndexed { index, _ -> sections[index] == section }
        if (members.isEmpty()) continue
        body.section(section.title)
        body.card(vertical = 6, gap = 8) {
            for ((i, f) in members.withIndex()) {
                if (i > 0) rule()
                val icon = flame(orange, 17)
                val days = label("", 15, fg, true)
                val name = label(f.listName, 17, if (f.enabled) fg else muted, true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    compoundDrawablePadding = dp(5)
                }
                if (!f.enabled) {
                    val warningIcon = getDrawable(R.drawable.ic_warning)?.mutate()?.apply {
                        setTint(warning)
                        setBounds(0, 0, dp(17), dp(17))
                    }
                    name.setCompoundDrawablesRelative(null, null, warningIcon, null)
                    name.contentDescription = "${name.text}, Disabled for runs"
                }
                val remaining = label("", 13, muted)
                fun update(current: JSONObject) {
                    val live = current.live
                    icon.visibility = if (live) View.VISIBLE else View.GONE
                    if (live) {
                        val fading = !current.activeStreak
                        icon.setColorFilter(flameColor(current.optInt("days"), fading))
                        icon.contentDescription = if (fading) "Fading streak" else "Active streak"
                    }
                    days.showValue(if (live) current.optInt("days").toString() else "")
                    remaining.showValue(listOfNotNull(current.todayLabel, current.restoreLabel.ifBlank { null })
                        .joinToString(" · "))
                }
                updates[f.id] = ::update
                update(f)
                val row =
                    box(true).apply {
                        pad(0, 6)
                        put(portrait(f.listName, f.avatar, 44, f.peer, f.group))
                        put(
                            box().apply {
                                addView(name, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                                put(remaining, gap = 3)
                            },
                            1f,
                            12,
                        )
                        put(icon, gap = 8)
                        put(days, gap = 3)
                        press {
                            // Checks update the stored row without rebuilding the list.
                            store
                                .friends()
                                .firstOrNull { it.id == f.id }
                                ?.let { editChat(it, it.group) }
                        }
                    }
                put(SwipeRow(this@friends, row, onTouch = { touched ->
                    if (revealed !== touched) revealed?.close()
                    revealed = touched
                }) { store.friends().firstOrNull { it.id == f.id }?.let { remove(it) } })
            }
        }
    }
}

// A swipe only reveals an action. Neither dragging nor cancelling edits the saved list.
private class SwipeRow(
    host: MainActivity,
    private val content: View,
    private val onTouch: (SwipeRow) -> Unit,
    remove: () -> Unit,
) : FrameLayout(host) {
    private val reveal = host.dp(60).toFloat()
    private val direction get() = if (layoutDirection == LAYOUT_DIRECTION_RTL) -1f else 1f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var offset = 0f
    private var dragging = false
    private var open = false
    private val button = ImageButton(context).apply {
        contentDescription = "Delete"
        setImageResource(R.drawable.ic_trash)
        background = host.shape(0xffd92439.toInt(), 24)
        visibility = INVISIBLE
        setOnClickListener { settle(false, remove) }
    }

    init {
        addView(button, LayoutParams(host.dp(48), host.dp(48), Gravity.END or Gravity.CENTER_VERTICAL))
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        androidx.core.view.ViewCompat.addAccessibilityAction(content, "Delete") { _, _ ->
            remove()
            true
        }
    }

    fun close() {
        if (open || dragging) settle(false)
    }

    // Keep the action and content moving together, including during cancellation.
    private fun settle(show: Boolean, after: (() -> Unit)? = null) {
        open = show
        dragging = false
        val distance = if (show) reveal else 0f
        content.animate().translationX(-direction * distance).setDuration(150).start()
        button.animate().translationX(direction * (reveal - distance)).setDuration(150)
            .withEndAction {
                if (!open) button.visibility = INVISIBLE
                if (isAttachedToWindow) after?.invoke()
            }.start()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onTouch(this)
                startX = ev.x
                startY = ev.y
                offset = -direction * content.translationX
                dragging = false
                val fromEnd = if (direction > 0) width - startX else startX
                if (open && fromEnd > reveal) {
                    close()
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = direction * (startX - ev.x)
                if (abs(dx) > slop && abs(dx) > abs(ev.y - startY) && (dx > 0 || open)) {
                    content.animate().cancel()
                    button.animate().cancel()
                    dragging = true
                    parent.requestDisallowInterceptTouchEvent(true)
                    slide(dx)
                    return true
                }
            }
        }
        return false
    }

    private fun slide(dx: Float): Float {
        val distance = (offset + dx).coerceIn(0f, reveal)
        content.translationX = -direction * distance
        button.translationX = direction * (reveal - distance)
        button.visibility = VISIBLE
        return distance
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!dragging) return true
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> slide(direction * (startX - ev.x))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent.requestDisallowInterceptTouchEvent(false)
                settle(ev.actionMasked == MotionEvent.ACTION_UP && -direction * content.translationX > reveal * 0.5f)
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
    if (!current.group) forgetPhoto(current.peer)
    store.save(list.filterNot { it.id == f.id })
    draw()
}

private val pendingProfiles = mutableSetOf<Pair<String, String>>()

internal fun requestProfile(store: Store, row: JSONObject) {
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
    val shown = BottomSheetDialog(this)
    val save = textButton("Save") {}
    val activity = box()
    val title = label(original?.listName ?: if (group) "Add group" else "Add friend", 17, fg, true).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
    }
    val username = label("", 16, muted).apply {
        setTextIsSelectable(true)
        gravity = Gravity.END
    }
    for (field in listOf(input, name)) {
        field.background = null
        field.minimumHeight = dp(50)
        field.pad(0, 6)
        field.onFocusChangeListener = View.OnFocusChangeListener { _, active ->
            if (active) shown.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        }
    }
    val form = box().apply {
        pad(16, 12)
        form {
            if (pinned) {
                put(box(true).apply {
                    minimumHeight = dp(50)
                    put(label("Username"), 1f)
                    put(username, 1.5f, 8)
                })
                val prior = original?.str("PreviousUsername").orEmpty()
                if (prior.isNotBlank()) note("Previously @$prior")
            } else put(input)
            if (!group && original != null) {
                rule()
                put(name)
            }
            if (original != null || group) {
                rule()
                option("Include in daily runs", include) { include = it }
            }
        }
        footer(when {
            group -> "Use the exact name shown in your TikTok inbox."
            pinned -> "This friend is linked by account ID. A username change will follow the same account."
            else -> "Enter a unique TikTok username from an existing conversation."
        })
        put(activity)
    }

    var readingActivity = false
    fun updateDetails(f: JSONObject) {
        title.text = f.listName
        username.text = "@" + f.handle
        val skip = p.flag(SKIP_HISTORY) || f.activeStreak
        val status = if (skip) "" else f.subtitle({ clock(it) }, { stamp(it) })
        val issue = if (skip) "" else f.str("readIssue")
        val last = if (f.activeStreak) 0L else f.optLong("mine")
        activity.removeAllViews()
        val onDemand = !skip && (!f.enabled || group)
        if (!onDemand && status.isBlank() && issue.isBlank() && last <= 0 && !f.restorable && !f.restoredToday) return
        activity.section("Activity")
        activity.form {
            fun row(labelText: String, time: Long) {
                put(box(true).apply {
                    minimumHeight = dp(48)
                    put(label(labelText), 1f)
                    put(label(stamp(time), 16, muted).apply { gravity = Gravity.END }, 1.25f, 8)
                })
            }
            val reply = f.optLong("theirs")
            if (!skip && !group && isToday(reply) && !f.restorable) {
                row("Last from them", reply)
            } else if (status.isNotBlank() && status != issue &&
                (issue.isBlank() || f.sent || f.covered || f.restorable)) {
                put(label(status).apply { pad(0, 12) })
            }
            if (f.restoredToday) {
                if (childCount > 0) rule()
                row("Streak restored", f.optLong("restored"))
            }
            if (last > 0) {
                if (childCount > 0) rule()
                row("Last from you", last)
            }
            if (issue.isNotBlank()) put(label(issue, 14, muted).apply { pad(0, 8) })
            if (onDemand && !Preview.enabled) {
                put(textButton(if (readingActivity) "Checking activity…" else "Refresh activity", R.drawable.ic_refresh) {
                    if (ready() && loggedIn()) {
                        readingActivity = true
                        Engine.submit(this@editChat, READ, setOf(f.id)) { readingActivity = false }
                        updateChatSheet?.invoke()
                    }
                }.apply { isEnabled = !Engine.busy })
            }
            if (f.restorable) {
                if (childCount > 0) rule()
                put(textButton("Restore streak", R.drawable.ic_restore) {
                    if (ready()) confirm(
                        "Use one restore for @${f.handle}?",
                        "This spends one of your limited restores.",
                        "Use restore",
                    ) {
                        shown.dismiss()
                        execute(RESTORE, setOf(f.id))
                    }
                }.apply { isEnabled = !Engine.busy })
            }
        }
    }
    if (original != null) {
        updateDetails(original)
        // Keep edits in progress while the worker updates the activity rows.
        updateChatSheet = {
            store.friends().firstOrNull { it.id == original.id }?.let { updateDetails(it) }
        }
    }

    val sheet = box().apply {
        background = shape(page, 26)
        clipToOutline = true
        isFocusableInTouchMode = true
        addView(BottomSheetDragHandleView(context), LinearLayout.LayoutParams(-1, dp(26)))
        put(box(true).apply {
            pad(8, 0)
            put(textButton("Cancel") { shown.dismiss() }, 1f)
            put(title, 2f)
            put(save, 1f)
        })
        addView(NestedScrollView(context).apply {
            addView(form)
            clipToPadding = false
            setPadding(0, 0, 0, dp(28))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }
    shown.setContentView(sheet)
    shown.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    shown.setOnDismissListener { updateChatSheet = null }
    shown.setOnShowListener {
        val container = sheet.parent as FrameLayout
        container.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        container.layoutParams = container.layoutParams.apply { height = ViewGroup.LayoutParams.MATCH_PARENT }
        shown.behavior.apply {
            isFitToContents = false
            halfExpandedRatio = 0.56f
            expandedOffset = dp(42)
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_HALF_EXPANDED
        }
        sheet.requestFocus()
    }
    save.setOnClickListener {
        if (original != null && !ready()) return@setOnClickListener
        val handle = input.text.toString().trim().let { if (group) it else it.trimStart('@') }
        if (handle.isEmpty() || !group && !handle.matches(Regex("[a-zA-Z0-9_.]{1,64}"))) {
            input.error = "Enter a valid name"
            return@setOnClickListener
        }
        if (original == null) {
            fun add(profile: JSONObject?) {
                if (!shown.isShowing || isDestroyed || isFinishing) return
                if (!store.addChat(handle, group, include, profile)) {
                    input.error = "Already in Friends or profile changed"
                    return
                }
                shown.dismiss()
                draw()
                if (!group && !Preview.enabled) {
                    val id = store.friends().firstOrNull { !it.group && it.handle.equals(handle, true) }?.id
                    if (id != null) checkAddedFriend(id)
                }
            }
            if (group || Preview.enabled) add(null)
            else {
                val session = cookies()
                if (session == null || !loggedIn()) {
                    input.error = "Sign in to TikTok again"
                    return@setOnClickListener
                }
                save.isEnabled = false
                input.isEnabled = false
                save.text = "Looking up…"
                lookupFriend(handle, session) { profile ->
                    if (!shown.isShowing || isFinishing || isDestroyed) return@lookupFriend
                    save.isEnabled = true
                    input.isEnabled = true
                    save.text = "Save"
                    if (!loggedIn() || cookies() != session) {
                        input.error = "Sign in to TikTok again"
                    } else if (profile != null) add(profile)
                    else confirm("Add by username?", "TikTok didn’t return a matching profile. Try again or save @$handle for later verification.", "Add by username") {
                        if (loggedIn() && cookies() == session) add(null)
                    }
                }
            }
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
        val changed = f.changeTarget(handle)
        if (!group && (changed || f.avatar.isBlank() || f.displayName.isBlank()))
            f.put("profileNext", 0)
        f.put("IsEnabled", include)
        f.put("DisplayName", if (group) handle else name.text.toString().trim()
            .takeUnless { changed && it == original.str("DisplayName") }.orEmpty())
        p.edit().remove("excluded_streak_handle_" + handle.lowercase()).apply()
        store.save(list)
        shown.dismiss()
        draw()
    }
    shown.show()
}
