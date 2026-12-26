package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView

/**
 * A soft change between phone screens: a picture of what is showing is held over the window, the change is made underneath,
 * and the picture fades away (sliding off to the right when going back). Without one (an old Android, reduced motion, or a
 * fade already running) the change is simply made.
 */
object PhoneFade {
    private var busy = false

    @JvmStatic
    fun run(activity: Activity, back: Boolean, action: Runnable) {
        val main = Handler(Looper.getMainLooper())
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { run(activity, back, action) }; return }
        val decor = activity.window.decorView as? ViewGroup
        if (busy || decor == null || NativeMotion.reduce || Build.VERSION.SDK_INT < 26 || decor.width <= 0 || decor.height <= 0) { action.run(); return }
        busy = true
        try {
            val shot = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(activity.window, shot, { result ->
                if (result != PixelCopy.SUCCESS) { busy = false; action.run(); return@request }
                val cover = ImageView(activity)
                cover.setImageBitmap(shot)
                decor.addView(cover, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                try {
                    action.run()
                } finally {
                    cover.animate().alpha(0f).translationX(if (back) 56f * activity.resources.displayMetrics.density else 0f)
                        .setStartDelay(50L).setDuration(220L).setInterpolator(DecelerateInterpolator())
                        .withEndAction { decor.removeView(cover); busy = false }.start()
                }
            }, main)
        } catch (e: Throwable) { // no surface to copy yet, or no memory for the picture
            SpLog.swallowed(e)
            busy = false
            action.run()
        }
    }

    /** True from the moment a change is asked for until its picture has gone. */
    @JvmStatic fun running(): Boolean = busy
}
