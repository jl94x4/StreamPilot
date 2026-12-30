package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The SPTV channel maker's screens, drawn like the rest of the app (Live TV / Settings): the page colour, a small gold label, a big
 * title with a quieter line under it on the left, and on the right cards with a bold title, a dim description and, where it helps,
 * the current value. The focused card goes white like a focused guide cell; the main action is gold.
 */
object NativeSptvUi {
    class Option(val title: String, val desc: String = "", val value: String = "", val primary: Boolean = false, val thumb: String = "")

    private const val DARK = "#101114"

    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    private val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "sptv-img").also { it.isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())

    /** Loads a picture into [iv] without blocking the screen: from the cache, else a background fetch. */
    private fun load(url: String, iv: ImageView) {
        iv.tag = url
        if (url.isEmpty()) { iv.setImageDrawable(null); return }
        cache.get(url)?.let { iv.setImageBitmap(it); return }
        iv.setImageDrawable(null)
        pool.execute {
            val bmp = try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 6000; c.readTimeout = 8000
                val out = ByteArrayOutputStream()
                c.inputStream.use { s -> val buf = ByteArray(8192); var n: Int; while (s.read(buf).also { n = it } > 0) { out.write(buf, 0, n); if (out.size() > 3_000_000) break } }
                val bytes = out.toByteArray()
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } catch (_: Exception) { null }
            if (bmp != null) { cache.put(url, bmp); main.post { if (iv.tag == url) iv.setImageBitmap(bmp) } }
        }
    }

    fun poster(a: Activity, url: String, w: Float, h: Float, radius: Float): ImageView = ImageView(a).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply { cornerRadius = px(a, radius).toFloat(); setColor(Color.argb(28, 255, 255, 255)) }
        clipToOutline = true
        outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, px(a, radius).toFloat()) } }
        load(url, this)
        layoutParams = LinearLayout.LayoutParams(px(a, w), px(a, h))
    }

    /** A narrow screen (a phone held upright): the screens stack, title above the cards, at a size made for the width. */
    private fun phone(a: Activity) = a.resources.displayMetrics.let { it.widthPixels / it.density < 700f }
    private fun u(a: Activity) = a.resources.displayMetrics.widthPixels / (if (phone(a)) 720f else 1920f)

    /** Where a screen's pieces go: the root on a TV, a vertical stack on a phone. */
    private fun host(a: Activity, root: FrameLayout): ViewGroup {
        if (!phone(a)) return root
        (root.findViewWithTag<View>("page") as? LinearLayout)?.let { return it }
        val page = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; tag = "page"; setPadding(px(a, 36f), px(a, 70f), px(a, 36f), px(a, 24f)) }
        root.addView(page, FrameLayout.LayoutParams(-1, -1))
        return page
    }
    private fun px(a: Activity, n: Float) = (n * u(a)).toInt().coerceAtLeast(1)

    private fun label(a: Activity, text: String, size: Float, weight: Int, color: Int, lines: Int = 1, spacing: Float = 0f): TextView = TextView(a).apply {
        this.text = text; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_PX, px(a, size).toFloat()); typeface = NativeFonts.face(a, weight)
        maxLines = lines; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
        if (spacing > 0f) letterSpacing = spacing
    }

    private fun shell(a: Activity): Pair<Dialog, FrameLayout> {
        val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = FrameLayout(a).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(16, 22, 36), NativeTheme.surface, NativeTheme.surface))
        }
        dlg.setContentView(root)
        dlg.window?.apply { setBackgroundDrawable(ColorDrawable(NativeTheme.surface)); setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT); clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND) }
        return dlg to root
    }

    private fun heading(a: Activity, root: FrameLayout, kicker: String, title: String, subtitle: String, titleSize: Float, art: List<String> = emptyList()) {
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        col.addView(label(a, kicker.uppercase(), 21f, 700, NativeTheme.gold, 1, 0.16f))
        col.addView(label(a, title, if (phone(a)) minOf(titleSize * 0.62f, 40f) else titleSize, 800, Color.WHITE, 3).apply { setLineSpacing(0f, 1.05f) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(a, 18f) })
        if (subtitle.isNotBlank()) col.addView(label(a, subtitle, 27f, 500, Color.argb(165, 255, 255, 255), 4).apply { setLineSpacing(0f, 1.25f) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(a, 22f) })
        if (phone(a)) { host(a, root).addView(col, LinearLayout.LayoutParams(-1, -2)); return }
        root.addView(col, FrameLayout.LayoutParams(px(a, 640f), -2).apply { leftMargin = px(a, 135f); topMargin = px(a, 230f) })
        if (art.isNotEmpty()) {
            // a fan of the channel's posters under the title: the first sits in front
            val shown = art.take(5)
            val fan = FrameLayout(a)
            val w = 150f; val h = 225f; val step = 92f
            shown.indices.reversed().forEach { i ->
                val pv = poster(a, shown[i], w, h, 14f)
                pv.rotation = (i - (shown.size - 1) / 2f) * 3f
                pv.elevation = px(a, 6f).toFloat()
                fan.addView(pv, FrameLayout.LayoutParams(px(a, w), px(a, h)).apply { leftMargin = px(a, step * i) })
            }
            root.addView(fan, FrameLayout.LayoutParams(px(a, step * (shown.size - 1) + w), px(a, h)).apply { leftMargin = px(a, 135f); topMargin = px(a, 690f) })
        }
        root.addView(label(a, "Back to cancel", 20f, 500, Color.argb(95, 255, 255, 255)), FrameLayout.LayoutParams(-2, -2).apply { leftMargin = px(a, 135f); topMargin = px(a, 990f) })
    }

    private fun card(a: Activity, o: Option, pick: () -> Unit): View {
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isFocusable = true; isClickable = true
            val vp = if (o.thumb.isNotEmpty()) 14f else if (o.desc.isBlank()) 24f else 20f; setPadding(px(a, 32f), px(a, vp), px(a, 32f), px(a, vp))
        }
        if (o.thumb.isNotEmpty()) box.addView(poster(a, o.thumb, 64f, 96f, 10f).also { (it.layoutParams as LinearLayout.LayoutParams).rightMargin = px(a, 24f) })
        val text = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val t = label(a, o.title, 31f, 700, Color.WHITE, 2)
        text.addView(t)
        val d = if (o.desc.isBlank()) null else label(a, o.desc, 22f, 500, Color.argb(150, 255, 255, 255), 2).also { text.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(a, 7f) }) }
        box.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        val v = if (o.value.isBlank()) null else label(a, o.value, 26f, 600, Color.argb(215, 255, 255, 255), 1).also { box.addView(it, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = px(a, 24f) }) }
        fun style(f: Boolean) {
            val bg = GradientDrawable().apply {
                cornerRadius = px(a, 26f).toFloat()
                when {
                    f -> setColor(Color.WHITE)
                    o.primary -> setColor(NativeTheme.gold)
                    else -> { setColor(Color.argb(16, 255, 255, 255)); setStroke(px(a, 1.5f), Color.argb(26, 255, 255, 255)) }
                }
            }
            box.background = bg
            val dark = f || o.primary
            t.setTextColor(if (dark) Color.parseColor(DARK) else Color.WHITE)
            d?.setTextColor(if (dark) Color.argb(170, 16, 17, 20) else Color.argb(150, 255, 255, 255))
            v?.setTextColor(if (dark) Color.parseColor(DARK) else Color.argb(215, 255, 255, 255))
        }
        style(false)
        box.onFocusChangeListener = View.OnFocusChangeListener { _, f -> style(f) }
        box.setOnClickListener { pick() }
        return box
    }

    /** One screen: [kicker] / [title] / [subtitle] on the left, [options] as cards on the right. Picking one closes the screen and calls [onPick]. */
    fun screen(a: Activity, kicker: String, title: String, subtitle: String, options: List<Option>, focus: Int = 0, titleSize: Float = 64f, art: List<String> = emptyList(), onPick: (Int) -> Unit): Dialog {
        val (dlg, root) = shell(a)
        heading(a, root, kicker, title, subtitle, titleSize, art)
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val cards = options.mapIndexed { i, o -> card(a, o) { dlg.dismiss(); onPick(i) } }
        cards.forEach { list.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(a, 14f) }) }
        val scroll = ScrollView(a).apply { isVerticalScrollBarEnabled = false; clipToPadding = false; setPadding(px(a, 8f), px(a, 8f), px(a, 8f), px(a, 40f)); addView(list) }
        if (phone(a)) host(a, root).addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = px(a, 26f) })
        else root.addView(scroll, FrameLayout.LayoutParams(px(a, 900f), -1).apply { leftMargin = px(a, 900f); topMargin = px(a, 90f); bottomMargin = px(a, 20f) })
        dlg.setOnShowListener { cards.getOrNull(focus.coerceIn(0, cards.size - 1))?.requestFocus() }
        dlg.show()
        return dlg
    }

    /** A line of text to type (the channel name, a number, a search). [done] gets the trimmed text on Done. */
    fun ask(a: Activity, kicker: String, title: String, subtitle: String, current: String, numeric: Boolean, done: (String) -> Unit) {
        val (dlg, root) = shell(a)
        heading(a, root, kicker, title, subtitle, 64f)
        val edit = EditText(a).apply {
            setText(current); setSingleLine(true); setSelection(text.length); isFocusable = true; isFocusableInTouchMode = true
            setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_PX, px(a, 38f).toFloat()); typeface = NativeFonts.face(a, 600)
            if (numeric) inputType = InputType.TYPE_CLASS_NUMBER
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            setPadding(px(a, 32f), px(a, 26f), px(a, 32f), px(a, 26f))
            background = GradientDrawable().apply { cornerRadius = px(a, 26f).toFloat(); setColor(Color.argb(22, 255, 255, 255)); setStroke(px(a, 2f), Color.argb(70, 255, 255, 255)) }
        }
        TvTyping.attach(edit, title)
        val finish = { dlg.dismiss(); done(edit.text.toString().trim()) }
        edit.setOnEditorActionListener { _, _, _ -> finish(); true }
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        col.addView(edit, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(a, 22f) })
        col.addView(card(a, Option("Done", primary = true)) { finish() }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(a, 14f) })
        col.addView(card(a, Option("Cancel")) { dlg.dismiss() }, LinearLayout.LayoutParams(-1, -2))
        if (phone(a)) host(a, root).addView(col, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(a, 30f) })
        else root.addView(col, FrameLayout.LayoutParams(px(a, 860f), -2).apply { leftMargin = px(a, 920f); topMargin = px(a, 330f) })
        dlg.setOnShowListener { edit.requestFocus(); dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE) }
        dlg.show()
    }

    /** A working screen in the same look: the title big, [text] with moving dots under it, and a Cancel card. Dismiss the returned dialog when done. */
    fun busy(a: Activity, kicker: String, title: String, text: String, lines: Int = 2, onCancel: () -> Unit): Dialog {
        val (dlg, root) = shell(a)
        heading(a, root, kicker, title, "", 64f)
        val line = label(a, text, 27f, 500, Color.argb(165, 255, 255, 255), lines)
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        col.addView(line)
        val cancel = card(a, Option("Cancel")) { dlg.cancel() }
        col.addView(cancel, LinearLayout.LayoutParams(if (phone(a)) -1 else px(a, 420f), -2).apply { topMargin = px(a, 36f) })
        if (phone(a)) host(a, root).addView(col, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(a, 40f) })
        else root.addView(col, FrameLayout.LayoutParams(px(a, 640f), -2).apply { leftMargin = px(a, 135f); topMargin = px(a, 420f) })
        dlg.setOnCancelListener { onCancel() }
        var n = 0
        val tick = object : Runnable { override fun run() { if (!dlg.isShowing) return; n = (n + 1) % 4; line.text = text + ".".repeat(n); line.postDelayed(this, 400) } }
        dlg.setOnShowListener { cancel.requestFocus(); line.postDelayed(tick, 400) }
        dlg.show()
        return dlg
    }
}
