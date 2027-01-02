package com.samuelnotfound.tiktokstreaksaver

import android.app.*
import android.content.*
import android.content.res.ColorStateList
import android.graphics.*
import android.os.*
import android.view.*
import android.view.ViewGroup.LayoutParams.*
import android.webkit.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.button.MaterialButton
import org.json.JSONObject

class MainActivity : Surface() {
    val store by lazy { Store(this) }
    val p
        get() = store.prefs

    lateinit var scroll: ScrollView
    private lateinit var pull: SwipeRefreshLayout
    private var refreshPending = false
    private var manualPending = false
    private var pullInProgress = false
    private lateinit var pullHeader: LinearLayout
    private lateinit var pullStage: TextView
    private lateinit var root: FrameLayout
    private var tabBar: LinearLayout? = null
    lateinit var body: LinearLayout
    var updateCheck: (() -> Unit)? = null
    var updateChatSheet: (() -> Unit)? = null
    var updateImportItem: (() -> Unit)? = null
    private var loadingDialog: androidx.appcompat.app.AlertDialog? = null
    private var loadingStage: TextView? = null
    private var runScreen: RunScreen? = null
    private var visibleProfile: String? = null
    var tab = 0
    private val tabs = listOf("Home", "Friends", "Settings")
    private val tabIcons =
        listOf(R.drawable.ic_flame, R.drawable.ic_friends, R.drawable.ic_settings)

    private var previousY = 0
    private val closeHistory =
        object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = backToTab()
        }

    fun runResults() {
        previousY = scroll.scrollY
        closeHistory.isEnabled = true
        draw(false)
    }

    private fun backToTab() {
        go(tab)
        scroll.apply { post { scrollTo(0, previousY) } }
    }

    var lastCheck = 0L
    private var active = false
    private var lastDay = midnight()
    private val ticker =
        object : Runnable {
            override fun run() {
                if (!active) return
                val today = midnight()
                if (lastDay != today) {
                    lastDay = today
                    updateChatSheet?.invoke()
                    if (tab in 0..1 && currentFocus !is EditText) draw()
                    refresh(immediate = true)
                } else if (tab in 0..1 && now() - lastCheck >= 90) refresh()
                root.postDelayed(this, nextCheckDelayMs(System.currentTimeMillis(), today))
            }
        }

    fun loggedIn() = Preview.enabled || !p.flag("auth_required") && cookies() != null

    @Suppress("DEPRECATION")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        tab = (state?.getInt("page") ?: 0).coerceIn(tabs.indices)
        previousY = state?.getInt("previousY") ?: 0
        closeHistory.isEnabled = state?.getBoolean("history") == true
        onBackPressedDispatcher.addCallback(this, closeHistory)
        root =
            FrameLayout(this).apply {
                setBackgroundColor(page)
                fitsSystemWindows = true
            }
        if (!dark)
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                    if (Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        window.statusBarColor = page
        window.navigationBarColor = page
        setContentView(root)
        if (Preview.enabled) seed()
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putInt("page", tab)
        out.putBoolean("history", closeHistory.isEnabled)
        out.putInt("previousY", previousY)
        super.onSaveInstanceState(out)
    }

    override fun onResume() {
        super.onResume()
        active = true
        if (!Preview.enabled && loggedIn()) p.initializeSchedule()
        Engine.progressChanged = { showLoading() }
        Schedule.arm(this)
        Engine.updated = {
            showLoading()
            if (!Engine.busy) {
                if (refreshPending) refresh(immediate = true, manual = manualPending)
                else pull.isRefreshing = false
            }
            updateImportItem?.invoke()
            updateChatSheet?.invoke()
            val profileChanged = visibleProfile?.let { it != p.getString("profile", "{}") } == true
            if (currentFocus is EditText || (Engine.refreshing && !profileChanged))
                updateCheck?.invoke()
            else draw()
        }
        draw()
        showLoading()
        if (tabBar != null) preloadPhotos(store)
        val today = midnight()
        refresh(immediate = refreshPending || today != lastDay, manual = manualPending)
        lastDay = today
        root.postDelayed(ticker, nextCheckDelayMs(System.currentTimeMillis(), today))
    }

    override fun onPause() {
        active = false
        Engine.updated = null
        Engine.progressChanged = null
        root.removeCallbacks(ticker)
        dismissLoading()
        super.onPause()
    }

    private fun dismissLoading() {
        runScreen?.dismiss()
        runScreen = null
        val dialog = loadingDialog ?: return
        dialog.dismiss()
        loadingDialog = null
        loadingStage = null
        if (active) updatePullAvailability()
    }

    private fun updatePullAvailability() {
        pull.isEnabled = !pullInProgress && loadingDialog == null && tab in 0..1 && !closeHistory.isEnabled && loggedIn()
    }

    fun showLoading() {
        val run = Engine.runProgress
        if (active && run != null) {
            if (loadingDialog != null) dismissLoading()
            if (runScreen == null) runScreen = RunScreen(this, run)
            runScreen?.update(run)
            return
        }
        if (runScreen != null) dismissLoading()
        val mode = Engine.foregroundMode ?: if (pullInProgress && Engine.refreshingAll || manualPending && Engine.busy) READ else null
        if (pullInProgress) {
            if ((mode == READ || mode == PULL) && active && loggedIn()) {
                pull.isEnabled = false
                pullHeader.visibility = if (tab in 0..1 && !closeHistory.isEnabled) View.VISIBLE else View.GONE
                pullStage.text = Engine.progress.ifBlank { "Checking streaks…" }
                return
            }
            pullInProgress = false
            pullHeader.visibility = View.GONE
            updatePullAvailability()
        }
        if (mode != null && active) {
            val title = when (mode) {
                IMPORT -> "Importing streaks"
                RESTORE -> "Restoring streak"
                SEND -> "Sending messages"
                else -> "Updating streaks"
            }
            val stage = Engine.restoreProgress ?: Engine.progress.ifBlank { "Checking conversations…" }
            if (loadingDialog == null) {
                // Disabling SwipeRefreshLayout hides its spinner immediately, before the modal.
                pull.isEnabled = false
                val content = box(true).apply {
                    pad(24, 24)
                    addView(ProgressBar(context).apply {
                        indeterminateTintList = ColorStateList.valueOf(accent)
                    }, dp(32), dp(32))
                    val detail = label(stage, 16).apply {
                        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                    }
                    loadingStage = detail
                    put(detail, 1f, 16)
                }
                val dialog = alert().setTitle(title).setView(content).setCancelable(false)
                if (mode != RESTORE) dialog.setNegativeButton("Stop", null)
                loadingDialog = dialog.show().apply {
                    window?.setDimAmount(0.5f)
                    getButton(android.content.DialogInterface.BUTTON_NEGATIVE)?.apply {
                        isEnabled = !Engine.stop
                        setOnClickListener {
                            if (manualPending) {
                                manualPending = false
                                refreshPending = false
                                if (Engine.foregroundMode == null) {
                                    dismissLoading()
                                    pull.isRefreshing = false
                                    return@setOnClickListener
                                }
                            }
                            Schedule.stop(this@MainActivity)
                            isEnabled = false
                            loadingStage?.text = "Stopping after the current request…"
                        }
                    }
                }
            }
            if (!Engine.stop) loadingStage?.text = stage
            return
        }
        dismissLoading()
        Engine.restoreResult?.let { result ->
            Engine.restoreResult = null
            alert().setTitle("Streak restore").setMessage(result)
                .setPositiveButton("Done", null).show()
        }
    }

    fun refresh(includeRemoved: Boolean = false, immediate: Boolean = false, manual: Boolean = false) {
        if (!loggedIn() || Preview.enabled) {
            manualPending = false
            refreshPending = false
            pull.isRefreshing = false
            return
        }
        if (manual) {
            pullInProgress = true
            if (Engine.refreshingAll && lastCheck >= midnight()) {
                showLoading()
                return
            }
        }
        if (Engine.busy) {
            if (immediate) refreshPending = true
            if (manual) {
                manualPending = true
                showLoading()
            }
            return
        }
        if (!refreshDue(lastCheck, now(), midnight(), immediate || includeRemoved)) return
        val block = lastCheck == 0L || manual || includeRemoved
        manualPending = false
        refreshPending = false
        lastCheck = now()
        Engine.progress = if (includeRemoved) "Finding streaks…" else ""
        Engine.submit(this, if (includeRemoved) IMPORT else if (manual) PULL else READ, foreground = block) { run ->
            if (includeRemoved && active && run.summary.isNotBlank()) tip(run.summary)
        }
        if (block) showLoading()
        updateImportItem?.invoke()
        updateCheck?.invoke()
    }

    fun go(index: Int) {
        closeHistory.isEnabled = false
        tab = index
        draw(false)
        if (index in 0..1) refresh()
    }

    private fun welcome() {
        val background = if (dark) Color.BLACK else Color.WHITE
        root.setBackgroundColor(background)
        body.gravity = Gravity.CENTER
        body.pad(0, 0)
        // Match the SwiftUI stack while allowing scrolling at large font sizes.
        val stack =
            object : LinearLayout(this@MainActivity) {
                    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                        val width = minOf(MeasureSpec.getSize(widthSpec), dp(460))
                        super.onMeasure(
                            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                            heightSpec,
                        )
                    }
                }
                .apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    pad(32, 32)
                    addView(
                        ImageView(context).apply {
                            setImageResource(R.drawable.ic_flame)
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        },
                        dp(64),
                        dp(64),
                    )
                    put(
                        label("Streak Saver", 34, fg, true).apply {
                            gravity = Gravity.CENTER
                            includeFontPadding = false
                        },
                        gap = 20,
                    )
                    put(
                        pill("Log in to TikTok", true) {
                                val open = {
                                    startActivity(
                                        Intent(this@MainActivity, LoginActivity::class.java)
                                    )
                                }
                                if (p.flag("auth_required"))
                                    CookieManager.getInstance().removeAllCookies { open() }
                                else open()
                            }
                            .apply {
                                textSize = 17f
                                typeface = Typeface.DEFAULT_BOLD
                            },
                        gap = 20,
                    )
                }
        body.put(stack)
    }

    private fun resetPage() {
        root.removeAllViews()
        tabBar = null
        root.setBackgroundColor(page)
        scroll =
            ScrollView(this).apply {
                isFillViewport = true
                isVerticalScrollBarEnabled = false
            }
        body =
            box().apply {
                gravity = Gravity.TOP
                pad(20, 20)
                isFocusableInTouchMode = true
            }
        // Keep pull status above the page title even when refreshed rows are rebuilt.
        pullStage = label("", 14, muted).apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        pullHeader = box().apply {
            visibility = View.GONE
            gravity = Gravity.CENTER_HORIZONTAL
            pad(16, 8)
            addView(ProgressBar(context).apply {
                indeterminateTintList = ColorStateList.valueOf(accent)
            }, dp(28), dp(28))
            put(pullStage, gap = 6)
        }
        scroll.addView(box().apply {
            gravity = Gravity.TOP
            put(pullHeader)
            put(body, 1f)
        }, MATCH_PARENT, WRAP_CONTENT)
        pull = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(accent)
            setProgressBackgroundColorSchemeColor(panel)
            addView(scroll, MATCH_PARENT, MATCH_PARENT)
            setOnRefreshListener {
                isRefreshing = false
                refresh(immediate = true, manual = true)
            }
        }
        root.addView(pull, MATCH_PARENT, MATCH_PARENT)
    }

    fun draw(keep: Boolean = true) {
        updateCheck = null
        visibleProfile = null
        val signedIn = loggedIn()
        // Keep the tab buttons attached across page changes.
        if (signedIn && tabBar != null) {
            body.removeAllViews()
            if (!keep) scroll.scrollTo(0, 0)
        } else resetPage()
        updatePullAvailability()
        if (!Engine.busy) pull.isRefreshing = false
        if (!signedIn) {
            clearPhotos()
            tab = 0
            closeHistory.isEnabled = false
            welcome()
            return
        }
        val showingHistory = closeHistory.isEnabled
        pullHeader.visibility = if (pullInProgress && tab in 0..1 && !showingHistory) View.VISIBLE else View.GONE
        if (tab != 0 || showingHistory)
            body.put(
                box(true).apply {
                    if (showingHistory)
                        put(iconButton(R.drawable.ic_back, "Back to " + tabs[tab]) { backToTab() })
                    put(
                        label(
                            if (showingHistory) "History" else tabs[tab],
                            if (showingHistory) 23 else 34,
                            fg,
                            true,
                        ),
                        1f,
                        if (showingHistory) 10 else 0,
                    )
                    if (tab == 1) {
                        put(addChatButton(), gap = 8)
                    }
                    if (showingHistory && store.history().isNotEmpty())
                        put(
                            label("Clear", 16, accent).apply {
                                pad(6, 12)
                                press {
                                    confirm(
                                        "Clear history?",
                                        "This removes run results on this device.",
                                        "Clear",
                                    ) {
                                        p.edit().remove("run_history").apply()
                                        draw()
                                    }
                                }
                            }
                        )
                }
            )
        when {
            showingHistory -> history()
            tab == 0 -> home()
            tab == 1 -> friends()
            else -> settings()
        }
        val bar = tabBar ?: attachTabBar()
        tabs.indices.forEach {
            bar.getChildAt(it).apply {
                isSelected = it == tab
                jumpDrawablesToCurrentState()
            }
        }
    }

    private fun iconButton(
        icon: Int,
        label: String,
        primary: Boolean = false,
        onClick: () -> Unit,
    ) =
        pill("", primary, icon, onClick).apply {
            contentDescription = label
            minHeight = dp(48)
            minWidth = dp(48)
            pad(12, 12)
            iconPadding = 0
            iconSize = dp(24)
        }

    private fun attachTabBar(): LinearLayout {
        val gap = dp(16)
        val bar =
            object : LinearLayout(this@MainActivity) {
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                        val width = minOf(dp(352), MeasureSpec.getSize(widthMeasureSpec))
                        super.onMeasure(
                            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                            heightMeasureSpec,
                        )
                    }
                }
                .apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background =
                        shape(if (dark) 0xe137373e.toInt() else 0xe6ffffff.toInt(), 56).apply {
                            setStroke(maxOf(1, dp(1) / 2), if (dark) 0x2effffff else 0x12000000)
                        }
                    clipToOutline = true
                    elevation = dp(3).toFloat()
                    // Equal insets keep the inner and outer curves concentric at both ends.
                    pad(4, 4)
                    val states = arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf())
                    val ink = ColorStateList(states, intArrayOf(accent, if (dark) 0xffdbdbe4.toInt() else muted))
                    val selected = if (dark) 0xf018181d.toInt() else 0xdde0e0e7.toInt()
                    val fill = ColorStateList(states, intArrayOf(selected, Color.TRANSPARENT))
                    tabs.forEachIndexed { index, name ->
                        val button =
                            pill(name, iconRes = tabIcons[index]) {
                                    if (index != tab || closeHistory.isEnabled) go(index)
                                }
                                .apply {
                                    iconGravity = MaterialButton.ICON_GRAVITY_TEXT_TOP
                                    iconSize = dp(22)
                                    iconPadding = dp(2)
                                    iconTint = ink
                                    setTextColor(ink)
                                    textSize = 12f
                                    includeFontPadding = false
                                    backgroundTintList = fill
                                    rippleColor = ColorStateList.valueOf(Color.TRANSPARENT)
                                    stateListAnimator = null
                                    minHeight = dp(52)
                                    pad(2, 5)
                                    isSelected = index == tab
                                }
                        addView(button, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
                    }
                }
        // Reserve the measured height so the last row can scroll above the floating bar.
        bar.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val clearance = bottom - top + gap + dp(12)
            if (body.paddingBottom != clearance)
                body.setPadding(body.paddingLeft, body.paddingTop, body.paddingRight, clearance)
        }
        val params =
            FrameLayout.LayoutParams(
                MATCH_PARENT,
                WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            )
        params.setMargins(gap, 0, gap, gap)
        root.addView(bar, params)
        tabBar = bar
        return bar
    }

    fun ready(): Boolean {
        if (Engine.busy) {
            tip("A check is in progress")
            return false
        }
        return true
    }

    fun execute(mode: String, ids: Set<String> = emptySet(), includeSkipped: Boolean = false) {
        if (!(mode == SEND && Engine.refreshing) && !ready()) return
        if (Preview.enabled) {
            tip("Offline preview")
            return
        }
        if (
            mode == SEND &&
                !p.flag("randomize_normal_messages") &&
                p.getString("message_text", DEFAULT).isNullOrBlank()
        ) {
            tip("Write a message first")
            return
        }
        Engine.progress = "Checking conversations…"
        Engine.submit(this, mode, ids, foreground = true, includeSkipped = includeSkipped) { run ->
            if (active && mode != RESTORE && run.alert != null) {
                val dialog = alert().setPositiveButton("Done", null)
                dialog.setTitle("Run details").setMessage(run.alert)
                dialog.show()
            }
        }
        showLoading()
        draw()
    }

    fun profileRow(home: Boolean) =
        box(true).apply {
            val profile = p.getString("profile", "{}") ?: "{}"
            visibleProfile = profile
            val account = JSONObject(profile)
            val user = account.str("username").trimStart('@')
            val name = account.str("name").trim()
            val title = name.ifBlank {
                if (user.isNotBlank()) "@$user" else if (home) "Home" else "Signed in"
            }
            put(portrait(title, account.str("avatar"), if (home) 42 else 60, account.str("id")))
            put(
                box().apply {
                    line(title, if (home) 22 else 17, fg, true)
                    if (user.isNotBlank() && name.isNotEmpty() && title != "@$user")
                        line("@$user", 15, muted, gap = 2)
                },
                1f,
                if (home) 10 else 14,
            )
        }

    fun openProject(path: String = "") {
        val url = android.net.Uri.parse("https://github.com/samuelnotfound/TiktokStreakSaver" + path)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url))
        } catch (_: ActivityNotFoundException) {
            tip("No browser available to open this link.")
        }
    }

    fun logout() {
        if (!ready() || Preview.enabled) return
        confirm(
            "Sign out of TikTok on this device?",
            "Your saved chats, schedule and history stay on this device.",
            "Sign out",
        ) {
            p.edit()
                .putBoolean("auth_required", true)
                .remove("profile")
                .remove("next_import")
                .apply()
            Schedule.arm(this)
            Engine.progress = ""
            lastCheck = 0
            WebStorage.getInstance().deleteAllData()
            CookieManager.getInstance().removeAllCookies {
                CookieManager.getInstance().flush()
                draw(false)
            }
            draw(false)
        }
    }
}
