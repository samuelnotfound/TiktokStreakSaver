package com.samuelnotfound.tiktokstreaksaver

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View.MeasureSpec
import android.webkit.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.json.JSONArray

const val DESKTOP_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

// One browser per serialized run. The engine waits on its worker, never on the UI thread.
internal class WebSender(private val app: Context, private val valid: () -> Boolean) {
    private val main = Handler(Looper.getMainLooper())
    private val script by lazy { app.assets.open("tiktok_automation.js").bufferedReader().use { it.readText() } }
    private val url = "https://www.tiktok.com/messages?lang=en"
    private val session = sessionID(cookies())
    private var browser: WebView? = null // main thread only
    private var ready = false
    private var target = ""
    private var group = false
    private var text = ""

    private fun allowed(uri: Uri) = uri.scheme == "https" && uri.encodedAuthority == "www.tiktok.com" &&
        (uri.path == "/messages" || uri.path?.startsWith("/messages/") == true)

    private fun onUI(timeout: Long, action: (CompletableFuture<String>) -> Unit): String? {
        val result = CompletableFuture<String>()
        main.post {
            if (!result.isDone) runCatching { action(result) }.onFailure { result.completeExceptionally(it) }
        }
        return try {
            result.get(timeout, TimeUnit.SECONDS)
        } catch (_: Exception) {
            result.cancel(false)
            null
        }
    }

    private fun open() = onUI(24) { result ->
        if (session == null || sessionID(CookieManager.getInstance().getCookie(url)) != session) {
            result.complete("web_login")
            return@onUI
        }
        val view = WebView(app)
        browser = view
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = DESKTOP_AGENT
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame || allowed(request.url)) return false
                result.complete(if (request.url.path?.startsWith("/login") == true) "web_login" else "web_page")
                return true
            }
            override fun onPageFinished(v: WebView, address: String) {
                result.complete(if (allowed(Uri.parse(address))) "ok" else "web_page")
            }
            override fun onReceivedError(v: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) result.complete("web_page")
            }
            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (browser === v) browser = null
                v.destroy()
                result.complete("web_page")
                return true
            }
        }
        val density = app.resources.displayMetrics.density
        val width = (1080 * density).toInt()
        val height = (820 * density).toInt()
        view.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
        view.loadUrl(url)
    }

    private fun step(action: String, cursor: Int = 0): String? {
        val args = JSONArray(listOf(action, target, group, if (action == "seek") "" else text, cursor))
        val source = "$script(...$args)"
        return onUI(5) { result ->
            val view = browser
            if (view == null || !allowed(Uri.parse(view.url.orEmpty())) || !valid() ||
                session == null || sessionID(CookieManager.getInstance().getCookie(url)) != session) {
                result.complete("web_page")
                return@onUI
            }
            view.evaluateJavascript(source) { raw ->
                result.complete(raw?.takeIf { it.matches(Regex("\"[a-z_]+\"")) }?.trim('"'))
            }
        }
    }

    fun prepare(name: String, isGroup: Boolean, message: String): String {
        if (!ready) {
            val status = open() ?: "web_page"
            if (status != "ok") return status
            ready = true
        }
        target = name
        group = isGroup
        text = message
        var cursor = -1
        val until = SystemClock.elapsedRealtime() + 60_000
        while (valid() && SystemClock.elapsedRealtime() < until) {
            when (val status = step("seek", cursor)) {
                "ready" -> {
                    Thread.sleep(300)
                    val typed = step("type") ?: return "web_editor"
                    if (typed != "typed") return typed
                    Thread.sleep(400)
                    return "ok"
                }
                "scroll" -> { cursor = 0; Thread.sleep(900) }
                "next" -> { cursor++; Thread.sleep(1100) }
                "opening" -> Thread.sleep(1000)
                "wait" -> Thread.sleep(350)
                "missing" -> return "web_missing"
                else -> return status ?: "web_page"
            }
        }
        return "web_page"
    }

    // Only explicit pre-dispatch results can release a pending marker.
    fun submit(): String = when (val result = step("submit")) {
        "web_editor", "web_page", "web_chat" -> result
        "submitted" -> "submitted"
        else -> "unconfirmed"
    }

    fun close() {
        ready = false
        text = ""
        main.post {
            val old = browser
            browser = null
            old?.stopLoading()
            old?.destroy()
        }
    }
}
