package com.jon2g.tiktokstreaksaver

import android.app.*
import android.content.*
import android.graphics.*
import android.os.*
import android.view.*
import android.view.ViewGroup.LayoutParams.*
import android.webkit.*
import android.widget.*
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
    private val tabs = listOf("Home", "Friends", "History", "Settings")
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
        tab = state?.getInt("page") ?: 0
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
        if (tab != 0)
            body.put(
                box(true).apply {
                    put(label(tabs[tab], 30, fg, true), 1f)
                    if (tab == 1) {
                        val plus =
                            pill("+", true) {}
                                .apply {
                                    textSize = 22f
                                    contentDescription = "Add a chat"
                                    minWidth = dp(48)
                                }
                        plus.press {
                            if (!ready()) return@press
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
                    if (tab == 2 && store.history().isNotEmpty())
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
        when (tab) {
            0 -> home()
            1 -> friends()
            2 -> history()
            3 -> settings()
        }
        root.addView(
            box(true).apply {
                pad(4, 5)
                background = shape(panel, 34)
                for ((i, t) in tabs.withIndex()) {
                    val selected = i == tab
                    put(
                        label(t, 14, if (selected) accent else muted, selected).apply {
                            gravity = Gravity.CENTER
                            minHeight = dp(49)
                            isSelected = selected
                            if (selected) background = shape(inset, 29)
                            press { go(i) }
                        },
                        1f,
                    )
                }
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                setMargins(dp(10), dp(4), dp(10), dp(8))
            },
        )
        if (y > 0) scroll.apply { post { scrollTo(0, y) } }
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
