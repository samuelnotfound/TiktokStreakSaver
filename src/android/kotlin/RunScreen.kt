package com.samuelnotfound.tiktokstreaksaver

import android.content.res.ColorStateList
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.*

data class RunProgress(
    val web: Boolean,
    val names: List<String>,
    val stage: String = "",
    val outcomes: List<DeliveryOutcome> = emptyList(),
)

// The setting applies to the next run. Both choices stay visible in Settings.
fun MainActivity.sendModeOptions() {
    val web = p.flag("web_sender")
    body.section("Send mode")
    body.form {
        fun choice(useWeb: Boolean, title: String, icon: Int, detail: String) {
            val selected = web == useWeb
            put(box(true).apply {
                pad(0, 10)
                isSelected = selected
                put(symbol(icon, if (selected) accent else muted, 23))
                put(box().apply { line(title); note(detail) }, 1f, 13)
                if (selected) put(symbol(R.drawable.ic_check_circle, accent, 21), gap = 9)
                press {
                    if (!selected) {
                        p.edit().putBoolean("web_sender", useWeb).apply()
                        draw()
                    }
                }
            })
        }
        choice(false, "Direct API", R.drawable.ic_send, "Sends directly through TikTok’s messaging API.")
        rule()
        choice(true, "WebView", R.drawable.ic_web, "Sends through the chat box on TikTok’s website.")
    }
    body.footer(if (web) "Opening chats on the website can mark them as read."
        else "Both modes check today’s messages before sending.")
}

// Render in the existing Daily Automation Progress card. Keep the scroll
// position and tab bar intact as the worker reports each stage.
fun MainActivity.showRun(card: LinearLayout, initial: RunProgress) = with(card) {
    val header = label(if (initial.web) "WebView" else "Direct API", 15, accent, true)
    val percent = label("", 15, muted)
    put(box(true).apply {
        put(symbol(if (initial.web) R.drawable.ic_web else R.drawable.ic_send, accent, 20))
        put(header, 1f, 7)
        put(percent)
    }, gap = 16)
    val count = label("", 15, fg, true)
    count.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    put(count, gap = 12)
    val meter = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        progressTintList = ColorStateList.valueOf(accent)
        indeterminateTintList = ColorStateList.valueOf(accent)
        isIndeterminate = initial.names.isEmpty()
    }
    put(meter, gap = 6)
    val captions = mutableListOf<TextView>()
    val icons = mutableListOf<FrameLayout>()
    val list = box()
    val scroll = ScrollView(context)
    if (initial.names.isNotEmpty()) {
        initial.names.forEach { name ->
            list.put(box(true).apply {
                minimumHeight = dp(64)
                val icon = FrameLayout(context)
                icons.add(icon)
                addView(icon, dp(22), dp(22))
                put(box().apply {
                    put(label(name).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    val caption = label("Queued", 14, muted)
                    captions.add(caption)
                    put(caption, gap = 2)
                }, 1f, 12)
            })
        }
        scroll.addView(list)
        addView(scroll, MATCH_PARENT, dp(64 * minOf(4, initial.names.size)))
    }

    lateinit var stop: Button
    val preparing = initial.names.isEmpty()
    stop = pill(if (preparing) "Stop" else "Stop after this chat") {
        if (preparing) Schedule.stop(this@showRun) else Engine.stopAfterChat = true
        stop.isEnabled = false
        stop.text = "Stopping…"
    }
    stop.setTextColor(accent)
    stop.isEnabled = !Engine.stopAfterChat && !Engine.stop
    put(stop, gap = 10)

    var previous = 0
    fun refresh(run: RunProgress) {
        if (initial.names !== run.names || initial.web != run.web) {
            draw()
            return
        }
        val done = run.outcomes.size
        if (run.names.isEmpty()) {
            count.text = run.stage
            return
        }
        count.text = "$done of ${run.names.size} checked"
        meter.progress = done * 100 / run.names.size
        percent.text = "${meter.progress}%"
        for (i in previous..minOf(done, captions.lastIndex)) {
            val result = run.outcomes.getOrNull(i)
            captions[i].text = when (result) {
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
            captions[i].setTextColor(if (result == null) accent else muted)
            val icon = when (result) {
                null -> ProgressBar(context).apply { indeterminateTintList = ColorStateList.valueOf(accent) }
                DeliveryOutcome.CONFIRMED, DeliveryOutcome.RESTORED -> symbol(R.drawable.ic_check_circle, success, 22)
                DeliveryOutcome.NOT_SENT, DeliveryOutcome.REJECTED, DeliveryOutcome.UNCONFIRMED,
                DeliveryOutcome.HELD -> symbol(R.drawable.ic_warning, warning, 22)
                else -> symbol(R.drawable.ic_info, muted, 22)
            }
            icons[i].removeAllViews()
            icons[i].addView(icon, MATCH_PARENT, MATCH_PARENT)
        }
        if (done != previous && done < captions.size) {
            scroll.post { scroll.scrollTo(0, list.getChildAt(done).top - dp(64)) }
        }
        previous = done
    }
    updateRun = ::refresh
    refresh(initial)
}
