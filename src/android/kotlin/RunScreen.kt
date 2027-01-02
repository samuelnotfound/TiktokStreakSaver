package com.samuelnotfound.tiktokstreaksaver

import android.app.Dialog
import android.content.res.ColorStateList
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.Window
import android.widget.*

data class RunProgress(
    val web: Boolean,
    val names: List<String>,
    val stage: String = "",
    val outcomes: List<DeliveryOutcome> = emptyList(),
)

private fun MainActivity.screen(view: View, cancellable: Boolean = true) = Dialog(this).apply {
    requestWindowFeature(Window.FEATURE_NO_TITLE)
    setCancelable(cancellable)
    setContentView(view)
    window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(page))
    show()
    window?.setLayout(MATCH_PARENT, MATCH_PARENT)
}

fun MainActivity.sendModeOptions() {
    val content = box().apply { pad(20, 18) }
    val dialog = screen(ScrollView(this).apply { addView(content) })
    fun render() {
        val web = p.flag("web_sender")
        with(content) {
            removeAllViews()
            put(textButton("Settings", R.drawable.ic_back) { dialog.dismiss() }.apply {
                gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            })
            line("Send mode", 33, fg, true, 8)
            card {
                fun choice(useWeb: Boolean, title: String, detail: String, icon: Int) {
                    val selected = web == useWeb
                    put(box(true).apply {
                        pad(0, 9)
                        isSelected = selected
                        put(symbol(icon, if (selected) accent else muted, 23))
                        put(box().apply { line(title); note(detail) }, 1f, 13)
                        if (selected) put(symbol(R.drawable.ic_check_circle, accent, 21), gap = 9)
                        press {
                            p.edit().putBoolean("web_sender", useWeb).apply()
                            render()
                            draw()
                        }
                    })
                }
                choice(false, "Direct API", "Sends directly through TikTok’s messaging API. The default mode.", R.drawable.ic_send)
                rule()
                choice(true, "WebView", "Opens TikTok’s website in the app and sends through the chat box.", R.drawable.ic_web)
            }
            footer("Applies to Send now and scheduled runs. Both modes skip active streaks and check for messages you’ve already sent today.")
            if (web) footer("TikTok may mark chats as read when they open. If the website changes, WebView may stop working.")
            put(pill("Preview run") {
                val sample = RunProgress(web, listOf("@marisol", "@kairo", "@jules", "Weekend crew", "@nia"))
                RunScreen(this@sendModeOptions, sample, preview = true)
            }.apply { setTextColor(accent) }, gap = 24)
            footer("Sample chats only. No messages are sent.")
        }
    }
    render()
}

// Keep the scroll view and rows alive while only their captions and icons change.
class RunScreen(private val host: MainActivity, initial: RunProgress, preview: Boolean = false) {
    private val captions = mutableListOf<TextView>()
    private val icons = mutableListOf<FrameLayout>()
    private val count = host.label("", 15, host.fg, true)
    private val percent = host.label("", 15, host.muted)
    private val meter = ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal)
    private val scroll = ScrollView(host)
    private val dialog: Dialog
    private var last: RunProgress? = null

    init {
        with(host) {
            val content = box().apply {
                pad(20, 20)
                put(box(true).apply {
                    put(symbol(if (initial.web) R.drawable.ic_web else R.drawable.ic_send, accent, 23))
                    put(label(if (initial.web) "WebView" else "Direct API", 16, accent, true), gap = 8)
                })
                line(if (preview) "Preview run" else "Sending messages", 30, fg, true, 16)
                if (preview) note("Sample chats only. No messages are sent.")
                put(box(true).apply { put(count, 1f); put(percent) }, gap = 20)
                meter.progressTintList = ColorStateList.valueOf(accent)
                put(meter, gap = 10)
                section("CHATS")
                scroll.addView(box().apply {
                    form {
                        initial.names.forEachIndexed { i, name ->
                            if (i > 0) rule()
                            put(box(true).apply {
                                pad(0, 7)
                                val icon = FrameLayout(host)
                                icons.add(icon)
                                addView(icon, dp(23), dp(23))
                                put(box().apply {
                                    line(name)
                                    val caption = label("Queued", 14, muted)
                                    captions.add(caption)
                                    put(caption, gap = 2)
                                }, 1f, 14)
                            })
                        }
                    }
                })
                addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
                lateinit var stopButton: Button
                stopButton = pill(if (preview) "Done" else "Stop after this chat") {
                    if (preview) dismiss()
                    else {
                        Engine.stopAfterChat = true
                        stopButton.isEnabled = false
                        stopButton.text = "Stopping after this chat…"
                    }
                }
                stopButton.setTextColor(accent)
                stopButton.isEnabled = preview || !Engine.stopAfterChat
                put(stopButton, gap = 15)
            }
            dialog = screen(content, preview)
        }
        if (preview) previewRun(initial)
    }

    private fun previewRun(initial: RunProgress) {
        val results = listOf(DeliveryOutcome.CONFIRMED, DeliveryOutcome.ALREADY_SENT,
            DeliveryOutcome.CONFIRMED, DeliveryOutcome.CONFIRMED, DeliveryOutcome.RESTORED)
        val next = object : Runnable {
            var step = 0
            override fun run() {
                val count = step / 2
                val label = when {
                    step % 2 == 0 || count == 1 -> "Checking today’s messages…"
                    count == 4 -> "Restoring streak…"
                    initial.web -> "Finding chat…"
                    else -> "Sending and confirming…"
                }
                update(initial.copy(stage = label, outcomes = results.take(count)))
                step++
                if (count < results.size) scroll.postDelayed(this, 900)
            }
        }
        dialog.setOnDismissListener { scroll.removeCallbacks(next) }
        next.run()
    }

    fun dismiss() = dialog.dismiss()

    fun update(run: RunProgress) = with(host) {
        val done = run.outcomes.size
        count.text = "$done of ${run.names.size} checked"
        meter.progress = done * 100 / run.names.size
        percent.text = "${meter.progress}%"
        for (i in (last?.outcomes?.size ?: 0)..minOf(done, captions.lastIndex)) {
            val result = run.outcomes.getOrNull(i)
            val caption = when (result) {
                DeliveryOutcome.CONFIRMED -> "Sent"
                DeliveryOutcome.ACCEPTED -> "Accepted by TikTok"
                DeliveryOutcome.ACTIVE -> "Active streak"
                DeliveryOutcome.ALREADY_SENT -> "Already messaged today"
                DeliveryOutcome.RESTORED -> "Streak restored"
                DeliveryOutcome.ALREADY_RESTORED -> "Already restored today"
                DeliveryOutcome.UNCONFIRMED, DeliveryOutcome.HELD -> "Check TikTok"
                DeliveryOutcome.NOT_SENT, DeliveryOutcome.REJECTED -> "Not sent"
                null -> run.stage
            }
            captions[i].text = caption
            captions[i].setTextColor(if (result == null) accent else muted)
            val icon = when (result) {
                null -> ProgressBar(host).apply { indeterminateTintList = ColorStateList.valueOf(accent) }
                DeliveryOutcome.CONFIRMED, DeliveryOutcome.RESTORED -> symbol(R.drawable.ic_check_circle, success, 22)
                DeliveryOutcome.NOT_SENT, DeliveryOutcome.REJECTED, DeliveryOutcome.UNCONFIRMED,
                DeliveryOutcome.HELD -> symbol(R.drawable.ic_warning, warning, 22)
                else -> symbol(R.drawable.ic_info, muted, 22)
            }
            icons[i].removeAllViews()
            icons[i].addView(icon, MATCH_PARENT, MATCH_PARENT)
        }
        if (done != last?.outcomes?.size && done < captions.size) {
            captions[done].post { captions[done].requestRectangleOnScreen(android.graphics.Rect(0, -dp(40), captions[done].width, dp(60))) }
        }
        last = run
    }
}
