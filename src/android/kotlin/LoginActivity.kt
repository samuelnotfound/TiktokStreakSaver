package com.jon2g.tiktokstreaksaver

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.*
import android.webkit.*
import android.widget.*

class LoginActivity : Activity() {
    private lateinit var web: WebView
    private val check =
        object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                if (cookies() != null) {
                    CookieManager.getInstance().flush()
                    Store(this@LoginActivity)
                        .prefs
                        .edit()
                        .remove("auth_required")
                        .remove("next_import")
                        .apply()
                    finish()
                } else web.postDelayed(this, 750)
            }
        }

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
                addView(
                    Button(context).apply {
                        text = "Cancel"
                        setOnClickListener { finish() }
                    }
                )
                addView(web, MATCH_PARENT, MATCH_PARENT)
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
