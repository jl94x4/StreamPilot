package com.servermanagerportal.mediaplayer

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator

/**
 * The silhouette of a phone page that is still loading, up the moment something is tapped and faded away when the real page
 * is drawn. It takes the touches while it is up (a second tap cannot open the same thing twice). [show] and [hide] may be
 * called from any thread.
 */
object PhoneSkeleton {
    const val TITLE = 0
    const val GUIDE = 1
    /** Rows of posters under a heading that is already up (the heading and tabs stay pressable). */
    const val ROWS = 2

    private var view: Shapes? = null
    @Volatile private var ticket = 0
    @Volatile private var waiting = 0
    @Volatile private var kind = TITLE

    /** Is something still loading behind a silhouette? */
    val up: Boolean get() = waiting != 0

    /** Returns the ticket to [hide] it with. [top] pixels are left clear (the phone bar). */
    fun show(activity: Activity, style: Int, top: Int = 0): Int {
        val mine = ++ticket
        waiting = mine
        kind = style
        activity.runOnUiThread {
            if (waiting != mine) return@runOnUiThread
            remove()
            val v = Shapes(activity, style)
            val parent = activity.findViewById<ViewGroup>(android.R.id.content)
            parent.addView(v, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { topMargin = top })
            v.alpha = 0f
            v.animate().alpha(1f).setDuration(NativeMotion.dur(120L)).start()
            view = v
        }
        return mine
    }

    /** False when this ticket was already dropped (Back, or a newer load): the caller's result is no longer wanted. */
    fun hide(mine: Int): Boolean {
        if (waiting != mine) return false
        waiting = 0
        val v = view ?: return true
        v.post {
            if (view !== v || waiting != 0) return@post
            view = null
            v.isClickable = false
            v.animate().alpha(0f).setDuration(NativeMotion.dur(180L)).withEndAction { (v.parent as? ViewGroup)?.removeView(v) }.start()
        }
        return true
    }

    /** Back while loading: the silhouette goes. True when that was all Back should do (a title is dropped; a screen still closes). */
    fun cancel(): Boolean {
        if (waiting == 0) return false
        waiting = 0
        view?.post { remove() }
        return kind == TITLE
    }

    private fun remove() {
        view?.let { it.animate().cancel(); (it.parent as? ViewGroup)?.removeView(it) }
        view = null
    }

    private class Shapes(context: Context, private val style: Int) : View(context) {
        private val d = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val slide = Matrix()
        private var band: LinearGradient? = null
        private var at = 0f
        private var run: ValueAnimator? = null

        init { isClickable = true }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            band = LinearGradient(0f, 0f, w * 0.6f, 0f, intArrayOf(0x12FFFFFF, 0x2EFFFFFF, 0x12FFFFFF), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            paint.shader = band
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (NativeMotion.reduce) return
            run = ValueAnimator.ofFloat(-0.6f, 1.0f).apply {
                duration = 1100; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
                addUpdateListener { at = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        override fun onDetachedFromWindow() { run?.cancel(); run = null; super.onDetachedFromWindow() }

        /** One block, sized in dp. */
        private fun block(c: Canvas, x: Float, y: Float, w: Float, h: Float, r: Float) {
            rect.set(x * d, y * d, (x + w) * d, (y + h) * d)
            c.drawRoundRect(rect, r * d, r * d, paint)
        }

        override fun onDraw(c: Canvas) {
            c.drawColor(NativeTheme.page)
            slide.setTranslate(at * width, 0f)
            band?.setLocalMatrix(slide)
            val w = width / d
            val h = height / d
            if (style == ROWS) {
                var y = 16f
                while (y < h) {
                    block(c, 16f, y, 170f, 18f, 6f)
                    for (i in 0..3) block(c, 16f + i * 130f, y + 30f, 120f, 180f, 10f)
                    y += 250f
                }
                return
            }
            if (style == GUIDE) {
                block(c, 16f, 12f, 44f, 44f, 18f)
                block(c, 74f, 18f, 130f, 30f, 8f)
                block(c, 16f, 82f, 108f, 36f, 18f)
                block(c, 134f, 82f, 108f, 36f, 18f)
                var y = 140f
                while (y < h) {
                    block(c, 16f, y, 32f, 32f, 7f)
                    block(c, 58f, y + 3f, 120f, 12f, 5f)
                    block(c, 58f, y + 20f, 24f, 9f, 4f)
                    block(c, 16f, y + 42f, 160f, 56f, 12f)
                    block(c, 186f, y + 42f, 160f, 56f, 12f)
                    block(c, 356f, y + 42f, 160f, 56f, 12f)
                    y += 120f
                }
                return
            }
            val hero = h * 0.36f
            block(c, 0f, 0f, w, hero, 0f)
            block(c, (w - 200f) / 2f, hero - 26f, 200f, 46f, 10f)
            block(c, (w - 230f) / 2f, hero + 36f, 230f, 14f, 6f)
            block(c, 20f, hero + 70f, w - 40f, 48f, 24f)
            for (i in 0..3) block(c, w / 2f - 110f + i * 60f, hero + 132f, 40f, 40f, 20f)
            block(c, 20f, hero + 196f, w - 40f, 12f, 5f)
            block(c, 20f, hero + 216f, w - 60f, 12f, 5f)
            block(c, 20f, hero + 236f, w * 0.6f, 12f, 5f)
            block(c, 20f, hero + 280f, 120f, 16f, 6f)
            for (i in 0..3) block(c, 20f + i * 118f, hero + 308f, 108f, 162f, 10f)
        }
    }
}
