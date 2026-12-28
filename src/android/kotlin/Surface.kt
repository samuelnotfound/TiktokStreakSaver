package com.jon2g.tiktokstreaksaver

import android.app.*
import android.content.*
import android.content.res.*
import android.graphics.*
import android.graphics.drawable.*
import android.os.*
import android.util.LruCache
import android.view.*
import android.view.ViewGroup.LayoutParams.*
import android.widget.*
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

open class Surface : Activity() {
    val dark
        get() =
            resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES

    val page
        get() = if (dark) 0xff101012.toInt() else 0xfff2f2f7.toInt()

    val panel
        get() = if (dark) 0xff202024.toInt() else Color.WHITE

    val fg
        get() = if (dark) 0xfff8f8fa.toInt() else 0xff17171b.toInt()

    val muted
        get() = if (dark) 0xffadaeb6.toInt() else 0xff63636d.toInt()

    val inset
        get() = if (dark) 0xff303035.toInt() else 0xffeeeef3.toInt()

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
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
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
        put(
            box().apply {
                background = shape(panel)
                pad(16, 14)
                body()
            },
            gap = 10,
        )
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

    fun pill(title: String, primary: Boolean = false, action: () -> Unit) =
        label(title, 16, if (primary) Color.WHITE else accent, true).apply {
            gravity = Gravity.CENTER
            background = shape(if (primary) accent else inset, 32)
            minHeight = dp(48)
            pad(14, 10)
            press(action)
        }

    fun LinearLayout.button(title: String, primary: Boolean = false, action: () -> Unit) =
        put(pill(title, primary, action), gap = 9)

    fun LinearLayout.action(title: String, value: String = "", color: Int = fg, onTap: () -> Unit) {
        put(
            box(true).apply {
                minimumHeight = dp(47)
                put(label(title, 16, color), 1f)
                if (value.isNotEmpty()) put(label(value, 15, muted))
                put(label("›", 22, muted), gap = 8)
                press(onTap)
            }
        )
    }

    fun switch(value: Boolean, description: String, change: (Boolean) -> Unit) =
        Switch(this).apply {
            contentDescription = description
            isChecked = value
            minHeight = dp(46)
            trackTintList =
                ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(accent, 0xff77777e.toInt()),
                )
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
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

    fun alert() =
        AlertDialog.Builder(
            this,
            if (dark) android.R.style.Theme_Material_Dialog_Alert
            else android.R.style.Theme_Material_Light_Dialog_Alert,
        )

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
