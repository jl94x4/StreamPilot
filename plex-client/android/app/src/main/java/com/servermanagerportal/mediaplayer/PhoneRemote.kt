package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.servermanagerportal.mediaplayer.sptv.SptvPeer
import org.json.JSONArray
import org.json.JSONObject

/**
 * The phone as the TV's remote: what the TV is playing (play, pause, seek, next, stop, audio, subtitles, volume), its SPTV channels to tune,
 * and a way to open or play any title on it. Talks to the paired TV ([SptvSyncNet.command]); only works on the same Wi-Fi.
 */
object PhoneRemote {
    private val main = Handler(Looper.getMainLooper())
    private var dialog: Dialog? = null

    private fun toast(a: Activity, text: String) = a.runOnUiThread { AppToast.show(a, text, false) }

    /** Opens or plays a title on the paired TV (the title page, or straight playback). */
    private const val SEND_KEY = "smp.native.companion.sendDefault"
    /** Settings > Account > Companion devices: what tapping a title on the remote does. "ask" (default), "show" or "play". */
    fun sendDefault(c: android.content.Context): String = com.servermanagerportal.mediaplayer.data.AppPrefs(c).get(SEND_KEY)?.takeIf { it == "show" || it == "play" } ?: "ask"
    fun cycleSendDefault(c: android.content.Context): String {
        val next = when (sendDefault(c)) { "ask" -> "show"; "show" -> "play"; else -> "ask" }
        com.servermanagerportal.mediaplayer.data.AppPrefs(c).put(SEND_KEY, next); return next
    }
    fun sendDefaultLabel(c: android.content.Context) = when (sendDefault(c)) { "show" -> "Show on TV"; "play" -> "Play on TV"; else -> "Ask each time" }

    /** A tap on a title in the remote: does what the setting says, or asks. */
    private fun sendByDefault(a: Activity, key: String, serverId: String?, title: String) {
        when (sendDefault(a.applicationContext)) {
            "show" -> sendTitle(a, key, serverId, false)
            "play" -> sendTitle(a, key, serverId, true)
            else -> AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title)
                .setItems(arrayOf("Play on TV", "Show on TV", "Play next on TV")) { _, w -> if (w == 2) queueTitle(a, key, serverId, title) else sendTitle(a, key, serverId, w == 0) }.show()
        }
    }

    fun queueTitle(a: Activity, key: String, serverId: String?, title: String) {
        val c = a.applicationContext
        val tv = SptvSyncNet.pairedTv(c) ?: return
        Thread {
            val r = SptvSyncNet.command(c, tv, "queueAdd", JSONObject().put("key", key).put("serverId", serverId ?: "").put("title", title))
            toast(a, if (r == null) "Could not reach ${tv.name}. Same Wi-Fi?" else "Added to ${tv.name}'s play-next list")
        }.start()
    }

    fun sendTitle(a: Activity, key: String, serverId: String?, play: Boolean) {
        val c = a.applicationContext
        val tv = SptvSyncNet.pairedTv(c) ?: run { toast(a, "No TV is paired. Pair it in SPTV > Sync with another device."); return }
        Thread {
            val r = SptvSyncNet.command(c, tv, if (play) "playTitle" else "open", JSONObject().put("key", key).put("serverId", serverId ?: ""))
            toast(a, when { r == null -> "Could not reach ${tv.name}. Same Wi-Fi?"; !r.optBoolean("ok") -> "${tv.name} could not open that."; play -> "Playing on ${tv.name}"; else -> "Opened on ${tv.name}" })
        }.start()
    }

    // ---- the remote screen ----

    private fun dp(a: Activity, v: Float) = Math.round(v * a.resources.displayMetrics.density)

    private fun text(a: Activity, t: String, sp: Float, bold: Boolean, color: Int, lines: Int = 1) = TextView(a).apply {
        text = t; textSize = sp; setTextColor(color); maxLines = lines; ellipsize = android.text.TextUtils.TruncateAt.END; includeFontPadding = false
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun bg(a: Activity, color: Int, r: Float) = GradientDrawable().apply { setColor(color); cornerRadius = dp(a, r).toFloat() }

    private fun button(a: Activity, label: String, primary: Boolean = false, onTap: () -> Unit) = TextView(a).apply {
        text = label; textSize = 20f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (primary) Color.rgb(20, 16, 0) else Color.WHITE)
        background = bg(a, if (primary) NativeTheme.gold else Color.argb(255, 38, 44, 58), 16f)
        setPadding(dp(a, 8f), dp(a, 14f), dp(a, 8f), dp(a, 14f)); isClickable = true
        setOnClickListener { onTap() }
    }

    private fun row(a: Activity, vararg v: View) = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        v.forEach { x -> addView(x, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(a, 4f); rightMargin = dp(a, 4f) }) }
    }

    private fun clock(ms: Long): String { val s = Math.max(0, ms / 1000); return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

    fun open(a: Activity) {
        if (dialog != null) return
        val c = a.applicationContext
        val tv = SptvSyncNet.pairedTv(c) ?: run { toast(a, "No TV is paired. Pair it in SPTV > Sync with another device."); return }
        val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val scroll = ScrollView(a).apply { setBackgroundColor(Color.rgb(10, 13, 20)); isFillViewport = true }
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(a, 24f), dp(a, 52f), dp(a, 24f), dp(a, 110f)) }
        scroll.addView(col, ViewGroup.LayoutParams(-1, -2))
        val frame = android.widget.FrameLayout(a).apply { setBackgroundColor(Color.rgb(10, 13, 20)) }
        frame.addView(scroll, android.widget.FrameLayout.LayoutParams(-1, -1))
        dlg.setContentView(frame)
        dlg.window?.apply { setBackgroundDrawable(ColorDrawable(Color.rgb(10, 13, 20))); setLayout(-1, -1); clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND) }

        // top: the TV and whether it answers, and a close button
        val dot = View(a).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(120, 120, 120)) } }
        val name = text(a, tv.name.ifBlank { "TV" }, 18f, true, Color.WHITE)
        val link = text(a, "Connecting", 13f, false, Color.argb(160, 255, 255, 255))
        val who = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; addView(name); addView(link, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(a, 2f) }) }
        val close = text(a, "\u2715", 22f, true, Color.WHITE).apply { gravity = Gravity.CENTER; setOnClickListener { dlg.dismiss() }; isClickable = true }
        val top = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(dot, LinearLayout.LayoutParams(dp(a, 10f), dp(a, 10f)).apply { rightMargin = dp(a, 12f) })
            addView(who, LinearLayout.LayoutParams(0, -2, 1f))
            addView(close, LinearLayout.LayoutParams(dp(a, 44f), dp(a, 44f)))
        }
        col.addView(top, LinearLayout.LayoutParams(-1, -2))
        // only while the TV has a text box open: a slim bar, never a pop-up
        val typeBar = text(a, "", 14f, true, Color.rgb(24, 18, 0)).apply {
            gravity = Gravity.CENTER; visibility = View.GONE; isClickable = true
            background = bg(a, NativeTheme.gold, 14f); setPadding(dp(a, 14f), dp(a, 11f), dp(a, 14f), dp(a, 11f))
        }
        col.addView(typeBar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 14f) })

        // what is playing: one tidy strip
        val strip = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = bg(a, Color.rgb(22, 27, 39), 18f); setPadding(dp(a, 16f), dp(a, 14f), dp(a, 16f), dp(a, 10f)) }
        val title = text(a, "Nothing playing", 17f, true, Color.WHITE)
        val status = text(a, "", 13f, false, Color.argb(170, 255, 255, 255))
        val seek = SeekBar(a).apply {
            max = 1000; setPadding(dp(a, 6f), 0, dp(a, 6f), 0)
            progressTintList = android.content.res.ColorStateList.valueOf(NativeTheme.gold)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(90, 255, 255, 255))
            thumbTintList = android.content.res.ColorStateList.valueOf(NativeTheme.gold)
        }
        val tPos = text(a, "0:00", 12f, false, Color.argb(190, 255, 255, 255))
        val tDur = text(a, "", 12f, false, Color.argb(190, 255, 255, 255)).apply { gravity = Gravity.END }
        val times = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; addView(tPos, LinearLayout.LayoutParams(0, -2, 1f)); addView(tDur, LinearLayout.LayoutParams(0, -2, 1f)) }
        val upNext = text(a, "", 12f, false, NativeTheme.gold).apply { visibility = View.GONE; isClickable = true }
        strip.addView(title); strip.addView(upNext, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 3f) }); strip.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 3f) })
        strip.addView(seek, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 8f) }); strip.addView(times)
        col.addView(strip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 18f) })

        var last: JSONObject? = null
        var dragging = false
        fun send(cmd: String, args: JSONObject = JSONObject(), then: ((JSONObject?) -> Unit)? = null) {
            Thread {
                val r = SptvSyncNet.command(c, tv, cmd, args)
                main.post { if (dialog === dlg) { if (r == null) link.text = "Cannot reach the TV. Same Wi-Fi?"; then?.invoke(r) } }
            }.start()
        }

        // search: type here, send a result to the TV
        val searchBox = android.widget.EditText(a).apply {
            hint = "Search your library"; setHintTextColor(Color.argb(120, 255, 255, 255)); setTextColor(Color.WHITE); textSize = 16f; isSingleLine = true
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH; inputType = android.text.InputType.TYPE_CLASS_TEXT
            background = bg(a, Color.rgb(22, 27, 39), 16f); setPadding(dp(a, 16f), dp(a, 12f), dp(a, 16f), dp(a, 12f))
        }
        col.addView(searchBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 14f) })
        val found = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        col.addView(found, LinearLayout.LayoutParams(-1, -2))
        var searchSeq = 0
        fun showResults(list: List<JSONObject>) {
            found.removeAllViews()
            list.forEach { r ->
                val key = r.optString("ratingKey"); val sid = r.optString("serverId").takeIf { it != "null" }
                val isEp = r.optString("type") == "episode"
                val sub = (if (isEp) listOf(r.optString("showTitle"), "S" + r.optString("parentIndex") + " E" + r.optString("index")).filter { it.isNotBlank() && it != "null" }.joinToString(" \u00B7 ") else r.optString("type").replaceFirstChar { it.uppercase() } + (r.optString("year").takeIf { it.isNotBlank() && it != "null" && it != "0" }?.let { " \u00B7 $it" } ?: ""))
                val card = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = bg(a, Color.rgb(22, 27, 39), 14f); setPadding(dp(a, 14f), dp(a, 10f), dp(a, 10f), dp(a, 10f)) }
                val words = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
                words.addView(text(a, if (isEp) r.optString("title") else r.optString("title"), 15f, true, Color.WHITE)); words.addView(text(a, sub, 12f, false, Color.argb(160, 255, 255, 255)))
                card.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
                card.addView(text(a, "Next", 13f, true, Color.WHITE).apply { setPadding(dp(a, 12f), dp(a, 8f), dp(a, 12f), dp(a, 8f)); background = bg(a, Color.rgb(36, 42, 58), 12f); isClickable = true; setOnClickListener { queueTitle(a, key, sid, r.optString("title")) } }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(a, 8f) })
                card.addView(text(a, "Show", 13f, true, Color.WHITE).apply { setPadding(dp(a, 12f), dp(a, 8f), dp(a, 12f), dp(a, 8f)); background = bg(a, Color.rgb(36, 42, 58), 12f); isClickable = true; setOnClickListener { sendTitle(a, key, sid, false) } })
                card.addView(text(a, "Play", 13f, true, Color.rgb(24, 18, 0)).apply { setPadding(dp(a, 12f), dp(a, 8f), dp(a, 12f), dp(a, 8f)); background = bg(a, NativeTheme.gold, 12f); isClickable = true; setOnClickListener { sendTitle(a, key, sid, true) } }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(a, 8f) })
                found.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 8f) })
            }
        }
        searchBox.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c1: Int, a1: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b1: Int, c1: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val q = s?.toString()?.trim().orEmpty(); val mine = ++searchSeq
                if (q.length < 2) { found.removeAllViews(); return }
                main.postDelayed({ if (mine == searchSeq && dialog === dlg) Thread { val rs = searchLibrary(c, q); main.post { if (mine == searchSeq && dialog === dlg) showResults(rs) } }.start() }, 450)
            }
        })

        // the pad
        val pad = RemoteDPad(a) { z ->
            val playingNow = last?.optJSONObject("player") != null
            when (z) {
                RemoteDPad.CENTER -> if (playingNow) send("toggle") else send("wake") { toast(a, "Woke ${tv.name}") }
                RemoteDPad.UP -> send("volume", JSONObject().put("arg", 1))
                RemoteDPad.DOWN -> send("volume", JSONObject().put("arg", -1))
                RemoteDPad.LEFT -> if (playingNow) send("seekBy", JSONObject().put("arg", -10000))
                RemoteDPad.RIGHT -> if (playingNow) send("seekBy", JSONObject().put("arg", 30000))
            }
        }
        val padSize = Math.min(dp(a, 300f), a.resources.displayMetrics.widthPixels - dp(a, 96f))
        col.addView(pad, LinearLayout.LayoutParams(padSize, padSize).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(a, 26f) })
        val volLabel = text(a, "", 12f, true, Color.argb(150, 255, 255, 255)).apply { gravity = Gravity.CENTER; letterSpacing = 0.1f }
        col.addView(volLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 10f) })
        // the trackpad: swapped in for the pad behind the Pad button
        val trackBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        trackBox.addView(RemoteTrackpad(a) { k -> send("key", JSONObject().put("id", k)) }, LinearLayout.LayoutParams(-1, dp(a, 260f)))
        val trackBtns = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        trackBtns.addView(RemoteButton(a, "back", "Back") { send("key", JSONObject().put("id", "back")) }.also { it.layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        trackBtns.addView(RemoteButton(a, "list", "Menu") { send("key", JSONObject().put("id", "menu")) }.also { it.layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        trackBox.addView(trackBtns, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 12f) })
        col.addView(trackBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 26f) })

        // round buttons
        fun cell(v: View) = v.also { it.layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        val rowA = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        val bPrev = RemoteButton(a, "prev", "Previous") { send("prev") }
        val bStop = RemoteButton(a, "stop", "Stop") { send("stop") }
        val bNext = RemoteButton(a, "next", "Next") { send("next") }
        listOf(bPrev, bStop, bNext).forEach { rowA.addView(cell(it)) }
        col.addView(rowA, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 22f) })
        val rowB = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 3f; gravity = Gravity.CENTER_HORIZONTAL }
        val rowC = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 3f; gravity = Gravity.CENTER_HORIZONTAL }
        val sleepNames = arrayOf("Off", "15 minutes", "30 minutes", "45 minutes", "End of episode", "After 1 more episode", "After 2 more episodes", "At the credits")
        val bSleep = RemoteButton(a, "moon", "Sleep") { AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Sleep timer").setItems(sleepNames) { _, w -> send("sleep", JSONObject().put("arg", w)) { toast(a, "Sleep: " + sleepNames[w]) } }.show() }
        var padMode = false
        val bPad = RemoteButton(a, "pad", "Pad") {
            padMode = !padMode
            pad.visibility = if (padMode) View.GONE else View.VISIBLE; volLabel.visibility = pad.visibility; trackBox.visibility = if (padMode) View.VISIBLE else View.GONE
        }
        val bSub = RemoteButton(a, "cc", "Subtitles") { pickTrack(a, last, false) { id -> send("sub", JSONObject().put("id", id)) } }
        val bAudio = RemoteButton(a, "audio", "Audio") { pickTrack(a, last, true) { id -> send("audio", JSONObject().put("id", id)) } }
        val chHeader = text(a, "SPTV CHANNELS", 12f, true, NativeTheme.gold).apply { letterSpacing = 0.16f }
        val bList = RemoteButton(a, "list", "Channels") { scroll.post { scroll.smoothScrollTo(0, chHeader.top - dp(a, 12f)) } }
        val bWake = RemoteButton(a, "power", "Wake") { send("wake") { toast(a, "Woke ${tv.name}") } }
        listOf(bSub, bAudio, bSleep).forEach { rowB.addView(cell(it)) }
        listOf(bPad, bList, bWake).forEach { rowC.addView(cell(it)) }
        col.addView(rowB, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 6f) })
        col.addView(rowC, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 6f) })

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) { val d = last?.optJSONObject("player")?.optLong("dur") ?: 0L; tPos.text = clock(d * p / 1000) } }
            override fun onStartTrackingTouch(s: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(s: SeekBar) {
                dragging = false
                val d = last?.optJSONObject("player")?.optLong("dur") ?: 0L
                if (d > 0) send("seekTo", JSONObject().put("arg", d * s.progress / 1000))
            }
        })

        col.addView(chHeader, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 30f) })
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 12f) })

        // continue watching: what this profile's Home showed last, one tap to put it on the TV
        val recent = NativeBoot.recentForRemote(c)
        val cwHeader = text(a, "CONTINUE WATCHING", 12f, true, NativeTheme.gold).apply { letterSpacing = 0.16f }
        if (recent.isNotEmpty()) {
            col.addView(cwHeader, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 30f) })
            val strip2 = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            recent.forEachIndexed { i, it ->
                val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; isClickable = true }
                val pic = NativeSptvUi.poster(a, it.optString("img"), 110f, 165f, 10f)
                box.addView(pic, LinearLayout.LayoutParams(dp(a, 110f), dp(a, 165f)))
                box.addView(text(a, it.optString("title"), 12f, true, Color.WHITE), LinearLayout.LayoutParams(dp(a, 110f), -2).apply { topMargin = dp(a, 6f) })
                val pr = it.optDouble("progress", 0.0)
                if (pr > 0) box.addView(View(a).apply { setBackgroundColor(NativeTheme.gold) }, LinearLayout.LayoutParams((dp(a, 110f) * pr.coerceIn(0.0, 1.0)).toInt().coerceAtLeast(dp(a, 4f)), dp(a, 3f)).apply { topMargin = dp(a, 4f) })
                box.setOnClickListener { sendByDefault(a, recent[i].optString("key"), null, recent[i].optString("title")) }
                strip2.addView(box, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) leftMargin = dp(a, 12f) })
            }
            col.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(strip2) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 12f); leftMargin = -dp(a, 0f) })
        }

        // quick links, pinned to the bottom once you scroll down
        val links = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; visibility = View.GONE
            background = bg(a, Color.argb(240, 22, 27, 39), 28f); setPadding(dp(a, 8f), dp(a, 8f), dp(a, 8f), dp(a, 8f)); elevation = dp(a, 8f).toFloat()
        }
        fun chip(label: String, go: () -> Unit) = text(a, label, 14f, true, Color.WHITE).apply {
            gravity = Gravity.CENTER; setPadding(dp(a, 16f), dp(a, 10f), dp(a, 16f), dp(a, 10f)); background = bg(a, Color.rgb(36, 42, 58), 20f); isClickable = true; setOnClickListener { go() }
        }
        links.addView(chip("\u25B6  Remote") { scroll.smoothScrollTo(0, 0) })
        links.addView(chip("Channels") { scroll.smoothScrollTo(0, chHeader.top - dp(a, 12f)) }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(a, 8f) })
        if (recent.isNotEmpty()) links.addView(chip("Continue") { scroll.smoothScrollTo(0, cwHeader.top - dp(a, 12f)) }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(a, 8f) })
        frame.addView(links, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(a, 28f) })
        scroll.viewTreeObserver.addOnScrollChangedListener { links.visibility = if (scroll.scrollY > dp(a, 90f)) View.VISIBLE else View.GONE }

        var typeDialog = false
        fun paint(r: JSONObject) {
            last = r
            val typing = r.optJSONObject("typing")
            if (typing != null) {
                typeBar.text = "\u2328  Type on your phone: " + typing.optString("title")
                typeBar.visibility = View.VISIBLE
                typeBar.setOnClickListener {
                    if (typeDialog) return@setOnClickListener
                    typeDialog = true
                    val edit = android.widget.EditText(a).apply { setText(typing.optString("text")); setSelection(text.length); isSingleLine = true; inputType = android.text.InputType.TYPE_CLASS_TEXT }
                    var pending: Runnable? = null
                    edit.addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, st: Int, c1: Int, a1: Int) {}
                        override fun onTextChanged(s: CharSequence?, st: Int, b1: Int, c1: Int) {}
                        override fun afterTextChanged(s: android.text.Editable?) {
                            pending?.let { main.removeCallbacks(it) }
                            val v = s?.toString().orEmpty()
                            pending = Runnable { send("text", JSONObject().put("id", v)) }.also { main.postDelayed(it, 220) }
                        }
                    })
                    val d = AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(typing.optString("title")).setView(edit)
                        .setPositiveButton("Done") { _, _ -> pending?.let { main.removeCallbacks(it) }; send("text", JSONObject().put("id", edit.text.toString())) }
                        .setNegativeButton("Close", null).create()
                    d.setOnDismissListener { typeDialog = false }
                    d.setOnShowListener { edit.requestFocus(); d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE) }
                    d.show()
                }
            } else typeBar.visibility = View.GONE
            link.text = "Connected"; (dot.background as GradientDrawable).setColor(Color.rgb(74, 210, 120))
            val p = r.optJSONObject("player")
            val on = p != null
            strip.visibility = View.VISIBLE
            pad.live = true; pad.playing = p?.optBoolean("playing") == true
            listOf(bPrev, bStop, bNext).forEach { it.alpha = if (on) 1f else 0.35f }
            bSub.visibility = if (on && (p?.optJSONArray("subs")?.length() ?: 0) > 0) View.VISIBLE else View.GONE
            bAudio.visibility = if (on && (p?.optJSONArray("audio")?.length() ?: 0) > 1) View.VISIBLE else View.GONE
            bSleep.visibility = if (on) View.VISIBLE else View.GONE
            val q = r.optJSONArray("queue")
            if (q != null && q.length() > 0) {
                upNext.text = "Up next (" + q.length() + "): " + (0 until q.length()).joinToString(", ") { q.getJSONObject(it).optString("title") } + "   \u00B7 tap to clear"
                upNext.visibility = View.VISIBLE
                upNext.setOnClickListener { send("queueClear") }
            } else upNext.visibility = View.GONE
            rowB.visibility = if (on) View.VISIBLE else View.GONE
            if (p != null) {
                title.text = p.optString("title").ifBlank { "Playing" }
                val sl = p.optLong("sleepLeftMs", -1); val sm = p.optString("sleepMode")
                val epLine = p.optString("sub").takeIf { it.isNotBlank() && it != "null" && !it.equals(p.optString("title"), true) }.orEmpty()
                status.text = (if (epLine.isNotEmpty()) epLine + " \u00B7 " else "") + (if (p.optBoolean("playing")) "Playing" else "Paused") + (if (p.optBoolean("sptv")) " \u00B7 SPTV channel" else "") +
                    (if (sl >= 0) " \u00B7 Sleep in " + Math.max(1, (sl + 59999) / 60000) + " min" else if (sm == "end") " \u00B7 Sleep at end" else if (sm == "credits") " \u00B7 Sleep at credits" else if (sm == "episodes") " \u00B7 Sleep after episodes" else "")
                val d = p.optLong("dur"); val pos = p.optLong("pos")
                tDur.text = if (d > 0) clock(d) else ""
                if (!dragging) { tPos.text = clock(pos); seek.progress = if (d > 0) (pos * 1000 / d).toInt().coerceIn(0, 1000) else 0 }
                seek.isEnabled = d > 0 && !p.optBoolean("sptv")
                seek.visibility = View.VISIBLE; times.visibility = View.VISIBLE
            } else {
                title.text = "Nothing playing"; status.text = "Pick a channel below, or send a title from your phone."
                seek.visibility = View.GONE; times.visibility = View.GONE
            }
            val vm = r.optInt("volMax")
            volLabel.text = if (vm > 0) "VOLUME  ${r.optInt("vol")} / $vm" else ""
        }

        fun paintChannels(arr: JSONArray) {
            list.removeAllViews()
            if (arr.length() == 0) list.addView(text(a, "No SPTV channels on the TV yet.", 15f, false, Color.argb(150, 255, 255, 255)))
            for (i in 0 until arr.length()) {
                val ch = arr.getJSONObject(i)
                val item = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = bg(a, Color.rgb(22, 27, 39), 16f); setPadding(dp(a, 16f), dp(a, 12f), dp(a, 16f), dp(a, 12f)); isClickable = true }
                item.addView(text(a, (if (ch.optBoolean("fav")) "\u2605 " else "") + ch.optInt("number") + "  " + ch.optString("name"), 17f, true, Color.WHITE))
                if (ch.optString("now").isNotBlank()) item.addView(text(a, ch.optString("now"), 13f, false, Color.argb(170, 255, 255, 255)), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 3f) })
                item.setOnClickListener { send("tune", JSONObject().put("id", ch.optString("id"))) { toast(a, "Tuning ${ch.optString("name")}"); scroll.smoothScrollTo(0, 0) } }
                list.addView(item, LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = dp(a, 8f) })
            }
        }

        dialog = dlg
        dlg.setOnDismissListener { dialog = null }
        dlg.show()
        send("channels") { r -> r?.optJSONArray("channels")?.let { paintChannels(it) } }
        // the TV's state, about once a second while this is open
        Thread {
            while (dialog === dlg) {
                val r = SptvSyncNet.command(c, tv, "state")
                main.post { if (dialog === dlg) { if (r != null) paint(r) else { link.text = "Cannot reach the TV. Same Wi-Fi?"; (dot.background as GradientDrawable).setColor(Color.rgb(220, 80, 80)) } } }
                try { Thread.sleep(1200) } catch (_: InterruptedException) { return@Thread }
            }
        }.also { it.isDaemon = true }.start()
    }

    /** Plex search (the phone's own): shows, films and episodes, a few of each, for sending to the TV. */
    private fun searchLibrary(c: android.content.Context, q: String): List<JSONObject> = try {
        val prefs = com.servermanagerportal.mediaplayer.data.AppPrefs(c)
        val state = com.servermanagerportal.mediaplayer.data.MirroredPlexState(prefs)
        val excluded = { com.servermanagerportal.mediaplayer.data.NativeSettings(prefs).player().optJSONArray("searchExcludedLibraries")?.let { arr -> (0 until arr.length()).map { arr.optString(it) }.toSet() } ?: emptySet() }
        val found = com.servermanagerportal.mediaplayer.data.SearchService(com.servermanagerportal.mediaplayer.data.PlexClient(state, com.servermanagerportal.mediaplayer.data.HttpUrlTransport()), state, excluded).search(q).opt("results")
        NativeSearch.byType(com.servermanagerportal.mediaplayer.data.Js.list(found)).filter { it.optString("type") in setOf("movie", "show", "episode") && it.optString("ratingKey").all { ch -> ch.isDigit() } }.take(8)
    } catch (e: Exception) { emptyList() }

    private fun pickTrack(a: Activity, state: JSONObject?, audio: Boolean, pick: (String) -> Unit) {
        val p = state?.optJSONObject("player") ?: return
        val arr = p.optJSONArray(if (audio) "audio" else "subs") ?: return
        val ids = ArrayList<String>(); val labels = ArrayList<String>()
        if (!audio) { ids.add(""); labels.add("Off") }
        for (i in 0 until arr.length()) { ids.add(arr.getJSONObject(i).optString("id")); labels.add(arr.getJSONObject(i).optString("label")) }
        val now = p.optString(if (audio) "audioId" else "subId")
        val checked = ids.indexOf(now).coerceAtLeast(0)
        AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(if (audio) "Audio" else "Subtitles")
            .setSingleChoiceItems(labels.toTypedArray(), checked) { d, which -> d.dismiss(); pick(ids[which]) }.show()
    }
}
