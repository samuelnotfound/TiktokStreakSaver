package com.samuelnotfound.tiktokstreaksaver

import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.*
import android.webkit.*
import android.widget.*
import androidx.core.widget.TextViewCompat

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
        textButton(title, action = action).apply {
            maxLines = 1
            pad(3, 0)
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this, 11, 16, 1, TypedValue.COMPLEX_UNIT_DIP
            )
        }

    private var zoom = 100

    private fun zoomControls(): LinearLayout {
        val prefs = getPreferences(MODE_PRIVATE)
        zoom = prefs.getInt("pageZoom", 100).coerceIn(LoginZoom.MIN, LoginZoom.MAX)
        val minus = loginAction("−") {}
        val reset = loginAction("100%") {}
        val plus = loginAction("+") {}
        minus.contentDescription = "Zoom out"
        plus.contentDescription = "Zoom in"
        for (button in listOf(minus, plus)) {
            TextViewCompat.setAutoSizeTextTypeWithDefaults(button, TextView.AUTO_SIZE_TEXT_TYPE_NONE)
            button.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f)
        }
        fun applyZoom(value: Int) {
            zoom = value.coerceIn(LoginZoom.MIN, LoginZoom.MAX)
            reset.text = "$zoom%"
            reset.contentDescription = "Page zoom $zoom%. Reset to 100%"
            for ((button, enabled) in listOf(minus to (zoom > LoginZoom.MIN), plus to (zoom < LoginZoom.MAX))) {
                button.isEnabled = enabled
                button.alpha = if (enabled) 1f else 0.35f
            }
            web.scaleX = zoom / 100f
            web.scaleY = web.scaleX
            web.requestLayout()
            if (prefs.getInt("pageZoom", 100) != zoom) prefs.edit().putInt("pageZoom", zoom).apply()
        }
        minus.setOnClickListener { applyZoom(zoom - LoginZoom.STEP) }
        plus.setOnClickListener { applyZoom(zoom + LoginZoom.STEP) }
        reset.setOnClickListener { applyZoom(100) }
        reset.setTextColor(fg)
        applyZoom(zoom)
        return box(true).apply {
            background = shape(inset, 24)
            addView(minus, dp(48), dp(48))
            addView(reset, dp(60), dp(48))
            addView(plus, dp(48), dp(48))
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (Preview.enabled) {
            finish()
            return
        }
        title = "Sign in to TikTok"
        web = WebView(this).apply {
            pivotX = 0f
            pivotY = 0f
        }
        // Android maps touches through the same transform as the page. Keep
        // the toolbar outside it, including while the keyboard is visible.
        val viewport = object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val w = MeasureSpec.getSize(widthMeasureSpec)
                val h = MeasureSpec.getSize(heightMeasureSpec)
                setMeasuredDimension(w, h)
                web.measure(
                    MeasureSpec.makeMeasureSpec(LoginZoom.viewport(w, zoom), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(LoginZoom.viewport(h, zoom), MeasureSpec.EXACTLY),
                )
            }
        }
        viewport.addView(web, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.TOP or Gravity.LEFT))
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
                        pad(2, 5)
                        put(loginAction("Cancel") { finish() }, 1f)
                        put(zoomControls())
                        put(loginAction("QR code") {
                            web.loadUrl("https://www.tiktok.com/login/qrcode")
                        }, 1f)
                        put(
                            loginAction("Done") {
                                if (!completeLogin())
                                    alert()
                                        .setTitle("Sign-in incomplete")
                                        .setMessage("Finish signing in to TikTok.")
                                        .setPositiveButton("OK", null)
                                        .show()
                            },
                            1f,
                        )
                    }
                )
                addView(viewport, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            }
        )
        // Start at TikTok’s method chooser so QR and other available options are visible.
        web.loadUrl("https://www.tiktok.com/login")
        web.post(check)
    }

    override fun onDestroy() {
        if (::web.isInitialized) {
            web.removeCallbacks(check)
            web.stopLoading()
            (web.parent as? android.view.ViewGroup)?.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }
}
