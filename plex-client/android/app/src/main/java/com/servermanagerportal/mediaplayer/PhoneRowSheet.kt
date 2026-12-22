package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject

/**
 * The web app's phone bottom sheet of rows (title, optional back chevron, rows with a value, tick, chevron or clear mark), as the old native
 * sheet drew it: scrim 50 % black, card 0xFF14181F with 24 dp top corners, 52 dp rows. [onRow] gets a row's id, [onBack] the back chevron / system
 * Back, [onDismiss] a tap on the scrim.
 */
class PhoneRowSheet(private val activity: Activity, private val onRow: (String) -> Unit, private val onBack: () -> Unit, private val onDismiss: () -> Unit) : FrameLayout(activity) {
    private val d = activity.resources.displayMetrics.density
    private val card = LinearLayout(activity)
    private val head = LinearLayout(activity)
    private val list = LinearLayout(activity)
    private val scroll = ScrollView(activity)
    private fun dp(v: Float) = Math.round(v * d)

    init {
        setBackgroundColor(0x80000000.toInt())
        isClickable = true
        isFocusableInTouchMode = true
        setOnClickListener { onDismiss() }
        setOnKeyListener { _, code, ev ->
            if (code == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP) onBack()
            code == KeyEvent.KEYCODE_BACK
        }
        card.orientation = LinearLayout.VERTICAL
        val bg = GradientDrawable()
        bg.setColor(NativeMenuView.SURFACE)
        bg.cornerRadii = floatArrayOf(dp(24f).toFloat(), dp(24f).toFloat(), dp(24f).toFloat(), dp(24f).toFloat(), 0f, 0f, 0f, 0f)
        bg.setStroke(Math.max(1, dp(1f)), NativeMenuView.EDGE)
        card.background = bg
        card.clipToOutline = true
        card.isClickable = true
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        card.addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = OVER_SCROLL_NEVER
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(6f), 0, dp(6f), dp(8f))
        scroll.addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }

    fun open() {
        requestFocus()
        card.translationY = dp(60f).toFloat(); card.alpha = 0f
        card.animate().alpha(1f).translationY(0f).setDuration(160).start()
    }

    override fun onMeasure(w: Int, h: Int) {
        val ins = rootWindowInsets
        val top = ins?.systemWindowInsetTop ?: 0
        val bottom = ins?.systemWindowInsetBottom ?: 0
        card.setPadding(0, 0, 0, bottom)
        val lp = card.layoutParams as FrameLayout.LayoutParams
        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
        super.onMeasure(w, h)
        val maxH = resources.displayMetrics.heightPixels - top - dp(64f)
        if (card.measuredHeight > maxH) { lp.height = maxH; super.onMeasure(w, h) }
    }

    private fun text(s: String, sp: Float, weight: Int, color: Int) = TextView(activity).also {
        it.text = s; it.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); it.setTextColor(color); it.typeface = NativePhoneTheme.face(activity, weight)
    }

    /** rows: {id, label, value?, dim?, on?, check?, chev?, clear?}. */
    fun bind(title: String, back: Boolean, accent: Int, rows: List<JSONObject>, keepScroll: Boolean) {
        val keep = scroll.scrollY
        head.removeAllViews(); list.removeAllViews()
        if (back) {
            val b = text("‹", 30f, 400, 0xB3FFFFFF.toInt())
            b.setPadding(dp(10f), 0, dp(10f), dp(4f))
            b.setOnClickListener { onBack() }
            head.addView(b)
            head.setPadding(dp(10f), dp(18f), dp(20f), dp(8f))
        } else head.setPadding(dp(20f), dp(18f), dp(20f), dp(8f))
        head.addView(text(title, 20f, 800, Color.WHITE))
        for (r in rows) {
            val row = LinearLayout(activity)
            row.orientation = LinearLayout.HORIZONTAL; row.gravity = Gravity.CENTER_VERTICAL
            row.minimumHeight = dp(52f); row.setPadding(dp(14f), 0, dp(14f), 0)
            val rb = GradientDrawable(); rb.setColor(0); rb.cornerRadius = dp(12f).toFloat()
            row.background = RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), rb, null)
            val on = r.optBoolean("on")
            val label = text(r.optString("label"), 16f, 600, if (on) Color.WHITE else 0xE6FFFFFF.toInt())
            label.isSingleLine = true; label.ellipsize = android.text.TextUtils.TruncateAt.END
            row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val value = r.optString("value")
            if (value.isNotEmpty()) {
                val v = text(value, 15f, 400, if (r.optBoolean("dim")) 0x73FFFFFF else Color.WHITE)
                v.isSingleLine = true; v.ellipsize = android.text.TextUtils.TruncateAt.END; v.maxWidth = dp(170f); v.setPadding(dp(8f), 0, 0, 0)
                row.addView(v)
            }
            if (r.optBoolean("chev")) { val c = text("›", 22f, 400, 0x99FFFFFF.toInt()); c.setPadding(dp(8f), 0, 0, dp(2f)); row.addView(c) }
            else if (r.optBoolean("check")) { val c = text(if (on) "✓" else "", 18f, 800, accent); c.minWidth = dp(20f); c.gravity = Gravity.CENTER; row.addView(c) }
            else if (r.optBoolean("clear")) row.addView(text("✕", 16f, 700, 0xB3FFFFFF.toInt()))
            val id = r.optString("id")
            row.setOnClickListener { onRow(id) }
            list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        scroll.post { scroll.scrollTo(0, if (keepScroll) keep else 0) }
    }
}
