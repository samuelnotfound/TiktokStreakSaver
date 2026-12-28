package com.jon2g.tiktokstreaksaver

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
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.navigation.NavigationBarView
import org.json.JSONObject

class MainActivity : Surface() {
    val store by lazy { Store(this) }
    val p
        get() = store.prefs

    lateinit var scroll: ScrollView
    lateinit var root: LinearLayout
    lateinit var body: LinearLayout
    var tab = 0
    var pendingDelete: String? = null
    private val tabs = listOf("Home", "Friends", "Settings")
    private val tabIcons =
        listOf(R.drawable.ic_flame, R.drawable.ic_friends, R.drawable.ic_settings)
    private var showingRuns = false
    private val closeRuns =
        object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                go(0)
            }
        }

    fun runResults() {
        showingRuns = true
        closeRuns.isEnabled = true
        draw(false)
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
        showingRuns = state?.getBoolean("runs") == true
        closeRuns.isEnabled = showingRuns
        onBackPressedDispatcher.addCallback(this, closeRuns)
        root =
            box().apply {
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
        out.putBoolean("runs", showingRuns)
        super.onSaveInstanceState(out)
    }

    override fun onResume() {
        super.onResume()
        active = true
        Schedule.arm(this)
        Engine.updated = { if (currentFocus !is EditText) draw() }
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
        Engine.submit(this, if (force) IMPORT else READ)
        if (currentFocus !is EditText) draw()
    }

    fun go(index: Int) {
        pendingDelete = null
        showingRuns = false
        closeRuns.isEnabled = false
        tab = index
        draw(false)
        if (index == 1) refresh()
    }

    fun draw(keep: Boolean = true) {
        val y = if (keep && ::scroll.isInitialized) scroll.scrollY else 0
        root.removeAllViews()
        scroll =
            ScrollView(this).apply {
                isFillViewport = true
                isVerticalScrollBarEnabled = false
            }
        body =
            box().apply {
                gravity = Gravity.TOP
                pad(18, 18)
                isFocusableInTouchMode = true
            }
        scroll.addView(body, MATCH_PARENT, WRAP_CONTENT)
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        if (!loggedIn()) {
            tab = 0
            showingRuns = false
            closeRuns.isEnabled = false
            body.apply {
                gravity = Gravity.CENTER
                put(
                    flame(accent, 72).let { symbol ->
                        box(true).apply {
                            gravity = Gravity.CENTER
                            put(symbol)
                        }
                    }
                )
                put(
                    label("Streak Saver", 32, fg, true).apply { gravity = Gravity.CENTER },
                    gap = 12,
                )
                put(
                    label("Sign in to find your streaks and check replies.", 16, muted).apply {
                        gravity = Gravity.CENTER
                    },
                    gap = 8,
                )
                put(
                    pill("Log in to TikTok", true) {
                        val open = {
                            startActivity(Intent(this@MainActivity, LoginActivity::class.java))
                        }
                        if (p.flag("auth_required"))
                            CookieManager.getInstance().removeAllCookies { open() }
                        else open()
                    },
                    gap = 28,
                )
                button("Privacy policy") { privacy() }
            }
            return
        }
        if (tab != 0 || showingRuns)
            body.put(
                box(true).apply {
                    if (showingRuns) put(iconButton(R.drawable.ic_back, "Back to Home") { go(0) })
                    put(
                        label(if (showingRuns) "History" else tabs[tab], 32, fg, true),
                        1f,
                        if (showingRuns) 10 else 0,
                    )
                    if (tab == 1) {
                        val plus = iconButton(R.drawable.ic_add, "Add a chat", true) {}
                        plus.setOnClickListener {
                            if (!ready()) return@setOnClickListener
                            PopupMenu(this@MainActivity, plus).apply {
                                menu.add("Add username").setOnMenuItemClickListener {
                                    editChat(null, false)
                                    true
                                }
                                menu.add("Add group").setOnMenuItemClickListener {
                                    editChat(null, true)
                                    true
                                }
                                show()
                            }
                        }
                        put(plus)
                    }
                    if (showingRuns && store.history().isNotEmpty())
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
            showingRuns -> history()
            tab == 0 -> home()
            tab == 1 -> friends()
            else -> settings()
        }
        root.addView(navigation(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        if (y > 0) scroll.apply { post { scrollTo(0, y) } }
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

    private fun navigation() =
        BottomNavigationView(this).apply {
            setBackgroundColor(panel)
            elevation = 0f
            labelVisibilityMode = NavigationBarView.LABEL_VISIBILITY_LABELED
            val colors =
                ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(accent, muted),
                )
            itemIconTintList = colors
            itemTextColor = colors
            isItemActiveIndicatorEnabled = true
            itemActiveIndicatorColor = ColorStateList.valueOf(getColor(R.color.selection))
            itemActiveIndicatorWidth = dp(64)
            itemActiveIndicatorHeight = dp(32)
            tabs.forEachIndexed { i, name -> menu.add(0, i + 1, i, name).setIcon(tabIcons[i]) }
            selectedItemId = tab + 1
            setOnItemSelectedListener {
                val destination = it.itemId - 1
                if (destination != tab || showingRuns) go(destination)
                true
            }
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

    fun account(home: Boolean) {
        val account = JSONObject(p.getString("profile", "{}") ?: "{}")
        val name =
            account.str("name").ifBlank { account.str("username").ifBlank { "TikTok account" } }
        val user = account.str("username")
        body.put(profileRow(account, name, user, home))
    }

    fun profileRow(account: JSONObject, name: String, user: String, home: Boolean) =
        box(true).apply {
            put(portrait(name, account.str("avatar"), 52))
            put(
                box().apply {
                    line(name, if (home) 22 else 18, fg, true)
                    if (user.isNotBlank()) line("@" + user.trimStart('@'), 15, muted)
                },
                1f,
                12,
            )
            if (home)
                put(
                    TextClock(context).apply {
                        textSize = 14f
                        setTextColor(muted)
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
            "Sign out?",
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
