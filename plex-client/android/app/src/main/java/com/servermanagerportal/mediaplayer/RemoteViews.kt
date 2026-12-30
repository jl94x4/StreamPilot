package com.servermanagerportal.mediaplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/** The round pad of the phone remote: volume up and down, back 10 and forward 30 round the edge, play / pause in the middle. */
class RemoteDPad(context: Context, private val onTap: (Int) -> Unit) : View(context) {
    companion object { const val CENTER = 0; const val UP = 1; const val DOWN = 2; const val LEFT = 3; const val RIGHT = 4 }
    var playing = false; var live = true
        set(v) { field = v; invalidate() }
    private var pressed = -1
    private val d = resources.displayMetrics.density
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(27, 33, 48) }
    private val lines = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = d }
    private val hot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 255, 255, 255) }
    private val gold = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = NativeTheme.gold }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(24, 18, 0) }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 255, 255, 255); textSize = 11f * d; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER; letterSpacing = 0.1f }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 30f * d; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }

    override fun onMeasure(w: Int, h: Int) { val s = MeasureSpec.getSize(w); setMeasuredDimension(s, s) }

    private fun zone(x: Float, y: Float): Int {
        val cx = width / 2f; val cy = height / 2f; val r = width / 2f
        val dx = x - cx; val dy = y - cy
        val dist = Math.hypot(dx.toDouble(), dy.toDouble())
        if (dist > r) return -1
        if (dist < r * 0.40) return CENTER
        val a = Math.toDegrees(Math.atan2(dy.toDouble(), dx.toDouble()))
        return when { a > -45 && a <= 45 -> RIGHT; a > 45 && a <= 135 -> DOWN; a > -135 && a <= -45 -> UP; else -> LEFT }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressed = zone(e.x, e.y); if (pressed >= 0) { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); invalidate() }; return pressed >= 0 }
            MotionEvent.ACTION_UP -> { val z = zone(e.x, e.y); val p = pressed; pressed = -1; invalidate(); if (p >= 0 && z == p) onTap(p); return true }
            MotionEvent.ACTION_CANCEL -> { pressed = -1; invalidate(); return true }
        }
        return true
    }

    private fun tri(c: Canvas, cx: Float, cy: Float, s: Float, dir: Int, p: Paint) {
        val path = Path()
        if (dir > 0) { path.moveTo(cx - s * 0.6f, cy - s); path.lineTo(cx + s, cy); path.lineTo(cx - s * 0.6f, cy + s) }
        else { path.moveTo(cx + s * 0.6f, cy - s); path.lineTo(cx - s, cy); path.lineTo(cx + s * 0.6f, cy + s) }
        path.close(); c.drawPath(path, p)
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = width / 2f - d
        c.drawCircle(cx, cy, r, disc)
        if (pressed in UP..RIGHT) {
            val start = when (pressed) { RIGHT -> -45f; DOWN -> 45f; LEFT -> 135f; else -> 225f }
            c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), start, 90f, true, hot)
        }
        c.drawCircle(cx, cy, r, lines)
        for (a in intArrayOf(-45, 45, 135, 225)) { val rad = Math.toRadians(a.toDouble()); c.drawLine(cx + (r * 0.40f * Math.cos(rad)).toFloat(), cy + (r * 0.40f * Math.sin(rad)).toFloat(), cx + (r * Math.cos(rad)).toFloat(), cy + (r * Math.sin(rad)).toFloat(), lines) }
        // the middle
        gold.alpha = if (live) 255 else 110
        c.drawCircle(cx, cy, r * 0.40f - 3 * d, gold)
        val s = r * 0.13f
        if (playing) { c.drawRoundRect(cx - s * 0.95f, cy - s, cx - s * 0.2f, cy + s, d * 2, d * 2, ink); c.drawRoundRect(cx + s * 0.2f, cy - s, cx + s * 0.95f, cy + s, d * 2, d * 2, ink) }
        else tri(c, cx + s * 0.15f, cy, s * 1.05f, 1, ink)
        val off = r * 0.70f
        // volume: + above, - below
        c.drawText("+", cx, cy - off + 10 * d, big); c.drawText("VOL", cx, cy - off + 28 * d, label)
        c.drawText("\u2212", cx, cy + off + 6 * d, big); c.drawText("VOL", cx, cy + off + 24 * d, label)
        // back 10 and forward 30
        tri(c, cx - off - 4 * d, cy - 2 * d, 8 * d, -1, white); tri(c, cx - off + 10 * d, cy - 2 * d, 8 * d, -1, white); c.drawText("10", cx - off + 3 * d, cy + 22 * d, label)
        tri(c, cx + off - 10 * d, cy - 2 * d, 8 * d, 1, white); tri(c, cx + off + 4 * d, cy - 2 * d, 8 * d, 1, white); c.drawText("30", cx + off - 3 * d, cy + 22 * d, label)
    }
}

/** A round button with a drawn icon and a small label under it. */
class RemoteButton(context: Context, private val kind: String, private val caption: String, var strong: Boolean = false, private val onTap: () -> Unit) : View(context) {
    private val d = resources.displayMetrics.density
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.4f * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f * d; textAlign = Paint.Align.CENTER; color = Color.argb(190, 255, 255, 255) }
    private var down = false
    init { isClickable = true }

    override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(MeasureSpec.getSize(w), (74 * d).toInt()) }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { down = true; performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); invalidate() }
            MotionEvent.ACTION_UP -> { val inside = e.x in 0f..width.toFloat() && e.y in 0f..height.toFloat(); down = false; invalidate(); if (inside) onTap() }
            MotionEvent.ACTION_CANCEL -> { down = false; invalidate() }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val r = 24 * d; val cy = r + 2 * d
        bg.color = when { strong -> NativeTheme.gold; down -> Color.rgb(58, 66, 86); else -> Color.rgb(36, 42, 58) }
        c.drawCircle(cx, cy, r, bg)
        val col = if (strong) Color.rgb(24, 18, 0) else Color.WHITE
        ink.color = col; stroke.color = col
        val s = 8f * d
        when (kind) {
            "prev" -> { c.drawRect(cx - s - 2 * d, cy - s, cx - s + 1 * d, cy + s, ink); val p = Path(); p.moveTo(cx + s, cy - s); p.lineTo(cx - s + 3 * d, cy); p.lineTo(cx + s, cy + s); p.close(); c.drawPath(p, ink) }
            "next" -> { c.drawRect(cx + s - 1 * d, cy - s, cx + s + 2 * d, cy + s, ink); val p = Path(); p.moveTo(cx - s, cy - s); p.lineTo(cx + s - 3 * d, cy); p.lineTo(cx - s, cy + s); p.close(); c.drawPath(p, ink) }
            "stop" -> c.drawRoundRect(cx - s, cy - s, cx + s, cy + s, 3 * d, 3 * d, ink)
            "cc" -> { c.drawRoundRect(cx - s * 1.3f, cy - s, cx + s * 1.3f, cy + s, 4 * d, 4 * d, stroke); ink.textSize = 9.5f * d; ink.typeface = Typeface.DEFAULT_BOLD; ink.textAlign = Paint.Align.CENTER; c.drawText("CC", cx, cy + 3.4f * d, ink) }
            "audio" -> { val p = Path(); p.moveTo(cx - s, cy - s * 0.4f); p.lineTo(cx - s * 0.3f, cy - s * 0.4f); p.lineTo(cx + s * 0.4f, cy - s); p.lineTo(cx + s * 0.4f, cy + s); p.lineTo(cx - s * 0.3f, cy + s * 0.4f); p.lineTo(cx - s, cy + s * 0.4f); p.close(); c.drawPath(p, ink)
                c.drawArc(RectF(cx - s * 0.2f, cy - s * 0.7f, cx + s * 1.2f, cy + s * 0.7f), -50f, 100f, false, stroke) }
            "list" -> { for (i in -1..1) { c.drawCircle(cx - s, cy + i * s * 0.8f, 1.6f * d, ink); c.drawLine(cx - s * 0.4f, cy + i * s * 0.8f, cx + s, cy + i * s * 0.8f, stroke) } }
            "moon" -> { val p = Path(); p.addCircle(cx, cy, s, Path.Direction.CW); val q = Path(); q.addCircle(cx + s * 0.6f, cy - s * 0.4f, s * 0.9f, Path.Direction.CW)
                p.op(q, Path.Op.DIFFERENCE); c.drawPath(p, ink) }
            "pad" -> { c.drawCircle(cx, cy, s, stroke); c.drawCircle(cx, cy, 2f * d, ink); for (a in intArrayOf(0, 90, 180, 270)) { val r = Math.toRadians(a.toDouble()); c.drawCircle(cx + (s * 0.62f * Math.cos(r)).toFloat(), cy + (s * 0.62f * Math.sin(r)).toFloat(), 1.4f * d, ink) } }
            "back" -> { c.drawLine(cx + s * 0.7f, cy, cx - s * 0.7f, cy, stroke); c.drawLine(cx - s * 0.7f, cy, cx - s * 0.05f, cy - s * 0.65f, stroke); c.drawLine(cx - s * 0.7f, cy, cx - s * 0.05f, cy + s * 0.65f, stroke) }
            "keys" -> { c.drawRoundRect(cx - s * 1.3f, cy - s * 0.8f, cx + s * 1.3f, cy + s * 0.8f, 3 * d, 3 * d, stroke); for (i in -1..1) c.drawCircle(cx + i * s * 0.7f, cy - s * 0.2f, 1.2f * d, ink); c.drawLine(cx - s * 0.7f, cy + s * 0.35f, cx + s * 0.7f, cy + s * 0.35f, stroke) }
            "power" -> { c.drawArc(RectF(cx - s, cy - s * 0.9f, cx + s, cy + s * 1.1f), -60f, 300f, false, stroke); c.drawLine(cx, cy - s * 1.1f, cx, cy - s * 0.1f, stroke) }
        }
        c.drawText(caption, cx, cy + r + 18 * d, text)
    }
}

/** The phone's trackpad: swipe to move around the TV (it repeats while you keep dragging), tap to press OK. */
class RemoteTrackpad(context: Context, private val onKey: (String) -> Unit) : View(context) {
    private val d = resources.displayMetrics.density
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(27, 33, 48) }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = d }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 255, 255, 255); textSize = 13f * d; textAlign = Paint.Align.CENTER; letterSpacing = 0.08f }
    private var ax = 0f; private var ay = 0f; private var moved = false
    private val step = 48f * d

    override fun onDraw(c: Canvas) {
        val r = 28f * d
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, bg)
        c.drawRoundRect(d, d, width - d, height - d, r, r, edge)
        c.drawText("SWIPE TO MOVE  \u00B7  TAP FOR OK", width / 2f, height / 2f + 5f * d, hint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { ax = e.x; ay = e.y; moved = false; parent?.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - ax; val dy = e.y - ay
                if (Math.abs(dx) >= step || Math.abs(dy) >= step) {
                    moved = true; performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onKey(if (Math.abs(dx) > Math.abs(dy)) (if (dx > 0) "right" else "left") else (if (dy > 0) "down" else "up"))
                    ax = e.x; ay = e.y
                }
            }
            MotionEvent.ACTION_UP -> { if (!moved) { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onKey("ok") }; parent?.requestDisallowInterceptTouchEvent(false) }
            MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}
