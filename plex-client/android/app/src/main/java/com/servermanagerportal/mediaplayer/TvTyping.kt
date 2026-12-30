package com.servermanagerportal.mediaplayer

import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.EditText

/**
 * Type-for-the-TV: while a text box is open on the TV, the paired phone's remote can offer a keyboard for it.
 * Nothing opens by itself on the phone: the remote only shows a slim "Type on phone" bar, and typing there fills the TV's box live.
 */
object TvTyping {
    private class Target(val title: String, val get: () -> String, val set: (String) -> Unit)
    @Volatile private var target: Target? = null
    private val main = Handler(Looper.getMainLooper())

    /** A text box on the TV: while it is on screen the phone may type into it. Cleared when the box goes away. */
    fun attach(edit: EditText, title: String) {
        val t = Target(title, { edit.text.toString() }, { s -> edit.setText(s); edit.setSelection(edit.text.length) })
        val on = { target = t }
        if (edit.isAttachedToWindow) on()
        edit.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = on()
            override fun onViewDetachedFromWindow(v: View) { if (target === t) target = null }
        })
    }

    /** A text field that is not an EditText (the search screen): its own getter and setter. */
    fun set(title: String, get: () -> String, set: (String) -> Unit) { target = Target(title, get, set) }
    fun clear() { target = null }

    fun state(): org.json.JSONObject? { val t = target ?: return null; return org.json.JSONObject().put("title", t.title).put("text", t.get()) }
    fun type(text: String): Boolean { val t = target ?: return false; main.post { t.set(text.take(120)) }; return true }
}
