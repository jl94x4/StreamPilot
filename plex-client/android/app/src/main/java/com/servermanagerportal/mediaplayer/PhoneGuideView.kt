package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.OverScroller
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The phone TV guide, laid out as the TV's is: the tabs, the chosen programme with a Watch button, then a timeline grid (channel column on
 * the left, a time ruler on top, programmes as wide as they are long, a line at the time now) that drags and flings both ways.
 */
internal class PhoneGuideView(private val activity: Activity, private val images: NativeHomeImages, private val listener: Listener) : LinearLayout(activity) {
    interface Listener {
        fun onBack()
        fun onTab(id: String)
        fun onGenre(index: Int)
        fun onWatch(k: Int)
        /** A long press on a programme (SPTV: the channel's menu). */
        fun onMenu(k: Int) {}
    }

    class Cell(val k: Int, val title: String, val from: Long, val to: Long, val summary: String, val art: String)
    class Row(val id: String, val num: String, val name: String, val logo: String, val cells: List<Cell>)
    class Tab(val id: String, val label: String)

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = Math.round(v * d)
    private val accent = NativeTheme.accent

    private val heading = label(19f, 800, -1)
    private val head = LinearLayout(activity)
    private val tabStrip = LinearLayout(activity)
    private val tabScroll = strip(tabStrip)
    private val genreStrip = LinearLayout(activity)
    private val genreScroll = strip(genreStrip)
    private val hero = LinearLayout(activity)
    private val heroWords = LinearLayout(activity)
    private val heroArt = ImageView(activity)
    private val heroTitle = label(17f, 800, -1)
    private val heroMeta = label(12f, 600, accent)
    private val heroSummary = label(12f, 400, MUTED)
    private val watch = label(13f, 700, DARK)
    private val grid = Grid(activity)
    /** The layout in place: sideways phones get one slim row for the heading and tabs, and one for the programme. */
    private var wide: Boolean? = null
    private var rows: List<Row> = emptyList()
    private var channelKey = ""
    private var fromKey = 0L
    private var shown: Cell? = null
    private var heroUrl = ""
    private var minLeft = ""
    private var watchLabel = "Watch"
    private var chipKey = ""

    init {
        orientation = VERTICAL
        setBackgroundColor(NativeTheme.page)
        isClickable = true

        head.orientation = HORIZONTAL; head.gravity = Gravity.CENTER_VERTICAL
        val back = label(15f, 700, -1).apply {
            text = "←"; gravity = Gravity.CENTER; contentDescription = "Back"
            background = shape(0x0DFFFFFF, 10f, 0x26FFFFFF)
            setOnClickListener { listener.onBack() }
        }
        head.addView(back, LayoutParams(dp(30f), dp(30f)))
        heading.maxLines = 1; heading.ellipsize = TextUtils.TruncateAt.END
        heading.setPadding(dp(12f), 0, 0, 0)
        head.addView(heading)

        heroArt.scaleType = ImageView.ScaleType.CENTER_CROP
        heroArt.background = shape(0x14FFFFFF, 8f, 0)
        heroArt.clipToOutline = true
        heroWords.orientation = VERTICAL
        heroTitle.maxLines = 1; heroTitle.ellipsize = TextUtils.TruncateAt.END
        heroMeta.maxLines = 1; heroMeta.ellipsize = TextUtils.TruncateAt.END
        heroSummary.setLines(2); heroSummary.ellipsize = TextUtils.TruncateAt.END
        watch.gravity = Gravity.CENTER; watch.setPadding(dp(18f), 0, dp(18f), 0); watch.background = shape(accent, 16f, 0)
        watch.maxLines = 1; watch.ellipsize = TextUtils.TruncateAt.END
        watch.maxWidth = dp(240f)
        watch.setOnClickListener { shown?.let { listener.onWatch(it.k) } }
        hero.background = shape(0x10FFFFFF, 14f, 0x1FFFFFFF)
        arrange()
    }

    /** Stacks the parts for the way the phone is held. */
    private fun arrange() {
        val land = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        if (wide == land) return
        wide = land
        listOf(tabScroll, watch, heroArt, heroTitle, heroMeta, heroSummary, heroWords).forEach { (it.parent as? ViewGroup)?.removeView(it) }
        hero.removeAllViews()
        removeAllViews()
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        head.setPadding(dp(16f), dp(if (land) 4f else 8f), dp(if (land) 0f else 16f), 0)
        addView(head, LayoutParams(match, wrap))
        heroWords.addView(heroTitle); heroWords.addView(heroMeta)
        if (land) {
            head.addView(tabScroll, LayoutParams(0, wrap, 1f))
            hero.gravity = Gravity.CENTER_VERTICAL
            hero.setPadding(dp(12f), dp(5f), dp(8f), dp(5f))
            heroWords.setPadding(0, 0, dp(10f), 0)
            hero.addView(heroWords, LayoutParams(0, wrap, 1f))
            hero.addView(watch, LayoutParams(wrap, dp(32f)))
        } else {
            addView(tabScroll, LayoutParams(match, wrap).apply { topMargin = dp(10f) })
            hero.gravity = Gravity.NO_GRAVITY
            hero.setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            heroWords.setPadding(dp(10f), 0, 0, 0)
            heroWords.addView(heroSummary)
            heroWords.addView(watch, LayoutParams(wrap, dp(32f)).apply { topMargin = dp(6f) })
            hero.addView(heroArt, LayoutParams(dp(112f), dp(63f)))
            hero.addView(heroWords, LayoutParams(0, wrap, 1f))
        }
        addView(hero, LayoutParams(match, wrap).apply { setMargins(dp(16f), dp(if (land) 6f else 10f), dp(16f), 0) })
        addView(genreScroll, LayoutParams(match, wrap).apply { topMargin = dp(if (land) 6f else 8f) })
        addView(grid, LayoutParams(match, 0, 1f).apply { topMargin = dp(if (land) 6f else 10f) })
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        post { arrange() }
    }

    /** Keeps clear of a cut-out or buttons at the sides when the phone is held sideways. */
    override fun onApplyWindowInsets(insets: android.view.WindowInsets): android.view.WindowInsets {
        setPadding(insets.systemWindowInsetLeft, 0, insets.systemWindowInsetRight, 0)
        return insets
    }

    /** Draws the given guide; [reset] (a new tab or genre) goes back to the first channel and the time now. */
    fun bind(server: String, tabs: List<Tab>, tab: String, genres: List<String>, genre: String, guide: List<Row>, minLeftText: String, watchText: String, reset: Boolean) {
        rows = guide; minLeft = minLeftText; watchLabel = watchText.ifEmpty { "Watch" }
        arrange()
        heading.text = listOf("Live TV", server).filter { it.isNotEmpty() }.joinToString("  ·  ")
        // rebuilt only when they change, so a part of the guide arriving does not throw the strips back to their start
        val chips = tabs.joinToString { it.id } + "|" + tab + "|" + genres.joinToString() + "|" + genre
        if (chips != chipKey) {
            chipKey = chips
            tabStrip.removeAllViews()
            tabs.forEach { t -> tabStrip.addView(chip(t.label, t.id == tab) { listener.onTab(t.id) }) }
            genreStrip.removeAllViews()
            genres.forEachIndexed { i, g -> genreStrip.addView(chip(g.ifEmpty { "All" }, g == genre) { listener.onGenre(i) }) }
            genreScroll.visibility = if (genres.isEmpty()) GONE else VISIBLE
        }
        if (reset) { channelKey = ""; fromKey = 0L }
        grid.measureTimes()
        if (reset) grid.home()
        select(find() ?: first())
        grid.invalidate()
    }

    private fun now() = System.currentTimeMillis() / 1000
    private fun live(c: Cell) = c.from <= now() && c.to > now()
    private fun clock(unix: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(unix * 1000))

    private fun find(): Pair<Row, Cell>? {
        val row = rows.firstOrNull { it.id == channelKey } ?: return null
        val cell = row.cells.firstOrNull { it.from == fromKey } ?: return null
        return if (cell.to in 1..now()) null else row to cell
    }

    private fun first(): Pair<Row, Cell>? = rows.firstOrNull { it.cells.isNotEmpty() }?.let { r -> r to (r.cells.firstOrNull { live(it) } ?: r.cells.first()) }

    private fun select(pick: Pair<Row, Cell>?) {
        val row = pick?.first
        val cell = pick?.second
        shown = cell
        channelKey = row?.id.orEmpty()
        fromKey = cell?.from ?: 0L
        if (row == null || cell == null) return
        heroTitle.text = cell.title
        val time = if (cell.from > 0) clock(cell.from) + (if (cell.to > 0) " – " + clock(cell.to) else "") else ""
        val left = if (live(cell)) minLeft.replace("{n}", ((cell.to - now() + 59) / 60).toString()) else ""
        heroMeta.text = listOf(time, left, row.name).filter { it.isNotEmpty() }.joinToString("  ·  ")
        heroSummary.text = cell.summary
        // a programme that has not started: the channel is what can be watched
        watch.text = if (live(cell)) "▶  $watchLabel" else "▶  $watchLabel ${row.name}"
        val url = cell.art.ifEmpty { row.logo }
        if (url != heroUrl) {
            heroUrl = url
            heroArt.setImageDrawable(null)
            heroArt.scaleType = if (cell.art.isEmpty()) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            if (url.isNotEmpty()) images.load(url, heroArt, dp(224f), dp(126f))
        }
    }

    private fun label(size: Float, weight: Int, color: Int) = TextView(activity).apply {
        typeface = NativeFonts.face(activity, weight)
        textSize = size
        setTextColor(color)
        includeFontPadding = false
        setPadding(0, dp(1.5f), 0, dp(1.5f))
    }

    private fun shape(fill: Int, radius: Float, stroke: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radius * d
        if (stroke != 0) setStroke(Math.max(1, dp(1f)), stroke)
    }

    private fun strip(inner: LinearLayout) = HorizontalScrollView(activity).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        setPadding(dp(16f), 0, dp(16f), 0)
        inner.orientation = HORIZONTAL
        addView(inner)
    }

    private fun chip(text: String, on: Boolean, tap: () -> Unit) = label(14f, 700, if (on) DARK else -1).apply {
        this.text = text
        gravity = Gravity.CENTER
        setPadding(dp(16f), 0, dp(16f), 0)
        minWidth = dp(64f)
        background = shape(if (on) accent else 0x14FFFFFF, 18f, if (on) 0 else 0x26FFFFFF)
        layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36f)).apply { marginEnd = dp(8f) }
        setOnClickListener { tap() }
    }

    /** A page's own scroller, for pull to refresh. */
    open class Page(context: Context) : View(context)

    private inner class Grid(context: Activity) : Page(context) {
        override fun canScrollVertically(direction: Int) = if (direction < 0) sy > 0.5f else sy < maxY() - 0.5f

        private val channelW = 84f * d
        private val rulerH = 28f * d
        private val rowH = 60f * d
        private val perMin = 4f * d
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val words = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val box = RectF()
        private val logos = HashMap<String, Bitmap?>()
        private val scroller = OverScroller(context)
        private var sx = 0f
        private var sy = 0f
        private var start = 0L
        private var end = 0L
        /** 0 until a drag has shown which way it goes, then 1 sideways or 2 up and down. */
        private var axis = 0
        private var inset = 0

        private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { scroller.forceFinished(true); axis = 0; return true }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (axis == 0) axis = if (Math.abs(dx) > Math.abs(dy)) 1 else 2
                if (axis == 1) sx = (sx + dx).coerceIn(0f, maxX()) else sy = (sy + dy).coerceIn(0f, maxY())
                invalidate()
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                scroller.fling(sx.toInt(), sy.toInt(), if (axis == 1) -vx.toInt() else 0, if (axis == 2) -vy.toInt() else 0, 0, maxX().toInt(), 0, maxY().toInt())
                postInvalidateOnAnimation()
                return true
            }
            override fun onSingleTapUp(e: MotionEvent): Boolean { tap(e.x, e.y); return true }
            override fun onLongPress(e: MotionEvent) {
                if (e.y < rulerH) return
                val row = rows.getOrNull(((e.y - rulerH + sy) / rowH).toInt()) ?: return
                val cell = row.cells.firstOrNull { live(it) } ?: row.cells.firstOrNull() ?: return
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                listener.onMenu(cell.k)
            }
        })

        private val tick = object : Runnable {
            override fun run() { measureTimes(); invalidate(); postDelayed(this, 30_000) }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); postDelayed(tick, 30_000) }
        override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

        /** The grid starts at the last half hour and runs to the end of what was read (four hours at most). */
        fun measureTimes() {
            val from = now() / 1800 * 1800
            if (start != 0L && from != start) sx = (sx - (from - start) / 60f * perMin).coerceAtLeast(0f)
            start = from
            val last = rows.maxOfOrNull { r -> r.cells.maxOfOrNull { it.to } ?: 0L } ?: 0L
            end = last.coerceIn(start + 2 * 3600, start + 5 * 3600)
            sx = sx.coerceIn(0f, maxX()); sy = sy.coerceIn(0f, maxY())
        }

        fun home() { scroller.forceFinished(true); sx = 0f; sy = 0f }

        private fun maxX() = Math.max(0f, (end - start) / 60f * perMin - (width - channelW))
        private fun maxY() = Math.max(0f, rows.size * rowH + rulerH + inset - height)
        private fun xOf(t: Long) = channelW + (t - start) / 60f * perMin - sx

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            inset = rootWindowInsets?.systemWindowInsetBottom ?: 0
            measureTimes()
        }

        override fun computeScroll() {
            if (scroller.computeScrollOffset()) {
                sx = scroller.currX.toFloat(); sy = scroller.currY.toFloat()
                postInvalidateOnAnimation()
            }
        }

        @Suppress("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            gestures.onTouchEvent(e)
            return true
        }

        private fun tap(x: Float, y: Float) {
            if (y < rulerH) return
            val row = rows.getOrNull(((y - rulerH + sy) / rowH).toInt()) ?: return
            val cell = if (x < channelW) row.cells.firstOrNull { live(it) } ?: row.cells.firstOrNull()
                else (start + ((x - channelW + sx) / perMin * 60f).toLong()).let { at -> row.cells.firstOrNull { it.from <= at && (it.to > at || it.to == 0L) } }
            if (cell == null) return
            playSoundEffect(android.view.SoundEffectConstants.CLICK)
            if (cell.from == 0L && cell.to == 0L) { listener.onWatch(cell.k); return } // "Make a channel": no time, nothing to select
            // a second tap on the programme on now is the same as Watch
            if (x >= channelW && row.id == channelKey && cell.from == fromKey && live(cell)) { listener.onWatch(cell.k); return }
            select(row to cell)
            invalidate()
        }

        private fun logo(url: String): Bitmap? {
            if (url.isEmpty()) return null
            if (!logos.containsKey(url)) {
                logos[url] = null
                images.get(url, dp(72f), dp(72f)) { b -> if (b != null) { logos[url] = b; invalidate() } }
            }
            return logos[url]
        }

        private fun write(c: Canvas, text: String, x: Float, baseline: Float, size: Float, weight: Int, color: Int, max: Float) {
            if (max < 8f * d || text.isEmpty()) return
            words.typeface = NativeFonts.face(context, weight)
            words.textSize = size * d
            words.color = color
            c.drawText(TextUtils.ellipsize(text, words, max, TextUtils.TruncateAt.END).toString(), x, baseline, words)
        }

        private fun rect(c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int, radius: Float = 0f) {
            fill.color = color
            box.set(l, t, r, b)
            c.drawRoundRect(box, radius, radius, fill)
        }

        override fun onDraw(c: Canvas) {
            if (end <= start) return
            val w = width.toFloat()
            val h = height.toFloat()
            val at = now()
            val first = (sy / rowH).toInt().coerceAtLeast(0)
            val last = Math.min(rows.size - 1, ((sy + h) / rowH).toInt() + 1)
            // programmes
            c.save()
            c.clipRect(channelW, rulerH, w, h)
            for (i in first..last) {
                val row = rows[i]
                val top = rulerH + i * rowH - sy
                row.cells.forEach { cell ->
                    val l = xOf(Math.max(start, cell.from))
                    val r = xOf(Math.min(end, if (cell.to > 0) cell.to else end)) - 3f * d
                    if (r <= channelW || l >= w || r <= l) return@forEach
                    val picked = row.id == channelKey && cell.from == fromKey
                    val on = cell.from <= at && cell.to > at
                    rect(c, l, top + 3f * d, r, top + rowH - 3f * d, if (picked) -1 else if (on) (accent and 0x00FFFFFF) or 0x2E000000 else 0x10FFFFFF, 8f * d)
                    // the title stays in view while its programme is partly scrolled away
                    val tx = Math.max(l, channelW) + 8f * d
                    val room = r - tx - 6f * d
                    write(c, cell.title, tx, top + 26f * d, 12.5f, 600, if (picked) DARK else -1, room)
                    write(c, if (cell.from > 0) clock(cell.from) else "", tx, top + 43f * d, 11f, 400, if (picked) 0xB318181B.toInt() else MUTED, room)
                    if (on && cell.to > cell.from) {
                        val px = xOf(Math.min(at, cell.to))
                        if (px > l) rect(c, l + 6f * d, top + rowH - 8f * d, Math.min(px, r - 6f * d), top + rowH - 5.5f * d, accent, 2f * d)
                    }
                }
            }
            c.restore()
            // the time now
            val nx = xOf(at)
            if (nx >= channelW && nx <= w) rect(c, nx - d, rulerH - 6f * d, nx + d, Math.min(h, rulerH + rows.size * rowH - sy), accent)
            // channel column
            rect(c, 0f, rulerH, channelW - 3f * d, h, NativeTheme.page)
            c.save()
            c.clipRect(0f, rulerH, channelW, h)
            for (i in first..last) {
                val row = rows[i]
                val top = rulerH + i * rowH - sy
                rect(c, 8f * d, top + 3f * d, channelW - 4f * d, top + rowH - 3f * d, 0x0FFFFFFF, 8f * d)
                val art = logo(row.logo)
                val side = 28f * d
                if (art != null) {
                    val s = Math.min(side * 1.6f / art.width, side / art.height)
                    val bw = art.width * s
                    val bh = art.height * s
                    val cx = (channelW + 4f * d) / 2f
                    box.set(cx - bw / 2f, top + 7f * d + (side - bh) / 2f, cx + bw / 2f, top + 7f * d + (side + bh) / 2f)
                    fill.color = -1
                    c.drawBitmap(art, null, box, fill)
                }
                val text = listOf(row.num, row.name).filter { it.isNotEmpty() }.joinToString(" ")
                write(c, if (art != null) text else row.num, 14f * d, top + (if (art != null) 49f else 26f) * d, 10f, 700, if (art != null) MUTED else -1, channelW - 24f * d)
                if (art == null) write(c, row.name, 14f * d, top + 43f * d, 10.5f, 500, MUTED, channelW - 24f * d)
            }
            c.restore()
            // ruler
            rect(c, 0f, 0f, w, rulerH, NativeTheme.page)
            write(c, "NOW", 16f * d, 18f * d, 11f, 800, accent, channelW)
            c.save()
            c.clipRect(channelW, 0f, w, rulerH)
            var t = start
            while (t < end) {
                val x = xOf(t)
                if (x > -60f * d && x < w) {
                    rect(c, x, 8f * d, x + d, rulerH, 0x26FFFFFF)
                    write(c, clock(t), x + 6f * d, 18f * d, 11.5f, 600, MUTED, 60f * d)
                }
                t += 1800
            }
            c.restore()
        }
    }

    private companion object {
        const val MUTED = 0xA6FFFFFF.toInt()
        const val DARK = 0xFF18181B.toInt()
    }
}
