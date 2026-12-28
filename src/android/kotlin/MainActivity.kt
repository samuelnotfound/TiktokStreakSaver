package com.jon2g.tiktokstreaksaver

import android.app.*
import android.content.*
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.*
import android.view.*
import android.view.ViewGroup.LayoutParams.*
import android.webkit.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.navigation.NavigationBarView
import org.json.JSONObject

class MainActivity : Surface() {
    val store by lazy { Store(this) }
    val p
        get() = store.prefs

    lateinit var scroll: ScrollView
    private lateinit var root: FrameLayout
    private var tabBar: BottomNavigationView? = null
    lateinit var body: LinearLayout
    var updateCheck: (() -> Unit)? = null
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
                if (lastDay != midnight()) {
                    lastDay = midnight()
                    draw()
                }
                if (tab == 1 && now() - lastCheck >= 90) refresh()
                root.postDelayed(this, 30000)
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
        Schedule.arm(this)
        Engine.updated = {
            if (Engine.refreshing || currentFocus is EditText) updateCheck?.invoke() else draw()
        }
        draw()
        refresh()
        root.postDelayed(ticker, 30000)
    }

    override fun onPause() {
        active = false
        Engine.updated = null
        root.removeCallbacks(ticker)
        super.onPause()
    }

    fun refresh(force: Boolean = false) {
        if (!loggedIn() || Engine.busy || Preview.enabled) return
        if (!force && now() - lastCheck < 30) return
        lastCheck = now()
        Engine.progress = if (force) "Finding streaks…" else ""
        if (force) tip(Engine.progress)
        Engine.submit(this, if (force) IMPORT else READ) { run ->
            if (force && active && run.summary.isNotBlank()) tip(run.summary)
        }
        updateCheck?.invoke()
    }

    fun go(index: Int) {
        closeHistory.isEnabled = false
        tab = index
        draw(false)
        if (index == 1) refresh()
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
                        label(
                                "Your current streaks are added automatically. Scheduled messages skip friends you’ve already messaged today.",
                                17,
                                muted,
                            )
                            .apply {
                                gravity = Gravity.CENTER
                                includeFontPadding = false
                                setLineSpacing(dp(2).toFloat(), 1f)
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
        scroll.addView(body, MATCH_PARENT, WRAP_CONTENT)
        root.addView(scroll, MATCH_PARENT, MATCH_PARENT)
    }

    fun draw(keep: Boolean = true) {
        updateCheck = null
        val signedIn = loggedIn()
        // Keep the same bar across page changes so Material can animate the selection.
        if (signedIn && tabBar != null) {
            body.removeAllViews()
            if (!keep) scroll.scrollTo(0, 0)
        } else resetPage()
        if (!signedIn) {
            clearPhotos()
            tab = 0
            closeHistory.isEnabled = false
            welcome()
            return
        }
        val showingHistory = closeHistory.isEnabled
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
                        val plus =
                            iconButton(R.drawable.ic_add, "Add chat") {}
                                .apply {
                                    iconTint = ColorStateList.valueOf(accent)
                                    backgroundTintList = ColorStateList.valueOf(panel)
                                }
                        plus.setOnClickListener {
                            if (!ready()) return@setOnClickListener
                            PopupMenu(this@MainActivity, plus).apply {
                                menu.add("Add friend").setOnMenuItemClickListener {
                                    editChat(null, false)
                                    true
                                }
                                menu.add("Add group").setOnMenuItemClickListener {
                                    editChat(null, true)
                                    true
                                }
                                menu
                                    .add("Import from TikTok")
                                    .setIcon(R.drawable.ic_import_chats)
                                    .setOnMenuItemClickListener {
                                        if (ready()) refresh(true)
                                        true
                                    }
                                show()
                            }
                        }
                        put(plus)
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
        if (bar.selectedItemId != tab + 1) bar.menu.findItem(tab + 1).isChecked = true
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

    private fun attachTabBar(): BottomNavigationView {
        val gap = dp(16)
        val bar =
            object : BottomNavigationView(this@MainActivity) {
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                        val width = minOf(dp(352), MeasureSpec.getSize(widthMeasureSpec))
                        super.onMeasure(
                            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                            heightMeasureSpec,
                        )
                    }
                }
                .apply {
                    background =
                        shape(if (dark) 0xff111113.toInt() else panel, 56).apply {
                            setStroke(maxOf(1, dp(1) / 2), if (dark) 0x18FFFFFF else 0x10000000)
                        }
                    clipToOutline = true
                    elevation = dp(5).toFloat()
                    // The root handles system bars. Leave room for the curved ends of the bar.
                    setOnApplyWindowInsetsListener { _, insets -> insets }
                    pad(10, 5)
                    val extraScale = (resources.configuration.fontScale - 1f).coerceAtLeast(0f)
                    minimumHeight = dp(52) + (dp(16) * extraScale).toInt()
                    isItemHorizontalTranslationEnabled = false
                    itemIconSize = dp(24)
                    itemPaddingTop = dp(5)
                    itemPaddingBottom = dp(5)
                    labelVisibilityMode = NavigationBarView.LABEL_VISIBILITY_LABELED
                    val checked = intArrayOf(android.R.attr.state_checked)
                    val normal = intArrayOf()
                    val states = arrayOf(checked, normal)
                    itemIconTintList = ColorStateList(states, intArrayOf(Color.WHITE, fg))
                    itemTextColor = ColorStateList(states, intArrayOf(Color.WHITE, muted))
                    // Paint the whole destination, including its label, in one capsule.
                    isItemActiveIndicatorEnabled = false
                    val selection =
                        StateListDrawable().apply {
                            setEnterFadeDuration(110)
                            setExitFadeDuration(90)
                            addState(checked, shape(accent, 56))
                            addState(normal, shape(Color.TRANSPARENT, 56))
                        }
                    itemBackground =
                        RippleDrawable(
                            ColorStateList.valueOf(if (dark) 0x22ffffff else 0x14000000),
                            selection,
                            shape(Color.WHITE, 56),
                        )
                    tabs.forEachIndexed { i, name ->
                        menu.add(0, i + 1, i, name).setIcon(tabIcons[i])
                    }
                    selectedItemId = tab + 1
                    setOnItemSelectedListener {
                        val destination = it.itemId - 1
                        if (destination != tab || closeHistory.isEnabled) go(destination)
                        true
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

    fun execute(mode: String, ids: Set<String> = emptySet()) {
        if (!ready()) return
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
        Engine.submit(this, mode, ids) { run ->
            if (active)
                alert()
                    .setTitle(if (mode == CHECK) "Evening check" else "Streak Saver")
                    .setMessage(run.summary)
                    .setPositiveButton("Done", null)
                    .show()
        }
        draw()
    }

    fun profileRow(home: Boolean) =
        box(true).apply {
            val account = JSONObject(p.getString("profile", "{}") ?: "{}")
            val user = account.str("username").trimStart('@')
            val name = account.str("name")
            val title =
                name.ifBlank {
                    if (home) "Streak Saver" else if (user.isBlank()) "Signed in" else "@$user"
                }
            put(portrait(title, account.str("avatar"), if (home) 42 else 60, account.str("id")))
            put(
                box().apply {
                    line(title, if (home) 22 else 17, fg, true)
                    if (user.isNotEmpty() && (home || name.isNotEmpty()))
                        line("@$user", 15, muted, gap = 2)
                },
                1f,
                if (home) 10 else 14,
            )
            if (home)
                put(
                    TextClock(context).apply {
                        textSize = 15f
                        setTextColor(fg)
                    },
                    gap = 6,
                )
        }

    fun privacy() {
        val content =
            assets
                .open("PRIVACY.md")
                .bufferedReader()
                .use { it.readText() }
                .replace("**", "")
                .replace("# ", "")
        alert()
            .setTitle("Privacy policy")
            .setMessage(content)
            .setPositiveButton("Done", null)
            .show()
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
