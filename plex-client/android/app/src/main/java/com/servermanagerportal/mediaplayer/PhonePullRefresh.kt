package com.servermanagerportal.mediaplayer

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView

/**
 * Pull to refresh for every phone page. One gesture watched at the window: a drag downwards that starts on a page's own scroller, while it
 * is at its top, brings a spinner down; let go past the mark and the page on top reads itself again. Menus and sheets are not pages, so
 * their scrollers do not count.
 */
object PhonePullRefresh {
    /** Mark a ScrollView that is a page's own with this tag. */
    const val PAGE = "pull-page"

    private var scroller: View? = null
    private var x0 = 0f
    private var y0 = 0f
    private var pulling = false
    private var distance = 0f
    private var spinner: Spinner? = null
    private var busy = false
    private var giveUp: Runnable? = null

    /**
     * Sees each touch before the page does. True means the event is spent on the pull; [cancel] takes the touch off the page first,
     * so the row under the finger is neither tapped nor held.
     */
    fun touch(activity: Activity, e: MotionEvent, cancel: (MotionEvent) -> Unit): Boolean {
        val d = activity.resources.displayMetrics.density
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pulling = false; distance = 0f
                x0 = e.rawX; y0 = e.rawY
                scroller = if (busy || reloader(activity) == null) null
                    else find(activity.window.decorView, e.rawX.toInt(), e.rawY.toInt()).view?.takeIf { !it.canScrollVertically(-1) }
            }
            MotionEvent.ACTION_MOVE -> {
                val page = scroller ?: return false
                val dx = e.rawX - x0
                val dy = e.rawY - y0
                if (!pulling) {
                    val slop = ViewConfiguration.get(activity).scaledTouchSlop
                    if (e.pointerCount > 1 || Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) || dy < -slop || page.canScrollVertically(-1)) { scroller = null; return false }
                    if (dy < slop * 1.5f || dy < Math.abs(dx) * 1.5f) return false
                    pulling = true
                    val off = MotionEvent.obtain(e); off.action = MotionEvent.ACTION_CANCEL
                    cancel(off); off.recycle()
                    show(activity)
                }
                distance = Math.min(96f * d, Math.max(0f, dy * 0.45f))
                spinner?.pulled(distance, distance / (64f * d))
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                scroller = null
                if (!pulling) return false
                pulling = false
                val action = reloader(activity)
                if (e.actionMasked == MotionEvent.ACTION_UP && distance >= 64f * d && action != null) {
                    busy = true
                    spinner?.spin(56f * d)
                    spinner?.let { s -> val r = Runnable { done() }; giveUp = r; s.postDelayed(r, 15_000) }
                    action()
                } else retract()
                return true
            }
        }
        return pulling
    }

    /** A page has read itself again (or failed to): the spinner goes. Safe to call from any thread, and when nothing was pulled. */
    fun done() {
        val s = spinner ?: return
        s.post { if (busy) { busy = false; giveUp?.let { s.removeCallbacks(it) }; giveUp = null; retract() } }
    }

    /** How the page on top is read again, in the order Back closes them; null where there is nothing to read. */
    private fun reloader(activity: Activity): (() -> Unit)? {
        val context = activity.applicationContext
        return when {
            PhoneSkeleton.up -> null
            PhonePerson.isOpen -> PhonePerson::reload
            PhoneContainer.isOpen -> PhoneContainer::reload
            PhoneNavigator.active -> ({ PhoneNavigator.reload(context) })
            PhoneSearch.isOpen -> PhoneSearch::reload
            PhoneLibrary.isOpen -> PhoneLibrary::reload
            PhoneList.isOpen -> PhoneList::reload
            PhoneSettings.isOpen -> null
            PhoneInsights.isOpen -> PhoneInsights::reload
            PhoneDownloads.isOpen -> ({ PhoneDownloads.refresh(); done() })
            PhoneLiveTv.isOpen -> PhoneLiveTv::reload
            else -> ({ NativeBoot.showHome(activity) })
        }
    }

    private class Hit(val view: View?, val stop: Boolean)

    /** The page scroller under the finger, looking from the front: anything tappable or scrollable in front of it ends the search. */
    private fun find(v: View, x: Int, y: Int): Hit {
        if (v.visibility != View.VISIBLE || v.alpha < 0.05f) return Hit(null, false)
        val at = IntArray(2); v.getLocationOnScreen(at)
        if (!Rect(at[0], at[1], at[0] + v.width, at[1] + v.height).contains(x, y)) return Hit(null, false)
        val page = v is NativePageView || v is PhoneGuideView.Page || v.tag == PAGE ||
            v is RecyclerView && v.layoutManager?.canScrollVertically() == true
        if (page) return Hit(v, true)
        if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) {
            val hit = find(v.getChildAt(i), x, y)
            if (hit.stop) return hit
        }
        return Hit(null, v.isClickable || v is android.widget.ScrollView)
    }

    private fun show(activity: Activity) {
        spinner?.let { (it.parent as? ViewGroup)?.removeView(it) }
        val d = activity.resources.displayMetrics.density
        val s = Spinner(activity)
        val size = Math.round(40f * d)
        val lp = FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        lp.topMargin = PhoneChrome.barHeight(activity) - size
        activity.findViewById<ViewGroup>(android.R.id.content).addView(s, lp)
        spinner = s
    }

    private fun retract() {
        val s = spinner ?: return
        spinner = null
        s.animate().alpha(0f).scaleX(0.4f).scaleY(0.4f).setDuration(NativeMotion.dur(160L)).withEndAction { s.stop(); (s.parent as? ViewGroup)?.removeView(s) }.start()
    }

    private class Spinner(context: Context) : View(context) {
        private val d = resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1C2130.toInt() }
        private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = NativeTheme.accent; style = Paint.Style.STROKE; strokeWidth = 3f * d; strokeCap = Paint.Cap.ROUND }
        private val box = RectF()
        private var start = -90f
        private var sweep = 0f
        private var turning: ValueAnimator? = null

        fun pulled(px: Float, part: Float) {
            translationY = px + 8f * d * Math.min(1f, part)
            alpha = Math.min(1f, part * 1.5f)
            sweep = 300f * Math.min(1f, part)
            start = -90f + px / d * 2f
            invalidate()
        }

        fun spin(rest: Float) {
            animate().translationY(rest).alpha(1f).setDuration(NativeMotion.dur(140L)).start()
            sweep = 260f
            turning = ValueAnimator.ofFloat(start, start + 360f).apply {
                duration = 850; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
                addUpdateListener { start = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        fun stop() { turning?.cancel(); turning = null }

        override fun onDraw(c: Canvas) {
            c.drawCircle(width / 2f, height / 2f, width / 2f - d, fill)
            val inset = 11f * d
            box.set(inset, inset, width - inset, height - inset)
            c.drawArc(box, start, sweep, false, arc)
        }
    }
}
