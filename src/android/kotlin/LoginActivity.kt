package com.jon2g.tiktokstreaksaver

import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.*
import android.webkit.*
import android.widget.*

class LoginActivity : Surface() {
    private lateinit var web: WebView
    private val check =
        object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                if (!completeLogin()) web.postDelayed(this, 750)
            }
        }

    private fun completeLogin(): Boolean {
        if (cookies() == null) return false
        CookieManager.getInstance().flush()
        Store(this).prefs.edit().remove("auth_required").remove("next_import").apply()
        web.stopLoading()
        finish()
        return true
    }

    private fun loginAction(title: String, action: () -> Unit) =
        textButton(title, action = action).apply { minWidth = dp(80) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (Preview.enabled) {
            finish()
            return
        }
        web = WebView(this)
        CookieManager.getInstance().setAcceptCookie(true)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            userAgentString =
                "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
        }
        web.webViewClient =
            object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    r: WebResourceRequest,
                ): Boolean {
                    val host = r.url.host ?: return true
                    return r.url.scheme != "https" ||
                        r.isForMainFrame && host != "tiktok.com" && !host.endsWith(".tiktok.com")
                }
            }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                fitsSystemWindows = true
                setBackgroundColor(panel)
                put(
                    box(true).apply {
                        put(loginAction("Cancel") { finish() })
                        put(
                            label("Sign in to TikTok", 17, fg, true).apply {
                                gravity = Gravity.CENTER
                            },
                            1f,
                        )
                        put(
                            loginAction("Done") {
                                if (!completeLogin())
                                    alert()
                                        .setTitle("Sign-in incomplete")
                                        .setMessage("Finish signing in to TikTok.")
                                        .setPositiveButton("OK", null)
                                        .show()
                            }
                        )
                    }
                )
                addView(web, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            }
        )
        web.loadUrl("https://www.tiktok.com/login/phone-or-email/email")
        web.post(check)
    }

    override fun onDestroy() {
        if (::web.isInitialized) {
            web.removeCallbacks(check)
            web.destroy()
        }
        super.onDestroy()
    }
}
