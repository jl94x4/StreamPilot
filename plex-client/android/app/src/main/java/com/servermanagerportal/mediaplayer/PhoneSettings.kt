package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Settings on the phone: the page name, the tab pills, then the tab's rows in cards (a heading starts a card), and Save / Discard. The state and
 * the rows are [NativeSettingsScreen]'s own (same draft, schema and save as the TV), this only draws its payload and sends the presses back.
 */
object PhoneSettings {
    @Volatile var isOpen = false
        private set
    private var activity: Activity? = null
    private var root: FrameLayout? = null
    private var scroll: ScrollView? = null
    private var sheet: PhoneRowSheet? = null
    private var accent = NativeTheme.accent
    private var last: JSONObject? = null

    private const val MUTED = 0xFF8B949E.toInt()
    private const val TEXT = 0xFFF0F6FC.toInt()
    private const val BORDER = 0xFF30363D.toInt()

    private fun dp(c: Context, v: Float) = Math.round(v * c.resources.displayMetrics.density)

    fun open(activity: Activity, startTab: String = "home") {
        close(false)
        this.activity = activity
        isOpen = true
        NativePhoneHomePlugin.instance?.hideRows()
        val r = FrameLayout(activity)
        r.setBackgroundColor(NativeTheme.page)
        r.isClickable = true
        val sv = ScrollView(activity)
        sv.isVerticalScrollBarEnabled = false
        r.addView(sv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).also { it.topMargin = PhoneChrome.barHeight(activity) })
        NativePhoneHomePlugin.parentFor(activity).addView(r, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root = r; scroll = sv; last = null
        PhoneChrome.bringBarToFront()
        NativeSettingsScreen.phoneView = { p -> activity.runOnUiThread { if (isOpen) render(activity, p) } }
        NativeSettingsScreen.phoneChoice = { title, labels, now -> activity.runOnUiThread { if (isOpen) pickChoice(activity, title, labels, now) } }
        NativeSettingsScreen.open(activity, NativeChrome.libraries(), startTab)
    }

    fun close(restoreHome: Boolean) {
        if (!isOpen && root == null) return
        isOpen = false
        closeSheet()
        root?.let { (it.parent as? ViewGroup)?.removeView(it) }
        root = null; scroll = null
        val a = activity
        val rebuilt = if (NativeSettingsScreen.open) NativeSettingsScreen.phoneClose() else false
        if (restoreHome && a != null && !rebuilt && !PhoneChrome.restoreHome(a)) NativeBoot.showHome(a)
    }

    fun handleBack(): Boolean {
        if (!isOpen) return false
        if (sheet != null) { NativeSettingsScreen.phoneChoiceCancel(); closeSheet(); return true }
        close(true)
        PhoneChrome.active = "Home"
        return true
    }

    private fun closeSheet() { sheet?.let { (it.parent as? ViewGroup)?.removeView(it) }; sheet = null }

    private fun pickChoice(a: Activity, title: String, labels: List<String>, now: Int) {
        closeSheet()
        val sh = PhoneRowSheet(a, { id -> val i = id.removePrefix("v:").toInt(); closeSheet(); NativeSettingsScreen.phonePick(i) },
            { NativeSettingsScreen.phoneChoiceCancel(); closeSheet() }, { NativeSettingsScreen.phoneChoiceCancel(); closeSheet() })
        val rows = labels.mapIndexed { i, l -> JSONObject().put("id", "v:$i").put("label", l).put("on", i == now).put("check", true) }
        sh.bind(title, false, accent, rows, false)
        NativePhoneHomePlugin.parentFor(a).addView(sh, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        sh.bringToFront(); sheet = sh; sh.open()
    }

    private fun text(a: Context, s: String, sp: Float, color: Int, weight: Int = 400) = TextView(a).also {
        it.text = s; it.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); it.setTextColor(color); it.typeface = NativePhoneTheme.face(a, weight)
    }

    private class Switch(c: Context, val on: Boolean, val accent: Int) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            p.color = if (on) accent else 0x33FFFFFF
            cv.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, p)
            p.color = if (on) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
            val r = h / 2 - 3 * resources.displayMetrics.density
            cv.drawCircle(if (on) w - h / 2 else h / 2, h / 2, r, p)
        }
    }

    private fun card(a: Context): LinearLayout {
        val c = LinearLayout(a)
        c.orientation = LinearLayout.VERTICAL
        val bg = GradientDrawable(); bg.setColor(0x0DFFFFFF); bg.cornerRadius = dp(a, 14f).toFloat(); bg.setStroke(Math.max(1, dp(a, 1f)), 0x14FFFFFF)
        c.background = bg
        return c
    }

    private fun rowBox(a: Context, onTap: (() -> Unit)?): LinearLayout {
        val r = LinearLayout(a)
        r.orientation = LinearLayout.HORIZONTAL; r.gravity = Gravity.CENTER_VERTICAL
        r.minimumHeight = dp(a, 52f); r.setPadding(dp(a, 16f), dp(a, 10f), dp(a, 14f), dp(a, 10f))
        if (onTap != null) { r.setOnClickListener { onTap() }; r.background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22FFFFFF), null, android.graphics.drawable.ColorDrawable(0xFFFFFFFF.toInt())) }
        return r
    }

    /** The hints are written for a TV remote; on a phone they say swipe / tap / the screen instead. */
    private fun phoneWords(t: String): String = t
        .replace("Up and Down take you back to the poster each row was last on", "scrolling up and down returns to the poster each row was last on")
        .replace("after each press of the remote", "after each touch")
        .replace("with the remote", "with your phone")
        .replace("when your TV cannot bitstream them", "when your receiver or display cannot bitstream them")
        .replace("Match the TV refresh rate", "Match the screen refresh rate")
        .replace("Left/Right pick one, OK opens them", "swipe to pick one, tap to open them")
        .replace("on the TV Home screensaver", "on the screensaver")

    private fun titleHint(a: Context, t: String, hint: String): LinearLayout {
        val col = LinearLayout(a); col.orientation = LinearLayout.VERTICAL
        col.addView(text(a, t, 16f, TEXT, 600))
        if (hint.isNotEmpty() && hint != "null") col.addView(text(a, phoneWords(hint), 13f, MUTED).also { it.setPadding(0, dp(a, 2f), 0, 0) })
        return col
    }

    private fun addRow(card: LinearLayout, v: View) {
        if (card.childCount > 0) { val line = View(card.context); line.setBackgroundColor(0x14FFFFFF); card.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(card.context, 0.5f)))) }
        card.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun key0(o: JSONObject) = o.optJSONArray("keys")?.optString(0).orEmpty()

    private fun render(a: Activity, p: JSONObject) {
        last = p
        val sv = scroll ?: return
        val keep = sv.scrollY
        accent = p.optString("accent", NativeTheme.spaced(NativeTheme.accent)).trim().split(Regex("[ ,]+")).let { q -> try { if (q.size >= 3) android.graphics.Color.rgb(q[0].toInt(), q[1].toInt(), q[2].toInt()) else NativeTheme.gold } catch (_: Exception) { NativeTheme.gold } }
        val col = LinearLayout(a)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(a, 16f), dp(a, 16f), dp(a, 16f), dp(a, 40f))
        val rows = p.optJSONArray("rows") ?: JSONArray()
        var cur: LinearLayout? = null
        fun cardNow(): LinearLayout { cur?.let { return it }; val c = card(a); col.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(a, 8f) }); cur = c; return c }
        for (i in 0 until rows.length()) {
            val o = rows.getJSONObject(i)
            when (o.optString("k")) {
                "title" -> {
                    val t = text(a, o.optString("t"), 24f, TEXT, 900); t.letterSpacing = -0.025f
                    col.addView(t)
                }
                "tabs" -> {
                    val allKeys = o.optJSONArray("keys") ?: continue; val allLabels = o.optJSONArray("labels") ?: continue
                    // the screensaver is a TV feature: its tab is not shown on a phone
                    val keep2 = (0 until allKeys.length()).filter { !allKeys.optString(it).contains("screensaver") }
                    val keys = JSONArray(keep2.map { allKeys.optString(it) }); val labels = JSONArray(keep2.map { allLabels.optString(it) })
                    val sel = keep2.indexOf(o.optInt("sel"))
                    val hs = android.widget.HorizontalScrollView(a); hs.isHorizontalScrollBarEnabled = false
                    val row = LinearLayout(a); row.orientation = LinearLayout.HORIZONTAL
                    for (j in 0 until keys.length()) {
                        val on = j == sel
                        val pill = text(a, labels.optString(j), 14f, if (on) accent else MUTED, 700)
                        pill.setPadding(dp(a, 16f), dp(a, 8f), dp(a, 16f), dp(a, 8f))
                        val bg = GradientDrawable(); bg.cornerRadius = dp(a, 40f).toFloat(); bg.setColor(if (on) (accent and 0x00FFFFFF) or 0x26000000 else 0x0DFFFFFF)
                        bg.setStroke(Math.max(1, dp(a, 1f)), if (on) (accent and 0x00FFFFFF) or 0x80000000.toInt() else BORDER)
                        pill.background = bg
                        val k = keys.optString(j)
                        pill.setOnClickListener { if (j != sel) NativeSettingsScreen.phonePress(k) }
                        row.addView(pill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.rightMargin = dp(a, 8f) })
                    }
                    hs.addView(row)
                    // the tab bar is rebuilt with the page: keep the chosen tab in view (centred) instead of snapping back to the first
                    hs.post { row.getChildAt(sel)?.let { sp -> hs.scrollTo(Math.max(0, sp.left - (hs.width - sp.width) / 2), 0) } }
                    col.addView(hs, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(a, 16f) })
                }
                "h" -> {
                    cur = null
                    val h = text(a, o.optString("t").uppercase(), 12f, MUTED, 700); h.letterSpacing = 0.08f
                    col.addView(h, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(a, 24f); it.leftMargin = dp(a, 4f) })
                }
                "p" -> {
                    cur = null
                    val t = text(a, o.optString("t"), 14f, if (o.optBoolean("err")) 0xFFF85149.toInt() else MUTED)
                    col.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(a, 10f); it.leftMargin = dp(a, 4f) })
                }
                "choice", "input" -> {
                    val k = key0(o); val isInput = o.optString("k") == "input"
                    val row = rowBox(a) { NativeSettingsScreen.phonePress(k) }
                    row.addView(titleHint(a, o.optString("t"), if (isInput) "" else o.optString("d")), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val v = o.optString("v").let { if (it == "null") "" else it }
                    val shown = if (isInput && v.isEmpty()) o.optString("d").let { if (it == "null") "" else it } else v
                    val vt = text(a, shown, 15f, if (isInput && v.isEmpty()) 0x66FFFFFF else 0xFFC9D1D9.toInt())
                    vt.isSingleLine = true; vt.ellipsize = android.text.TextUtils.TruncateAt.END; vt.maxWidth = dp(a, 170f); vt.setPadding(dp(a, 8f), 0, 0, 0)
                    row.addView(vt)
                    row.addView(text(a, "›", 22f, 0x99FFFFFF.toInt()).also { it.setPadding(dp(a, 8f), 0, 0, dp(a, 2f)) })
                    addRow(cardNow(), row)
                }
                "toggle", "heart" -> {
                    val k = key0(o)
                    val row = rowBox(a) { NativeSettingsScreen.phonePress(k) }
                    row.addView(titleHint(a, o.optString("t"), if (o.optString("k") == "toggle") o.optString("d") else ""), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    row.addView(Switch(a, o.optBoolean("on"), accent), LinearLayout.LayoutParams(dp(a, 46f), dp(a, 28f)).also { it.leftMargin = dp(a, 12f) })
                    addRow(cardNow(), row)
                }
                "btn" -> {
                    val k = key0(o)
                    val row = rowBox(a) { NativeSettingsScreen.phonePress(k) }
                    row.gravity = Gravity.CENTER
                    row.addView(text(a, o.optString("t"), 16f, if (o.optString("style") == "danger") 0xFFF85149.toInt() else accent, 700))
                    addRow(cardNow(), row)
                }
                "reorder" -> {
                    val keys = o.optJSONArray("keys"); val dis = o.optJSONArray("dis")
                    val row = rowBox(a, null)
                    row.addView(text(a, o.optInt("n").toString() + ".  " + o.optString("t"), 16f, TEXT, 600), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    for ((j, glyph) in listOf("▲", "▼").withIndex()) {
                        val off = dis?.optBoolean(j) == true
                        val b = text(a, glyph, 16f, if (off) 0x33FFFFFF else TEXT)
                        b.setPadding(dp(a, 14f), dp(a, 8f), dp(a, 14f), dp(a, 8f))
                        if (!off) b.setOnClickListener { NativeSettingsScreen.phonePress(keys?.optString(j).orEmpty()) }
                        row.addView(b)
                    }
                    addRow(cardNow(), row)
                }
                "status" -> {
                    cur = null
                    col.addView(text(a, o.optString("t"), 14f, if (o.optBoolean("err")) 0xFFF85149.toInt() else MUTED).also { it.gravity = Gravity.CENTER },
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(a, 20f) })
                }
                "save" -> {
                    cur = null
                    val keys = o.optJSONArray("keys") ?: continue; val labels = o.optJSONArray("labels") ?: continue; val dis = o.optJSONArray("dis")
                    val bar = LinearLayout(a); bar.orientation = LinearLayout.HORIZONTAL
                    for (j in 0 until keys.length()) {
                        val off = dis?.optBoolean(j) == true
                        val primary = j == 0
                        val b = text(a, labels.optString(j), 16f, if (primary) 0xFF111111.toInt() else TEXT, 700)
                        b.gravity = Gravity.CENTER
                        val bg = GradientDrawable(); bg.cornerRadius = dp(a, 40f).toFloat()
                        if (primary) bg.setColor(accent) else { bg.setColor(0x0DFFFFFF); bg.setStroke(Math.max(1, dp(a, 1f)), BORDER) }
                        b.background = bg; b.alpha = if (off) 0.4f else 1f
                        if (!off) { val k = keys.optString(j); b.setOnClickListener { NativeSettingsScreen.phonePress(k) } }
                        bar.addView(b, LinearLayout.LayoutParams(0, dp(a, 48f), 1f).also { if (j > 0) it.leftMargin = dp(a, 10f) })
                    }
                    col.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(a, 12f) })
                }
                "ver" -> col.addView(text(a, o.optString("t"), 13f, MUTED).also { it.gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(a, 20f) })
            }
        }
        sv.removeAllViews()
        sv.addView(col, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        sv.post { sv.scrollTo(0, keep) }
        PhoneChrome.bringBarToFront()
    }
}
