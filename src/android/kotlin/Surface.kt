package com.jon2g.tiktokstreaksaver

import android.content.*
import android.content.res.*
import android.graphics.*
import android.graphics.drawable.*
import android.os.*
import android.util.LruCache
import android.view.*
import android.view.ViewGroup.LayoutParams.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import java.net.URL
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

private val photos = LruCache<String, Bitmap>(60)
private val downloads = Executors.newFixedThreadPool(3)

private fun photo(address: String): Bitmap? {
    val url = URL(address)
    if (
        url.protocol != "https" ||
            listOf(
                    "tiktokcdn.com",
                    "tiktokcdn-us.com",
                    "tiktokcdn-eu.com",
                    "byteimg.com",
                    "ibyteimg.com",
                    "tiktokv.com",
                    "tiktok.com",
                )
                .none { url.host == it || url.host.endsWith("." + it) }
    )
        return null
    val net = url.openConnection() as HttpsURLConnection
    return try {
        net.instanceFollowRedirects = false
        net.readTimeout = 6000
        net.connectTimeout = 6000
        if (net.responseCode != 200 || net.contentLength > 4194304) return null
        val bytes =
            net.inputStream.use { input ->
                val stream = java.io.ByteArrayOutputStream()
                val block = ByteArray(16384)
                while (true) {
                    val count = input.read(block)
                    if (count < 0) break
                    if (count + stream.size() > 4194304) return null
                    stream.write(block, 0, count)
                }
                stream.toByteArray()
            }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth !in 1..8192 || opts.outHeight !in 1..8192) return null
        opts.inJustDecodeBounds = false
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 320) opts.inSampleSize *=
            2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.also { photos.put(address, it) }
    } finally {
        net.disconnect()
    }
}

open class Surface : AppCompatActivity() {
    val dark
        get() =
            resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES

    val page
        get() = getColor(R.color.page)

    val panel
        get() = getColor(R.color.panel)

    val fg
        get() = getColor(R.color.ink)

    val muted
        get() = getColor(R.color.muted)

    val inset
        get() = getColor(R.color.inset)

    val accent = 0xfffe2c55.toInt()
    val orange
        get() = if (dark) 0xffff9933.toInt() else 0xffc65400.toInt()

    val success
        get() = if (dark) 0xff49da91.toInt() else 0xff008048.toInt()

    fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    fun shape(color: Int, r: Int = 22) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(r).toFloat()
        }

    fun box(horizontal: Boolean = false) =
        LinearLayout(this).apply {
            orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }

    fun View.pad(h: Int, v: Int) {
        setPadding(dp(h), dp(v), dp(h), dp(v))
    }

    fun LinearLayout.put(v: View, weight: Float = 0f, gap: Int = 0) {
        val row = orientation == LinearLayout.HORIZONTAL
        addView(
            v,
            LinearLayout.LayoutParams(
                    if (row) if (weight > 0f) 0 else WRAP_CONTENT else MATCH_PARENT,
                    WRAP_CONTENT,
                    weight,
                )
                .apply { if (row) marginStart = dp(gap) else topMargin = dp(gap) },
        )
    }

    fun label(value: String, size: Int = 16, c: Int = fg, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(c)
            if (bold)
                typeface =
                    if (size >= 18) Typeface.DEFAULT_BOLD
                    else Typeface.create("sans-serif-medium", Typeface.NORMAL)
            if (size >= 20) letterSpacing = -0.025f
        }

    fun LinearLayout.line(
        value: String,
        size: Int = 16,
        c: Int = fg,
        bold: Boolean = false,
        gap: Int = 0,
    ) = put(label(value, size, c, bold), gap = gap)

    fun LinearLayout.note(value: String) = line(value, 13, muted, gap = 4)

    fun LinearLayout.section(value: String) = line(value, 14, muted, true, 20)

    fun LinearLayout.card(body: LinearLayout.() -> Unit) {
        val content =
            box().apply {
                pad(17, 13)
                body()
            }
        val card =
            MaterialCardView(this@Surface).apply {
                setCardBackgroundColor(panel)
                radius = dp(24).toFloat()
                strokeWidth = 0
                cardElevation = 0f
                preventCornerOverlap = false
                addView(content, MATCH_PARENT, WRAP_CONTENT)
            }
        put(card, gap = 12)
    }

    fun LinearLayout.rule() {
        addView(
            View(context).apply { setBackgroundColor(inset) },
            LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply {
                topMargin = dp(7)
                bottomMargin = dp(7)
            },
        )
    }

    fun View.press(click: () -> Unit) {
        foreground =
            RippleDrawable(ColorStateList.valueOf(0x22888888), null, shape(Color.WHITE, 18))
        setOnClickListener { click() }
    }

    fun pill(title: String, primary: Boolean = false, iconRes: Int = 0, action: () -> Unit) =
        MaterialButton(this).apply {
            text = title
            isAllCaps = false
            textSize = 16f
            letterSpacing = 0f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            minWidth = 0
            minHeight = dp(if (primary) 54 else 50)
            gravity = Gravity.CENTER
            insetTop = 0
            insetBottom = 0
            cornerRadius = dp(32)
            pad(16, 12)
            val ink =
                if (primary) Color.WHITE else if (title == "Import from TikTok") accent else fg
            setTextColor(ink)
            backgroundTintList = ColorStateList.valueOf(if (primary) accent else inset)
            rippleColor = ColorStateList.valueOf(if (primary) 0x38ffffff else 0x28888888)
            elevation = 0f
            if (iconRes != 0) {
                setIconResource(iconRes)
                iconSize = dp(21)
                iconPadding = dp(9)
                iconTint = ColorStateList.valueOf(ink)
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            }
            setOnClickListener { action() }
        }

    fun LinearLayout.button(
        title: String,
        primary: Boolean = false,
        icon: Int = 0,
        action: () -> Unit,
    ) = put(pill(title, primary, icon, action), gap = 11)

    fun LinearLayout.action(title: String, value: String = "", color: Int = fg, onTap: () -> Unit) {
        put(
            box(true).apply {
                minimumHeight = dp(51)
                put(label(title, 16, color), 1f)
                if (value.isNotEmpty()) put(label(value, 15, muted))
                put(
                    ImageView(context).apply {
                        setImageResource(R.drawable.ic_chevron)
                        setColorFilter(muted)
                        adjustViewBounds = true
                        maxWidth = dp(18)
                        maxHeight = dp(18)
                    },
                    gap = 6,
                )
                press(onTap)
            }
        )
    }

    fun switch(value: Boolean, description: String, change: (Boolean) -> Unit) =
        MaterialSwitch(this).apply {
            contentDescription = description
            isChecked = value
            minHeight = dp(48)
            setOnCheckedChangeListener { _, on -> change(on) }
        }

    fun LinearLayout.option(title: String, on: Boolean, change: (Boolean) -> Unit) {
        val toggle = switch(on, title, change)
        put(
            box(true).apply {
                put(label(title), 1f)
                put(toggle, gap = 10)
                press { toggle.toggle() }
            }
        )
    }

    fun portrait(name: String, address: String, side: Int = 48) =
        FrameLayout(this).apply {
            background = shape(inset, side)
            clipToOutline = true
            val params = FrameLayout.LayoutParams(dp(side), dp(side))
            addView(
                label(name.trimStart('@').take(1).uppercase(), 20, accent, true).apply {
                    gravity = Gravity.CENTER
                },
                params,
            )
            if (address.isNotBlank() && !Preview.enabled) {
                val view = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                addView(view, params)
                val cached = photos.get(address)
                if (cached != null) view.setImageBitmap(cached)
                else
                    downloads.execute {
                        val b = runCatching { photo(address) }.getOrNull()
                        if (b != null) view.post { view.setImageBitmap(b) }
                    }
            }
        }

    fun flame(color: Int, size: Int): View =
        object : View(this) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

            override fun onMeasure(w: Int, h: Int) {
                setMeasuredDimension(dp(size), dp(size))
            }

            override fun onDraw(canvas: Canvas) {
                canvas.scale(width / 24f, height / 24f)
                val path =
                    Path().apply {
                        moveTo(10f, 1f)
                        cubicTo(11f, 7f, 4f, 9f, 4f, 15f)
                        cubicTo(4f, 19f, 7f, 23f, 12f, 23f)
                        cubicTo(22f, 23f, 23f, 11f, 16f, 7f)
                        quadTo(17f, 10f, 15f, 11f)
                        quadTo(16f, 5f, 10f, 1f)
                    }
                canvas.drawPath(path, paint)
                paint.color = 0x99ffffff.toInt()
                canvas.drawOval(9f, 14f, 15f, 21f, paint)
                paint.color = color
            }
        }

    fun alert() = MaterialAlertDialogBuilder(this)

    fun confirm(title: String, info: String, yes: String, action: () -> Unit) {
        alert()
            .setTitle(title)
            .setMessage(info)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(yes) { _, _ -> action() }
            .show()
    }

    fun tip(value: String) {
        Toast.makeText(this, value, Toast.LENGTH_SHORT).show()
    }
}
