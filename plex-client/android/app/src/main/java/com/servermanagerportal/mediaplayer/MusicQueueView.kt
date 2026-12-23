package com.servermanagerportal.mediaplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import android.view.View
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** One queued song as the player's own routes describe it. Blocking. */
internal fun queueRowFor(context: Context, key: String, server: String?): JSONObject? =
    playerRoutes(context).handle("/api/media-player/queue/row/$key", "GET", if (server.isNullOrBlank()) "" else "server=$server", JSONObject(), setOf("all"))

/** What the Queue screen needs from the player. */
interface MusicQueueHost {
    fun musicQueue(): List<String>
    fun musicKey(): String
    /** One queued song (title, showTitle, durationMs, thumb). Blocking: called off the UI thread. */
    fun musicRow(key: String): JSONObject?
    fun musicPicture(url: String): Bitmap?
    fun musicArt(): Bitmap?
    fun musicTitle(): String
    fun musicAlbumLine(): String
    fun musicFormat(): String
    fun musicClock(): String?
    fun musicPositionMs(): Long
    fun musicDurationMs(): Long
    fun musicPlaying(): Boolean
    fun musicVinyl(): Boolean
    /** 0 = off, 1 = this song, 2 = the queue. */
    fun musicRepeat(): Int
    fun musicAccent(): Int
    fun musicToggle()
    fun musicNext()
    fun musicPrevious()
    fun musicPlay(key: String)
    fun musicShuffle()
    fun musicCycleRepeat()
    fun musicMore()
    fun musicSeekBy(deltaMs: Long)
}

/**
 * The music player's "Queue" screen: the cover with our disc turning behind it, the song and its controls on the left, what is
 * playing and what comes next on the right. Everything is drawn in 1920 x 1080 units. The activity hands it the remote's arrows
 * and OK ([onKey]); Back and the media keys stay the player's own.
 */
internal class MusicQueueView(context: Context, private val host: MusicQueueHost) : View(context) {
    private class Row(val title: String, val artist: String, val durationMs: Long, val thumb: String)

    private val rows = ConcurrentHashMap<String, Row>()
    private val thumbs = ConcurrentHashMap<String, Bitmap>()
    private val asked: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val loader = Executors.newFixedThreadPool(2)

    private var queue: List<String> = emptyList()
    private var current = 0

    /** 0 = the progress bar, 1 = the buttons, 2 = the queue. */
    private var zone = 1
    private var button = PLAY
    private var row = 0
    private var scroll = 0f

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val path = Path()
    private val matrix = Matrix()

    private var tintFor: Bitmap? = null
    private var tint1 = Color.rgb(46, 30, 40)
    private var tint2 = Color.rgb(20, 22, 44)
    private var angle = 0f
    private var drawnAt = 0L

    private fun font(weight: Int) = NativeHomeView.font(context, weight)

    /** The player changed (song, queue, state): read it again. */
    fun refresh() {
        val keys = host.musicQueue()
        val key = host.musicKey()
        queue = if (keys.contains(key)) keys else listOf(key)
        current = queue.indexOf(key).coerceAtLeast(0)
        row = row.coerceIn(0, (queue.size - 1 - current).coerceAtLeast(0))
        for (i in current until minOf(queue.size, current + LOAD_AHEAD)) load(queue[i])
        invalidate()
    }

    private fun load(key: String) {
        if (key.isEmpty() || !asked.add(key)) return
        loader.execute {
            try {
                val o = host.musicRow(key) ?: run { asked.remove(key); return@execute }
                if (o.optString("title").isEmpty()) { asked.remove(key); return@execute }
                val thumb = o.optString("thumb").takeIf { it != "null" }.orEmpty()
                rows[key] = Row(o.optString("title"), o.optString("showTitle").takeIf { it != "null" }.orEmpty(), o.optLong("durationMs"), thumb)
                postInvalidate()
                if (thumb.isNotEmpty() && !thumbs.containsKey(thumb)) {
                    host.musicPicture(thumb)?.let { thumbs[thumb] = Bitmap.createScaledBitmap(it, 144, 144, true); postInvalidate() }
                }
            } catch (t: Throwable) {
                asked.remove(key)
                SpLog.swallowed(t)
            }
        }
    }

    fun release() {
        loader.shutdownNow()
    }

    // ----- the remote -----------------------------------------------------------------

    /** True when the key was this screen's. */
    fun onKey(event: KeyEvent): Boolean {
        val code = event.keyCode
        val ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A
        val left = code == KeyEvent.KEYCODE_DPAD_LEFT
        val right = code == KeyEvent.KEYCODE_DPAD_RIGHT
        val up = code == KeyEvent.KEYCODE_DPAD_UP
        val down = code == KeyEvent.KEYCODE_DPAD_DOWN
        if (!(ok || left || right || up || down)) return false
        if (event.action != KeyEvent.ACTION_DOWN) return true
        val last = queue.size - 1 - current
        when {
            ok -> if (event.repeatCount == 0) press()
            zone == 0 -> when {
                left -> host.musicSeekBy(-10_000L)
                right -> host.musicSeekBy(10_000L)
                down -> zone = 1
            }
            zone == 1 -> when {
                left -> button = (button - 1).coerceAtLeast(0)
                right -> if (button < MORE) button++ else zone = 2
                up -> zone = 0
            }
            else -> when {
                up -> row = (row - 1).coerceAtLeast(0)
                down -> row = (row + 1).coerceAtMost(last.coerceAtLeast(0))
                left -> zone = 1
            }
        }
        // the rows ahead of the remote are read as it gets near them
        if (zone == 2) for (i in current + row until minOf(queue.size, current + row + 12)) load(queue[i])
        invalidate()
        return true
    }

    private fun press() {
        when {
            zone == 2 -> if (row == 0) host.musicToggle() else queue.getOrNull(current + row)?.let { row = 0; host.musicPlay(it) }
            zone == 1 -> when (button) {
                SHUFFLE -> host.musicShuffle()
                REPEAT -> host.musicCycleRepeat()
                PREVIOUS -> host.musicPrevious()
                PLAY -> host.musicToggle()
                NEXT -> host.musicNext()
                MORE -> host.musicMore()
            }
            else -> host.musicToggle()
        }
    }

    // ----- drawing --------------------------------------------------------------------

    private fun sample(art: Bitmap) {
        if (tintFor === art) return
        tintFor = art
        val small = Bitmap.createScaledBitmap(art, 2, 2, true)
        // dark enough for white words whatever the cover
        fun deep(c: Int): Int {
            val hsv = FloatArray(3)
            Color.colorToHSV(c, hsv)
            hsv[1] = minOf(1f, hsv[1] * 1.25f)
            hsv[2] = hsv[2].coerceIn(0.16f, 0.36f)
            return Color.HSVToColor(hsv)
        }
        tint1 = deep(small.getPixel(0, 0))
        tint2 = deep(small.getPixel(1, 1))
    }

    private fun write(c: Canvas, s: String, x: Float, y: Float, size: Float, weight: Int, color: Int, maxW: Float = 0f, align: Paint.Align = Paint.Align.LEFT) {
        text.typeface = font(weight)
        text.textSize = size
        text.color = color
        text.textAlign = align
        val out = if (maxW > 0f) TextUtils.ellipsize(s, text, maxW, TextUtils.TruncateAt.END).toString() else s
        c.drawText(out, x, y, text)
    }

    private fun picture(c: Canvas, art: Bitmap, into: RectF, radius: Float) {
        val shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val scale = maxOf(into.width() / art.width, into.height() / art.height)
        matrix.reset()
        matrix.setScale(scale, scale)
        matrix.postTranslate(into.centerX() - art.width * scale / 2f, into.centerY() - art.height * scale / 2f)
        shader.setLocalMatrix(matrix)
        paint.color = Color.WHITE
        paint.shader = shader
        c.drawRoundRect(into, radius, radius, paint)
        paint.shader = null
    }

    private fun clock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }

    override fun onDraw(c: Canvas) {
        val playing = host.musicPlaying()
        val now = SystemClock.uptimeMillis()
        if (playing && drawnAt > 0) angle = (angle + (now - drawnAt).coerceAtMost(100) * 0.045f) % 360f
        drawnAt = now
        val art = host.musicArt()?.takeIf { !it.isRecycled }
        art?.let { sample(it) }

        c.save()
        c.scale(width / 1920f, height / 1080f)
        paint.style = Paint.Style.FILL
        paint.color = Color.BLACK
        paint.shader = LinearGradient(0f, 0f, 1920f, 1080f, tint1, tint2, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 1920f, 1080f, paint)
        // a slow light that wanders behind the cover
        val drift = (now % 24_000L) / 24_000f * 2f * Math.PI.toFloat()
        val gx = 420f + 160f * kotlin.math.cos(drift)
        val gy = 360f + 110f * kotlin.math.sin(drift)
        paint.shader = RadialGradient(gx, gy, 760f, Color.argb(48, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 1920f, 1080f, paint)
        paint.shader = null

        drawDisc(c, art)
        box.set(110f, 90f, 630f, 610f)
        paint.color = Color.argb(70, 0, 0, 0)
        c.drawRoundRect(box.left - 6f, box.top + 4f, box.right + 10f, box.bottom + 14f, 26f, 26f, paint)
        paint.color = Color.argb(40, 255, 255, 255)
        c.drawRoundRect(box, 22f, 22f, paint)
        art?.let { picture(c, it, box, 22f) }

        write(c, host.musicTitle(), 110f, 696f, 46f, 700, Color.WHITE, 640f)
        write(c, host.musicAlbumLine(), 110f, 744f, 28f, 500, Color.argb(190, 255, 255, 255), 640f)

        drawProgress(c)
        drawButtons(c, playing)
        drawQueue(c, playing)
        host.musicClock()?.let {
            paint.color = Color.argb(80, 0, 0, 0)
            c.drawRoundRect(1704f, 46f, 1826f, 100f, 27f, 27f, paint)
            write(c, it, 1765f, 82f, 26f, 600, Color.WHITE, align = Paint.Align.CENTER)
        }
        c.restore()
        if (isShown) postInvalidateDelayed(if (playing) 33L else 90L)
    }

    /** Our twist: the record (CD or vinyl, as chosen) slid half out of the sleeve, turning while the song plays. */
    private fun drawDisc(c: Canvas, art: Bitmap?) {
        val cx = 556f
        val cy = 350f
        val r = 238f
        c.save()
        c.rotate(angle, cx, cy)
        paint.style = Paint.Style.FILL
        if (host.musicVinyl()) {
            paint.color = Color.rgb(12, 12, 14)
            c.drawCircle(cx, cy, r, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f
            paint.color = Color.argb(34, 255, 255, 255)
            var g = r - 12f
            while (g > 104f) { c.drawCircle(cx, cy, g, paint); g -= 11f }
            paint.style = Paint.Style.FILL
        } else {
            paint.shader = android.graphics.SweepGradient(cx, cy, intArrayOf(
                Color.rgb(188, 192, 204), Color.rgb(246, 247, 252), Color.rgb(150, 170, 200), Color.rgb(212, 196, 220),
                Color.rgb(188, 192, 204), Color.rgb(246, 247, 252), Color.rgb(160, 200, 190), Color.rgb(188, 192, 204)), null)
            c.drawCircle(cx, cy, r, paint)
            paint.shader = null
        }
        if (art != null) {
            box.set(cx - 96f, cy - 96f, cx + 96f, cy + 96f)
            picture(c, art, box, 96f)
        }
        paint.color = Color.rgb(18, 18, 22)
        c.drawCircle(cx, cy, 16f, paint)
        c.restore()
    }

    private fun drawProgress(c: Canvas) {
        val pos = host.musicPositionMs()
        val dur = host.musicDurationMs()
        val at = 110f + 640f * if (dur > 0) (pos / dur.toFloat()).coerceIn(0f, 1f) else 0f
        val on = zone == 0
        val h = if (on) 12f else 7f
        paint.color = Color.argb(60, 255, 255, 255)
        c.drawRoundRect(110f, 800f - h / 2, 750f, 800f + h / 2, h / 2, h / 2, paint)
        paint.color = host.musicAccent()
        c.drawRoundRect(110f, 800f - h / 2, at, 800f + h / 2, h / 2, h / 2, paint)
        paint.color = Color.WHITE
        c.drawCircle(at, 800f, if (on) 14f else 7f, paint)
        write(c, clock(pos), 110f, 846f, 24f, 600, Color.argb(200, 255, 255, 255))
        if (dur > 0) write(c, "-" + clock(dur - pos), 750f, 846f, 24f, 600, Color.argb(200, 255, 255, 255), align = Paint.Align.RIGHT)
        val format = host.musicFormat()
        if (format.isNotEmpty()) {
            text.typeface = font(600)
            text.textSize = 21f
            val w = text.measureText(format) / 2f + 16f
            paint.color = Color.argb(60, 0, 0, 0)
            c.drawRoundRect(430f - w, 824f, 430f + w, 858f, 8f, 8f, paint)
            write(c, format, 430f, 848f, 21f, 600, Color.argb(180, 255, 255, 255), align = Paint.Align.CENTER)
        }
    }

    private fun drawButtons(c: Canvas, playing: Boolean) {
        val xs = floatArrayOf(146f, 252f, 344f, 450f, 556f, 648f)
        val y = 946f
        for (i in xs.indices) {
            val x = xs[i]
            val focus = zone == 1 && button == i
            val big = i == PLAY
            val r = if (big) 58f else 42f
            if (focus || big) {
                paint.color = if (focus) Color.WHITE else Color.argb(48, 255, 255, 255)
                c.drawCircle(x, y, if (focus) r + 3f else r, paint)
            }
            val lit = (i == REPEAT && host.musicRepeat() > 0)
            val ink = if (focus) Color.rgb(17, 17, 20) else if (lit) host.musicAccent() else Color.WHITE
            paint.color = ink
            paint.strokeWidth = 4f
            paint.strokeCap = Paint.Cap.ROUND
            paint.style = Paint.Style.STROKE
            when (i) {
                SHUFFLE -> {
                    path.reset()
                    path.moveTo(x - 18f, y - 11f); path.cubicTo(x, y - 11f, x, y + 11f, x + 18f, y + 11f)
                    path.moveTo(x - 18f, y + 11f); path.cubicTo(x, y + 11f, x, y - 11f, x + 18f, y - 11f)
                    path.moveTo(x + 12f, y - 17f); path.lineTo(x + 19f, y - 11f); path.lineTo(x + 12f, y - 5f)
                    path.moveTo(x + 12f, y + 5f); path.lineTo(x + 19f, y + 11f); path.lineTo(x + 12f, y + 17f)
                    c.drawPath(path, paint)
                }
                REPEAT -> {
                    c.drawRoundRect(x - 19f, y - 12f, x + 19f, y + 14f, 10f, 10f, paint)
                    path.reset()
                    path.moveTo(x - 1f, y - 18f); path.lineTo(x + 6f, y - 12f); path.lineTo(x - 1f, y - 6f)
                    c.drawPath(path, paint)
                    if (host.musicRepeat() == 1) { paint.style = Paint.Style.FILL; write(c, "1", x, y + 9f, 20f, 700, ink, align = Paint.Align.CENTER) }
                }
                PREVIOUS, NEXT -> {
                    val d = if (i == NEXT) 1f else -1f
                    paint.style = Paint.Style.FILL
                    path.reset()
                    path.moveTo(x - 14f * d, y - 17f); path.lineTo(x + 10f * d, y); path.lineTo(x - 14f * d, y + 17f); path.close()
                    c.drawPath(path, paint)
                    c.drawRoundRect(x + 12f * d - 3f, y - 17f, x + 12f * d + 3f, y + 17f, 3f, 3f, paint)
                }
                PLAY -> {
                    paint.style = Paint.Style.FILL
                    if (playing) {
                        c.drawRoundRect(x - 17f, y - 23f, x - 5f, y + 23f, 4f, 4f, paint)
                        c.drawRoundRect(x + 5f, y - 23f, x + 17f, y + 23f, 4f, 4f, paint)
                    } else {
                        path.reset()
                        path.moveTo(x - 13f, y - 24f); path.lineTo(x + 24f, y); path.lineTo(x - 13f, y + 24f); path.close()
                        c.drawPath(path, paint)
                    }
                }
                MORE -> {
                    paint.style = Paint.Style.FILL
                    for (k in -1..1) c.drawCircle(x, y + k * 13f, 4f, paint)
                }
            }
            paint.style = Paint.Style.FILL
            paint.strokeCap = Paint.Cap.BUTT
        }
    }

    private fun drawQueue(c: Canvas, playing: Boolean) {
        val x = 830f
        val right = 1826f
        paint.color = Color.argb(46, 0, 0, 0)
        c.drawRoundRect(x, 130f, right, 1030f, 28f, 28f, paint)
        write(c, "Now playing", x + 36f, 190f, 30f, 700, Color.WHITE)
        drawRow(c, 0, 210f, playing)

        val ahead = queue.size - 1 - current
        write(c, "Up next", x + 36f, 368f, 30f, 700, Color.WHITE)
        if (ahead > 0) {
            var total = 0L
            var known = 0
            for (i in current + 1 until queue.size) rows[queue[i]]?.let { total += it.durationMs; known++ }
            val count = if (ahead == 1) "1 song" else "$ahead songs"
            write(c, if (known == ahead && total > 0) "$count \u00b7 ${(total / 60_000).coerceAtLeast(1)} min" else count,
                right - 36f, 368f, 24f, 500, Color.argb(160, 255, 255, 255), align = Paint.Align.RIGHT)
        } else write(c, "Nothing else in the queue", x + 36f, 430f, 26f, 500, Color.argb(150, 255, 255, 255))

        val top = 388f
        val step = 104f
        val shown = 6
        val want = ((if (zone == 2) row else 0) - 1 - (shown - 2)).coerceAtLeast(0) * step
        scroll += (want - scroll) * 0.3f
        if (kotlin.math.abs(want - scroll) < 1f) scroll = want
        c.save()
        c.clipRect(x, top, right, 1022f)
        for (n in 1..ahead) {
            val y = top + (n - 1) * step - scroll
            if (y > 1030f) break
            if (y + step > top) drawRow(c, n, y, playing)
        }
        c.restore()
    }

    /** Row [n] counts from the song playing (0). */
    private fun drawRow(c: Canvas, n: Int, y: Float, playing: Boolean) {
        val key = queue.getOrNull(current + n) ?: return
        val item = rows[key]
        val focus = zone == 2 && row == n
        val x = 848f
        val right = 1808f
        if (focus) {
            paint.color = Color.argb(236, 255, 255, 255)
            c.drawRoundRect(x, y + 2f, right, y + 98f, 16f, 16f, paint)
        } else if (n == 0) {
            paint.color = Color.argb(30, 255, 255, 255)
            c.drawRoundRect(x, y + 2f, right, y + 98f, 16f, 16f, paint)
        }
        val ink = if (focus) Color.rgb(17, 17, 20) else Color.WHITE
        val soft = if (focus) Color.argb(160, 17, 17, 20) else Color.argb(150, 255, 255, 255)
        if (n == 0) {
            // three bars that dance with the song, resting when it is paused
            paint.color = if (focus) ink else host.musicAccent()
            val t = SystemClock.uptimeMillis()
            for (b in 0..2) {
                val h = if (playing) 10f + 26f * (kotlin.math.sin(t / (210.0 + b * 70.0) + b * 1.7).toFloat() * 0.5f + 0.5f) else 10f
                c.drawRoundRect(x + 24f + b * 11f, y + 68f - h, x + 31f + b * 11f, y + 68f, 3f, 3f, paint)
            }
        } else write(c, "$n", x + 40f, y + 60f, 24f, 600, soft, align = Paint.Align.CENTER)

        box.set(x + 78f, y + 14f, x + 150f, y + 86f)
        paint.color = Color.argb(40, 255, 255, 255)
        c.drawRoundRect(box, 10f, 10f, paint)
        val thumb = item?.thumb?.let { thumbs[it] } ?: if (n == 0) host.musicArt() else null
        if (thumb != null && !thumb.isRecycled) picture(c, thumb, box, 10f)
        val title = item?.title ?: if (n == 0) host.musicTitle() else "\u2026"
        write(c, title, x + 174f, y + 46f, 30f, 600, if (n == 0 && !focus) host.musicAccent() else ink, 640f)
        item?.artist?.takeIf { it.isNotEmpty() }?.let { write(c, it, x + 174f, y + 78f, 24f, 500, soft, 640f) }
        item?.takeIf { it.durationMs > 0 }?.let { write(c, clock(it.durationMs), right - 28f, y + 60f, 26f, 500, soft, align = Paint.Align.RIGHT) }
    }

    private companion object {
        const val SHUFFLE = 0
        const val REPEAT = 1
        const val PREVIOUS = 2
        const val PLAY = 3
        const val NEXT = 4
        const val MORE = 5
        const val LOAD_AHEAD = 40
    }
}
