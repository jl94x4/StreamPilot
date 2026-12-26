package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.PlayLog
import org.json.JSONArray
import org.json.JSONObject
import java.util.Date

/**
 * "Where was I?": the last day's playback on this TV, newest first, with the one the remote was last used in marked.
 * Picking it carries on from that press; picking one that ran on its own starts it from the beginning.
 * Opened from the side menu, or by holding Play / Pause.
 */
object WhereWasI {
    const val TITLE = "Where was I?"
    private var view: NativeMenuView? = null
    private var before: View? = null
    /** One press of Back can arrive twice (key and dispatcher): the second must not go on to leave the app. */
    private var backAt = 0L
    private fun sameBack() = android.os.SystemClock.uptimeMillis() - backAt < 600

    @JvmStatic
    fun show(activity: Activity) {
        if (view != null) return
        val list = PlayLog.read(AppPrefs(activity))
        if (list.isEmpty()) { AppToast.show(activity, "Nothing has played here in the last day", false); return }
        val here = PlayLog.lastUsed(list)
        val clock = android.text.format.DateFormat.getTimeFormat(activity)
        val items = JSONArray()
        list.forEach { e ->
            val name = listOf(e.code, e.show.ifEmpty { e.title }).filter { it.isNotEmpty() }.joinToString("  ")
            val used = here != null && e.ratingKey == here.ratingKey
            items.put(JSONObject().put("k", "row").put("label", name)
                .put("val", if (used) "You" else clock.format(Date(e.playedAt)))
                .put("valDim", !used).put("cur", used))
        }
        before = activity.currentFocus
        val menu = NativeMenuView(activity, NativeHomeImages(activity.applicationContext), object : NativeMenuView.Listener {
            override fun onPick(index: Int, sub: String) {
                val entry = list.getOrNull(index) ?: return
                close()
                play(activity, entry)
            }
            override fun onBack() { backAt = android.os.SystemClock.uptimeMillis(); close() }
            override fun onActivity() {}
        })
        view = menu
        activity.findViewById<ViewGroup>(android.R.id.content)
            .addView(menu, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        menu.setData(JSONObject().put("title", TITLE).put("server", if (here == null) "" else "You last used the remote at " + clock.format(Date(here.usedAt))).put("items", items).toString())
    }

    @JvmStatic
    fun onKey(event: android.view.KeyEvent): Boolean =
        view?.dispatchKeyEvent(event) ?: (event.keyCode == android.view.KeyEvent.KEYCODE_BACK && sameBack())

    /** Newer Android sends Back through the dispatcher, not as a key. */
    @JvmStatic
    fun backIfOpen(): Boolean {
        if (view == null) return sameBack()
        backAt = android.os.SystemClock.uptimeMillis()
        close()
        return true
    }

    private fun close() {
        val menu = view ?: return
        view = null
        menu.hideMenu()
        (menu.parent as? ViewGroup)?.removeView(menu)
        before?.requestFocus()
        before = null
    }

    private fun play(activity: Activity, entry: PlayLog.Entry) {
        val context = activity.applicationContext
        Thread {
            try {
                val intent = PlayerLauncher.intent(context, entry.ratingKey, entry.serverId.ifEmpty { null }, entry.usedPositionMs,
                    PlayPrompts.chooser(context), true, false) ?: return@Thread
                activity.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    activity.startActivity(intent)
                    PlayerLauncher.prefetchRelated(context, intent)
                    activity.overridePendingTransition(0, 0)
                }
            } catch (e: Exception) { android.util.Log.w("WhereWasI", "play failed: ${SpLog.msg(e)}") }
        }.start()
    }
}
