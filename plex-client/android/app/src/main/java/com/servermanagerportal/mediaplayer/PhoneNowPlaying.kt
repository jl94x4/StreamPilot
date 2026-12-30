package com.servermanagerportal.mediaplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.servermanagerportal.mediaplayer.data.AppPrefs

/**
 * Lock-screen controls for the TV: while a paired TV is playing, the phone shows a quiet notification with the title,
 * Play/Pause and Stop. Off until switched on in Settings > Account > Companion devices.
 */
object PhoneNowPlaying {
    private const val KEY = "smp.native.companion.notify"
    private const val CHANNEL = "tv_remote"
    private const val ID = 4711
    private const val ACT = "com.streampilot.mediaplayer.TV_REMOTE"
    @Volatile private var registered = false
    @Volatile private var shown = false

    fun enabled(c: Context) = AppPrefs(c).get(KEY) == "1"
    fun toggle(c: Context): Boolean { val on = !enabled(c); AppPrefs(c).put(KEY, if (on) "1" else "0"); if (!on) clear(c); return on }

    /** Called with each look at the TV: [title] empty when it is not playing anything. */
    fun update(c: Context, title: String, playing: Boolean, tvName: String) {
        if (!enabled(c) || title.isEmpty()) { clear(c); return }
        if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "TV remote", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false); lockscreenVisibility = Notification.VISIBILITY_PUBLIC })
        listen(c)
        fun act(cmd: String, label: String, code: Int): Notification.Action {
            val pi = PendingIntent.getBroadcast(c, code, Intent(ACT).setPackage(c.packageName).putExtra("cmd", cmd), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            return Notification.Action.Builder(null, label, pi).build()
        }
        val open = PendingIntent.getActivity(c, 0, c.packageManager.getLaunchIntentForPackage(c.packageName), PendingIntent.FLAG_IMMUTABLE)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, CHANNEL) else Notification.Builder(c)
        b.setSmallIcon(android.R.drawable.ic_media_play).setContentTitle(title).setContentText((if (playing) "Playing on " else "Paused on ") + tvName)
            .setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PUBLIC).setContentIntent(open)
            .addAction(act("toggle", if (playing) "Pause" else "Play", 1)).addAction(act("stop", "Stop", 2))
        nm.notify(ID, b.build()); shown = true
    }

    fun clear(c: Context) {
        if (!shown) return
        shown = false
        try { (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(ID) } catch (_: Exception) { }
    }

    private fun listen(c: Context) {
        if (registered) return
        registered = true
        val app = c.applicationContext
        val r = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, i: Intent) {
                val cmd = i.getStringExtra("cmd") ?: return
                Thread { SptvSyncNet.reachableTv(app)?.let { SptvSyncNet.command(app, it, cmd) } }.start()
            }
        }
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, IntentFilter(ACT), Context.RECEIVER_NOT_EXPORTED) else app.registerReceiver(r, IntentFilter(ACT))
    }
}
