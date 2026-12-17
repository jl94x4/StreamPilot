package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** A list to choose from, in the app's own look (dark rounded panel, white focus pill like the IPTV buttons) instead of the system dialog. */
object NativeIptvDialog {
    /** A small box with [text] and animated dots while something loads; Back or Cancel closes it and calls [onCancel]. Dismiss the returned dialog when the work is done. */
    fun busy(a: Activity, title: String, text: String, onCancel: () -> Unit): Dialog {
        val u = a.resources.displayMetrics.widthPixels / 1920f
        fun px(n: Float) = (n * u).toInt().coerceAtLeast(1)
        val dlg = Dialog(a)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = px(22f).toFloat(); setColor(Color.rgb(22, 23, 27)); setStroke(px(2f), Color.argb(46, 255, 255, 255)) }
            setPadding(px(26f), px(24f), px(26f), px(18f))
        }
        panel.addView(TextView(a).apply { this.text = title; setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_PX, px(30f).toFloat()); typeface = Typeface.DEFAULT_BOLD; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(px(10f), 0, px(10f), px(10f)) })
        val line = TextView(a).apply { this.text = text; setTextColor(Color.argb(220, 255, 255, 255)); setTextSize(TypedValue.COMPLEX_UNIT_PX, px(26f).toFloat()); setPadding(px(10f), px(8f), px(10f), px(16f)) }
        panel.addView(line)
        val cancel = TextView(a).apply {
            this.text = "Cancel"; isFocusable = true; isClickable = true; gravity = Gravity.CENTER_VERTICAL; typeface = Typeface.DEFAULT_BOLD; setPadding(px(22f), px(13f), px(22f), px(13f))
            fun style(f: Boolean) { setTextSize(TypedValue.COMPLEX_UNIT_PX, px(26f).toFloat()); setTextColor(if (f) Color.parseColor("#101114") else Color.WHITE); background = GradientDrawable().apply { cornerRadius = px(40f).toFloat(); setColor(if (f) Color.WHITE else Color.TRANSPARENT) } }
            style(false); onFocusChangeListener = View.OnFocusChangeListener { _, f -> style(f) }
            setOnClickListener { dlg.cancel() }
        }
        panel.addView(cancel, LinearLayout.LayoutParams(-1, -2))
        dlg.setContentView(panel)
        dlg.window?.apply { setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); setDimAmount(0.65f); addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND); setLayout(px(700f), WindowManager.LayoutParams.WRAP_CONTENT); setGravity(Gravity.CENTER) }
        dlg.setOnCancelListener { onCancel() }
        var n = 0
        val tick = object : Runnable { override fun run() { if (!dlg.isShowing) return; n = (n + 1) % 4; line.text = text + ".".repeat(n) + " ".repeat(3 - n); line.postDelayed(this, 400) } }
        dlg.setOnShowListener { cancel.requestFocus(); line.postDelayed(tick, 400) }
        dlg.show()
        return dlg
    }

    fun list(a: Activity, title: String, labels: List<String>, onPick: (Int) -> Unit) {
        val u = a.resources.displayMetrics.widthPixels / 1920f
        fun px(n: Float) = (n * u).toInt().coerceAtLeast(1)
        val dlg = Dialog(a)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = px(22f).toFloat(); setColor(Color.rgb(22, 23, 27)); setStroke(px(2f), Color.argb(46, 255, 255, 255)) }
            setPadding(px(26f), px(24f), px(26f), px(18f))
        }
        val t = TextView(a).apply {
            text = title; setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_PX, px(30f).toFloat()); typeface = Typeface.DEFAULT_BOLD
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(px(10f), 0, px(10f), px(14f))
        }
        panel.addView(t)
        val rows = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun row(label: String, last: Boolean, pick: () -> Unit): TextView = TextView(a).apply {
            text = label; isFocusable = true; isClickable = true; gravity = Gravity.CENTER_VERTICAL; typeface = Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(px(22f), px(13f), px(22f), px(13f))
            fun style(f: Boolean) {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, px(26f).toFloat())
                setTextColor(if (f) Color.parseColor("#101114") else if (last) Color.argb(190, 255, 255, 255) else Color.WHITE)
                background = GradientDrawable().apply { cornerRadius = px(40f).toFloat(); setColor(if (f) Color.WHITE else Color.TRANSPARENT) }
            }
            style(false)
            onFocusChangeListener = View.OnFocusChangeListener { _, f -> style(f) }
            setOnClickListener { dlg.dismiss(); pick() }
        }
        val all = ArrayList<TextView>()
        labels.forEachIndexed { i, l -> all.add(row(l, false) { onPick(i) }) }
        all.add(row("Cancel", true) {})
        for (r in all) rows.addView(r, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(4f) })
        val scroll = ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(rows) }
        panel.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        dlg.setContentView(panel)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.65f); addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setLayout(px(900f), WindowManager.LayoutParams.WRAP_CONTENT); setGravity(Gravity.CENTER)
        }
        dlg.setOnShowListener { all.firstOrNull()?.requestFocus() }
        // a long list scrolls: keep the panel under 80 % of the screen height
        panel.viewTreeObserver.addOnGlobalLayoutListener { val max = (a.resources.displayMetrics.heightPixels * 0.78f).toInt(); if (scroll.height > max - px(150f)) scroll.layoutParams = (scroll.layoutParams as LinearLayout.LayoutParams).apply { height = max - px(150f) } }
        dlg.show()
    }
}
