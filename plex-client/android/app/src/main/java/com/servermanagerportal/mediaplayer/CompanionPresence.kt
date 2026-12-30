package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.servermanagerportal.mediaplayer.sptv.SptvController

/**
 * Shows on the TV, at all times, when a paired phone (the companion) is connected: a small "Phone connected" pill in the bottom corner of every screen.
 * The phone sends a light signed ping every few seconds while its app is open; the TV counts it as connected for a short while after the last one.
 */
object CompanionPresence {
    private val main = Handler(Looper.getMainLooper())
    private var badge: TextView? = null
    private var poll: Runnable? = null
    @Volatile private var beating = false
    /** What the paired TV is playing (the phone's header pill shows it); empty when nothing is. */
    @Volatile var nowPlaying = ""
    private var beatThread: Thread? = null

    private fun tv(c: Context) = c.packageManager.let { it.hasSystemFeature("android.software.leanback") || it.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK) }

    /** The screen in front, for pairing started from Settings. */
    @Volatile @JvmStatic var current: Activity? = null

    @JvmStatic fun resume(a: Activity) {
        current = a
        val c = a.applicationContext
        if (tv(c)) {
            Thread { try { if (SptvController.store(c).peers().isNotEmpty()) SptvSyncNet.ensureServer(c) } catch (_: Exception) { } }.start()
            show(a)
        } else { showPhone(a); startBeat(c) }
    }

    @JvmStatic fun pause() {
        poll?.let { main.removeCallbacks(it) }; poll = null
        badge?.let { (it.parent as? ViewGroup)?.removeView(it) }; badge = null
        beating = false
        beatThread?.interrupt(); beatThread = null
    }

    // ---- TV: the pill ----

    private fun show(a: Activity) {
        pause()
        val u = a.resources.displayMetrics.widthPixels / 1920f
        // a small dot in the very corner, past the clock: it says a phone is linked without ever sitting on a panel
        val dotSize = Math.max(10, (14 * u).toInt())
        val dot = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(74, 210, 120)); setStroke(Math.max(1, (2 * u).toInt()), Color.argb(160, 0, 0, 0)) }
        val t = TextView(a).apply {
            background = dot; contentDescription = "Phone connected"
            isFocusable = false; isClickable = false; visibility = android.view.View.GONE; elevation = 40f
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val root = a.findViewById<ViewGroup>(android.R.id.content) as? FrameLayout ?: return
        root.addView(t, FrameLayout.LayoutParams(dotSize, dotSize, Gravity.TOP or Gravity.END).apply { rightMargin = (12 * u).toInt(); topMargin = (12 * u).toInt() })
        badge = t
        val r = object : Runnable { override fun run() {
            val names = SptvSyncNet.companions()
            if (names.isEmpty()) t.visibility = android.view.View.GONE
            else { t.visibility = android.view.View.VISIBLE }
            main.postDelayed(this, 3000)
        } }
        poll = r; main.post(r)
    }

    // ---- phone: the pill that opens the remote ----

    private fun showPhone(a: Activity) {
        pause()
        val d = a.resources.displayMetrics.density
        val t = TextView(a).apply {
            setTextColor(Color.WHITE); textSize = 12f; setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding((10 * d).toInt(), (4 * d).toInt(), (12 * d).toInt(), (4 * d).toInt())
            background = GradientDrawable().apply { setColor(Color.argb(235, 16, 20, 28)); cornerRadius = 40 * d; setStroke(Math.max(1, d.toInt()), Color.argb(110, 255, 255, 255)) }
            visibility = android.view.View.GONE; elevation = 40f
            setOnClickListener { if (SptvSyncNet.reachableTv(a.applicationContext) != null) PhoneRemote.open(a) else NativeSptvSyncUi.open(a) { } }
        }
        val root = a.findViewById<ViewGroup>(android.R.id.content) as? FrameLayout ?: return
        root.addView(t, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { rightMargin = (14 * d).toInt(); topMargin = Math.max(0, PhoneChrome.barHeight(a) - (35 * d).toInt()) }) // in the header, level with the menu button: the bar is empty there
        badge = t
        val r = object : Runnable { override fun run() {
            val tv = SptvSyncNet.reachableTv(a.applicationContext)
            t.text = if (tv == null) "Companion" else if (nowPlaying.isNotEmpty()) "\u25B6  " + (if (nowPlaying.length > 20) nowPlaying.take(19).trimEnd() + "\u2026" else nowPlaying) else "\u25CF  TV remote"; t.visibility = android.view.View.VISIBLE // not connected: "Companion" opens the setup screen
            main.postDelayed(this, 3000)
        } }
        poll = r; main.post(r)
    }

    // ---- phone: the ping ----

    private fun startBeat(c: Context) {
        if (beating) return
        beating = true
        beatThread = Thread {
            var round = 0
            while (beating) {
                try {
                    val peers = SptvController.store(c).peers()
                    for (p in peers) {
                        val ok = SptvSyncNet.ping(c, p)
                        if (!ok && round % 4 == 0) SptvSyncNet.rememberFromDiscovery(c, p) // lost it: look again about once a minute
                    }
                    val tvPeer = SptvSyncNet.reachableTv(c)
                    val pl = if (tvPeer == null) null else SptvSyncNet.command(c, tvPeer, "state")?.optJSONObject("player")
                    nowPlaying = pl?.optString("title").orEmpty()
                    PhoneNowPlaying.update(c, nowPlaying, pl?.optBoolean("playing") == true, tvPeer?.name.orEmpty().ifBlank { "TV" })
                } catch (_: Exception) { }
                round++
                try { Thread.sleep(9_000) } catch (_: InterruptedException) { return@Thread }
            }
        }.also { it.isDaemon = true; it.start() }
    }
}
