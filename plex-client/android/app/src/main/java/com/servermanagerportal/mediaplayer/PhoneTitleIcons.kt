package com.servermanagerportal.mediaplayer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.Base64
import androidx.core.graphics.PathParser
import com.servermanagerportal.mediaplayer.data.PhoneTitlePayload
import java.io.ByteArrayOutputStream

/**
 * The icons of the native phone title page, drawn here from the lucide glyph data (the same shapes the web page's icons use)
 * as 3x PNGs, base64, instead of being cloned from the page's SVG elements. Names are those `PhoneTitlePayload` asks for.
 * Each icon is the lucide 24-unit drawing scaled to `size * 3` pixels: round-capped 2-unit strokes, no fill unless said.
 */
class PhoneTitleIcons : PhoneTitlePayload.Icons {
    private sealed class El {
        class P(val d: String) : El()
        class C(val cx: Float, val cy: Float, val r: Float) : El()
        class R(val x: Float, val y: Float, val w: Float, val h: Float, val rx: Float) : El()
    }

    private val glyphs: Map<String, List<El>> = mapOf(
        "ArrowLeft" to listOf(El.P("m12 19-7-7 7-7"), El.P("M19 12H5")),
        "Bookmark" to listOf(El.P("M17 3a2 2 0 0 1 2 2v15a1 1 0 0 1-1.496.868l-4.512-2.578a2 2 0 0 0-1.984 0l-4.512 2.578A1 1 0 0 1 5 20V5a2 2 0 0 1 2-2z")),
        "Film" to listOf(El.R(3f, 3f, 18f, 18f, 2f), El.P("M7 3v18"), El.P("M3 7.5h4"), El.P("M3 12h18"), El.P("M3 16.5h4"), El.P("M17 3v18"), El.P("M17 7.5h4"), El.P("M17 16.5h4")),
        "Star" to listOf(El.P("M11.525 2.295a.53.53 0 0 1 .95 0l2.31 4.679a2.123 2.123 0 0 0 1.595 1.16l5.166.756a.53.53 0 0 1 .294.904l-3.736 3.638a2.123 2.123 0 0 0-.611 1.878l.882 5.14a.53.53 0 0 1-.771.56l-4.618-2.428a2.122 2.122 0 0 0-1.973 0L6.396 21.01a.53.53 0 0 1-.77-.56l.881-5.139a2.122 2.122 0 0 0-.611-1.879L2.16 9.795a.53.53 0 0 1 .294-.906l5.165-.755a2.122 2.122 0 0 0 1.597-1.16z")),
        "CircleCheck" to listOf(El.C(12f, 12f, 10f), El.P("m16 9-5.5 5.5L8 12")),
        "MoreVertical" to listOf(El.C(12f, 12f, 1f), El.C(12f, 5f, 1f), El.C(12f, 19f, 1f)),
        "Play" to listOf(El.P("M5 5a2 2 0 0 1 3.008-1.728l11.997 6.998a2 2 0 0 1 .003 3.458l-12 7A2 2 0 0 1 5 19z")),
        "RotateCcw" to listOf(El.P("M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8"), El.P("M3 3v5h5")),
        "ChevronDown" to listOf(El.P("m6 9 6 6 6-6")),
        "Lightbulb" to listOf(El.P("M15 14c.2-1 .7-1.7 1.5-2.5 1-.9 1.5-2.2 1.5-3.5A6 6 0 0 0 6 8c0 1 .2 2.2 1.5 3.5.7.7 1.3 1.5 1.5 2.5"), El.P("M9 18h6"), El.P("M10 22h4")),
        "Download" to listOf(El.P("M12 15V3"), El.P("M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"), El.P("m7 10 5 5 5-5")),
        "Check" to listOf(El.P("M20 6 9 17l-5-5")),
        "Users" to listOf(El.P("M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"), El.P("M16 3.128a4 4 0 0 1 0 7.744"), El.P("M22 21v-2a4 4 0 0 0-3-3.87"), El.C(9f, 7f, 4f)),
    )

    private val cache = HashMap<String, String>()

    override fun get(name: String): String = cache.getOrPut(name) { draw(name) }

    private fun draw(name: String): String = when {
        name == "back" -> glyph("ArrowLeft", 20, WHITE)
        name == "play" -> glyph("Play", 16, 0xFF111111.toInt(), filled = true)
        name == "startOver" -> glyph("RotateCcw", 20, WHITE)
        name == "picker" -> glyph("ChevronDown", 20, WHITE)
        name.startsWith("chip:") -> glyph(when (name.substring(5)) {
            "watchlist" -> "Bookmark"; "trailer" -> "Film"; "rate" -> "Star"; "watched" -> "CircleCheck"; else -> "MoreVertical"
        }, 41, WHITE)
        name == "dyk" -> glyph("Lightbulb", 16, Color.rgb(247, 198, 0))
        name == "epTick" -> glyph("Check", 10, 0xFF111111.toInt())
        name == "cardTick" -> glyph("Check", 8, Color.rgb(9, 9, 11))
        name == "castPh" -> glyph("Users", 48, Color.rgb(113, 113, 122))
        name == "extraPh" -> glyph("Play", 32, Color.argb(179, 255, 255, 255), filled = true)
        name.startsWith("ring:") -> ring(name.substring(5).toDouble())
        name.startsWith("rt:") -> name.split(":").let { rt(it[1] == "true", it[2] == "true") }
        else -> ""
    }

    private fun png(size: Int, paint: (Canvas, Float) -> Unit): String {
        val px = size * 3
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        paint(Canvas(bmp), px / 24f)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun glyph(name: String, size: Int, color: Int, filled: Boolean = false): String = png(size) { canvas, s ->
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; this.color = color; strokeWidth = 2 * s; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = color }
        canvas.scale(s, s)
        stroke.strokeWidth = 2f
        for (el in glyphs.getValue(name)) {
            when (el) {
                is El.P -> { val p = PathParser.createPathFromPathData(el.d); if (filled) canvas.drawPath(p, fill); canvas.drawPath(p, stroke) }
                is El.C -> { if (filled) canvas.drawCircle(el.cx, el.cy, el.r, fill); canvas.drawCircle(el.cx, el.cy, el.r, stroke) }
                is El.R -> { val r = RectF(el.x, el.y, el.x + el.w, el.y + el.h); if (filled) canvas.drawRoundRect(r, el.rx, el.rx, fill); canvas.drawRoundRect(r, el.rx, el.rx, stroke) }
            }
        }
    }

    /** The Watch button's progress ring: a faint full circle and a round-capped arc from 3 o'clock, clockwise (20-unit drawing, 3 wide). */
    private fun ring(fraction: Double): String = png(16) { canvas, _ ->
        canvas.scale(48f / 20f, 48f / 20f)
        val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x4D111111; strokeWidth = 3f }
        canvas.drawCircle(10f, 10f, 8f, base)
        val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF111111.toInt(); strokeWidth = 3f; strokeCap = Paint.Cap.ROUND }
        // the web dash is 50.27 long (the circle) scaled by the fraction, starting at 3 o'clock
        canvas.drawArc(RectF(2f, 2f, 18f, 18f), 0f, (fraction * 360).toFloat(), false, arc)
    }

    /** Rotten Tomatoes critic (tomato) and audience (popcorn) marks, fresh = red, rotten = grey, in the 24-unit drawing. */
    private fun rt(audience: Boolean, fresh: Boolean): String = png(20) { canvas, s ->
        canvas.scale(s, s)
        fun fill(c: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = c }
        val body = fill(if (fresh) Color.parseColor("#fa320a") else Color.parseColor("#6b7280"))
        if (audience) {
            canvas.drawPath(PathParser.createPathFromPathData("M6 10h12v8a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2v-8z"), body)
            val a = fill(Color.parseColor("#fbbf24")); val b = fill(Color.parseColor("#fde047"))
            canvas.drawCircle(8f, 8f, 2f, a); canvas.drawCircle(12f, 7f, 2.2f, b); canvas.drawCircle(16f, 8f, 2f, a)
            canvas.drawCircle(10f, 5.5f, 1.6f, b); canvas.drawCircle(14f, 5.5f, 1.6f, a)
        } else {
            canvas.drawCircle(12f, 13f, 8f, body)
            canvas.drawOval(RectF(9f, 4.5f, 15f, 7.5f), fill(Color.parseColor("#166534")))
            val stem = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.parseColor("#166534"); strokeWidth = 1.5f }
            canvas.drawPath(PathParser.createPathFromPathData("M9 5c0-2 1.5-3 3-3s3 1 3 3"), stem)
        }
    }

    private companion object { const val WHITE = -1 }
}
