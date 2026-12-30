package com.samuelnotfound.tiktokstreaksaver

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
import org.json.JSONObject

private data class Photo(val url: String, val bitmap: Bitmap)

private class Fetch(val url: String) {
    var onExpired: (() -> Unit)? = null
}

// Rows subscribe to the account, not a particular download. A fresh CDN URL
// can replace an in-flight request while the same ImageView stays on screen.
private val photoViews = java.util.WeakHashMap<ImageView, String>()
private val photos = LruCache<String, Photo>(80)
private val loading = mutableMapOf<String, Fetch>()

private val photoQueue = Executors.newSingleThreadExecutor()
private var photoFiles: PhotoFiles? = null

fun initializePhotoFiles(root: java.io.File) {
    photoFiles = PhotoFiles(root)
}

private val photoRetries = PhotoRetries()

fun forgetPhoto(id: String) {
    photoRetries.forget(id)
    if (id.isEmpty()) return
    photos.remove("id:$id")
    loading.remove("id:$id")
    photoViews.entries.removeAll { it.value == "id:$id" }
    photoQueue.execute { photoFiles?.remove(id) }
}

fun clearPhotos() {
    photoRetries.clear()
    photos.evictAll()
    photoViews.clear()
    loading.clear()
    photoQueue.execute { photoFiles?.clear() }
}

private val downloads = Executors.newFixedThreadPool(4)
private val profileLookups = Executors.newFixedThreadPool(2)

// Keep profile page requests from occupying the slots used to decode visible photos.
fun preloadPhotos(store: Store) {
    if (Preview.enabled || store.prefs.flag("auth_required")) return
    val account = JSONObject(store.prefs.getString("profile", "{}") ?: "{}")
    val accountId = account.str("id")
    val url = account.str("avatar")
    val handle = account.str("username").removePrefix("@")
    fun refreshAccount() {
        if (accountId.isEmpty() || handle.isBlank() || !photoRetries.claim(accountId, url, now())) return
        val session = cookies() ?: return
        fetchPublicProfile(handle) { profile ->
            if (profile == null || profile.str("id") != accountId || profile.str("avatar").isBlank() ||
                store.prefs.flag("auth_required") || cookies() != session) return@fetchPublicProfile
            val current = JSONObject(store.prefs.getString("profile", "{}") ?: "{}")
            if (current.str("id") != accountId || current.str("avatar") != url) return@fetchPublicProfile
            current.put("avatar", profile.str("avatar"))
            store.prefs.edit().putString("profile", current.toString()).apply()
            loadPhoto(profile.str("avatar"), accountId)
            Engine.updated?.invoke()
        }
    }
    if (url.isBlank()) refreshAccount()
    loadPhoto(url, accountId, onExpired = ::refreshAccount)
    for (row in store.friends()) {
        if (row.group) continue
        preloadFriendPhoto(store, row)
    }
}

fun preloadFriendPhoto(store: Store, row: JSONObject) {
    if (row.group || Preview.enabled || store.prefs.flag("auth_required")) return
    val canLookup = now() >= row.optLong("profileNext")
    val key = row.peer.ifBlank { row.id }
    if ((row.avatar.isBlank() && photoRetries.claim(key, "", now())) ||
        (canLookup && row.displayName.isBlank())) requestProfile(store, row)
    loadPhoto(row.avatar, row.peer, onExpired = {
        if (row.avatar.isNotBlank() && !store.prefs.flag("auth_required") &&
            photoRetries.claim(key, row.avatar, now()))
            requestProfile(store, row)
    })
}

private fun loadPhoto(address: String, peerId: String, view: ImageView? = null,
                      onExpired: (() -> Unit)? = null) {
    if (Preview.enabled || (peerId.isEmpty() && address.isEmpty())) return
    // A new CDN URL can still identify the same person. Keep their last decoded image visible.
    val key = if (peerId.isNotEmpty()) "id:$peerId" else "url:$address"
    if (view != null) photoViews[view] = key
    val cached = photos.get(key)
    if (cached != null) view?.setImageBitmap(cached.bitmap)
    if (cached != null && (address.isBlank() || cached.url == address)) return
    val pending = loading[key]
    if (pending != null && (pending.url == address || address.isBlank())) {
        if (onExpired != null) pending.onExpired = onExpired
        return
    }
    val fetch = Fetch(address).also { it.onExpired = onExpired }
    loading[key] = fetch
    val main = Handler(Looper.getMainLooper())

    fun display(bitmap: Bitmap, source: String) {
        photos.put(key, Photo(source, bitmap))
        photoViews.forEach { (target, account) ->
            if (account == key) target.setImageBitmap(bitmap)
        }
    }

    fun refresh() {
        if (address.isBlank()) {
            loading.remove(key)
            return
        }
        downloads.execute {
            val bitmap = runCatching { photo(address) }.getOrNull()
            main.post {
                if (loading[key] !== fetch) return@post
                loading.remove(key)
                if (bitmap == null) {
                    fetch.onExpired?.invoke()
                    return@post
                }
                display(bitmap, address)
                if (peerId.isNotEmpty()) photoQueue.execute {
                    val bytes = java.io.ByteArrayOutputStream()
                    if (bitmap.compress(Bitmap.CompressFormat.JPEG, 88, bytes))
                        photoFiles?.write(peerId, bytes.toByteArray())
                }
            }
        }
    }

    if (cached == null && peerId.isNotEmpty()) {
        photoQueue.execute {
            val saved = photoFiles?.read(peerId)?.let { decodePhoto(it) }
            main.post {
                if (loading[key] !== fetch) return@post
                if (saved != null) display(saved, "")
                refresh()
            }
        }
    } else refresh()
}

private fun photo(address: String): Bitmap? =
    publicBytes(URL(address), image = true)?.let { decodePhoto(it) }

private fun trustedImage(url: URL): Boolean {
    if (
        url.protocol != "https" || url.userInfo != null || url.port !in listOf(-1, 443) ||
            listOf(
                    "tiktokcdn.com",
                    "tiktokcdn-us.com",
                    "tiktokcdn-eu.com",
                    "byteimg.com",
                    "ibyteimg.com",
                    "tiktokv.com",
                    "byteoversea.com",
                    "tiktok.com",
                )
                .none { url.host == it || url.host.endsWith("." + it) }
    )
        return false
    return true
}

private fun decodePhoto(bytes: ByteArray): Bitmap? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    if (opts.outWidth !in 1..8192 || opts.outHeight !in 1..8192) return null
    opts.inJustDecodeBounds = false
    opts.inSampleSize = 1
    while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 320) opts.inSampleSize *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
}

private fun publicBytes(url: URL, image: Boolean = false, redirects: Int = 2): ByteArray? {
    if (image && !trustedImage(url)) return null
    val net = url.openConnection() as HttpsURLConnection
    return try {
        net.instanceFollowRedirects = false
        net.readTimeout = 6000
        net.connectTimeout = 6000
        net.useCaches = false
        if (image && redirects > 0 && net.responseCode in listOf(301, 302, 303, 307, 308)) {
            val location = net.getHeaderField("Location") ?: return null
            return publicBytes(URL(url, location), image = true, redirects = redirects - 1)
        }
        if (net.responseCode != 200 || net.contentLength > 4194304) return null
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
    } finally {
        net.disconnect()
    }
}

// Public pages and images use a separate connection without the signed-in WebView session.
// A manual lookup has its own native session. It cannot prepare a send.
fun lookupFriend(username: String, session: String, done: (JSONObject?) -> Unit) {
    val main = Handler(Looper.getMainLooper())
    profileLookups.execute {
        val profile = runCatching {
            val ptr = Native.open(session.toByteArray())
            if (ptr == 0L) return@runCatching null
            try {
                Native.profile(ptr, username.toByteArray(), 1)?.decodeToString()?.let { JSONObject(it) }
            } finally {
                Native.close(ptr)
            }
        }.getOrNull()
        main.post { done(profile) }
    }
}

fun fetchPublicProfile(username: String, done: (JSONObject?) -> Unit) {
    if (Preview.enabled || !username.matches(Regex("[a-zA-Z0-9_.]+"))) return done(null)
    val main = Handler(Looper.getMainLooper())
    profileLookups.execute {
        val profile =
            runCatching {
                    val html =
                        publicBytes(URL("https://www.tiktok.com/@$username"))
                            ?: return@runCatching null
                    publicUser(html.decodeToString(), username)
                }
                .getOrNull()
        main.post { done(profile) }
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

    val warning
        get() = if (dark) 0xffffd54f.toInt() else 0xffa36a00.toInt()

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

    fun TextView.showValue(value: String) {
        if (text.toString() != value) text = value
        visibility = if (value.isEmpty()) View.GONE else View.VISIBLE
    }

    fun LinearLayout.section(value: String) =
        label(value, 14, muted, true).apply { pad(14, 0) }.also { put(it, gap = 22) }

    fun LinearLayout.footer(value: String) =
        put(label(value, 13, muted).apply { pad(14, 0) }, gap = 7)

    fun LinearLayout.form(block: LinearLayout.() -> Unit) {
        card(vertical = 5, gap = 8, body = block)
    }

    fun LinearLayout.card(vertical: Int = 14, gap: Int = 16, body: LinearLayout.() -> Unit) {
        val content =
            box().apply {
                pad(18, vertical)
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
        put(card, gap = gap)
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
            val ink = if (primary) Color.WHITE else fg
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

    fun textButton(title: String, icon: Int = 0, action: () -> Unit) =
        pill(title, iconRes = icon, action = action).apply {
            setTextColor(accent)
            iconTint = ColorStateList.valueOf(accent)
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            pad(8, 8)
            minHeight = dp(48)
        }

    fun LinearLayout.button(
        title: String,
        primary: Boolean = false,
        icon: Int = 0,
        action: () -> Unit,
    ) = put(pill(title, primary, icon, action), gap = 11)

    fun LinearLayout.action(
        title: String,
        value: String = "",
        color: Int = fg,
        icon: Int = 0,
        onTap: () -> Unit,
    ) {
        put(
            box(true).apply {
                minimumHeight = dp(58)
                if (icon != 0) put(symbol(icon, accent, 22))
                put(label(title, 16, color), 1f, if (icon != 0) 13 else 0)
                if (value.isNotEmpty()) put(label(value, 15, muted), gap = 8)
                if (color == fg)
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

    fun LinearLayout.option(title: String, on: Boolean, icon: Int = 0, change: (Boolean) -> Unit) {
        val toggle = switch(on, title, change)
        put(
            box(true).apply {
                minimumHeight = dp(58)
                if (icon != 0) put(symbol(icon, accent, 22))
                put(label(title), 1f, if (icon != 0) 13 else 0)
                put(toggle, gap = 10)
                press { toggle.toggle() }
            }
        )
    }

    fun portrait(name: String, address: String, side: Int, peerId: String, group: Boolean = false) =
        FrameLayout(this).apply {
            background = shape(getColor(R.color.selection), side)
            clipToOutline = true
            val params = FrameLayout.LayoutParams(dp(side), dp(side))
            if (group) {
                addView(
                    symbol(R.drawable.ic_friends, accent, 23),
                    FrameLayout.LayoutParams(dp(23), dp(23), Gravity.CENTER),
                )
            } else {
                addView(
                    label(name.trimStart('@').take(1).uppercase(), 19, accent, true).apply {
                        gravity = Gravity.CENTER
                    },
                    params,
                )
            }
            if (group || Preview.enabled || (peerId.isEmpty() && address.isEmpty())) return@apply
            val view = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            addView(view, params)
            loadPhoto(address, peerId, view)
        }

    fun symbol(icon: Int, color: Int, size: Int) =
        ImageView(this).apply {
            setImageResource(icon)
            setColorFilter(color)
            adjustViewBounds = true
            maxWidth = dp(size)
            maxHeight = dp(size)
            minimumWidth = dp(size)
            minimumHeight = dp(size)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    fun flame(color: Int, size: Int) = symbol(R.drawable.ic_flame, color, size)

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
