package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.app.AlertDialog
import android.widget.EditText
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.iptv.IptvItemEdits
import com.servermanagerportal.mediaplayer.data.iptv.IptvLists
import com.servermanagerportal.mediaplayer.data.iptv.IptvRuleStore

/**
 * The hold-OK menu on an IPTV channel, film or series (developer mode). Hide and Rename write ordinary sorter rules, so this menu and
 * Settings > IPTV > Playlist sorter are one system; "My lists" are named channel collections shown as chips in Live TV.
 */
object NativeIptvMenu {
    private fun rules(c: android.content.Context) = IptvRuleStore(AppPrefs(c))

    /** A live channel: favourite, hide, rename, add to / remove from a list. [inList] is the list being shown ("" for a category). */
    fun channel(a: Activity, accountId: String, id: Long, name: String, favorite: Boolean, inList: String, onFavorite: () -> Unit, onChanged: () -> Unit, onCatchUp: (() -> Unit)? = null) {
        val c = a.applicationContext
        val labels = ArrayList<String>(); val acts = ArrayList<() -> Unit>()
        if (onCatchUp != null) { labels.add("Catch-up (watch an earlier programme)"); acts.add(onCatchUp) }
        labels.add(if (favorite) "Remove from favourites" else "Add to favourites"); acts.add(onFavorite)
        labels.add("Hide this channel"); acts.add { rules(c).save(accountId, IptvItemEdits.hide(rules(c).rules(accountId), "live", id)); onChanged() }
        labels.add("Rename..."); acts.add { ask(a, "Rename channel", name) { n -> rules(c).save(accountId, IptvItemEdits.rename(rules(c).rules(accountId), "live", id, n)); onChanged() } }
        if (inList.isNotEmpty()) { labels.add("Remove from \"$inList\""); acts.add { IptvLists(AppPrefs(c), accountId).remove(inList, id); onChanged() } }
        labels.add("Add to a list..."); acts.add { pickList(a, accountId, id, onChanged) }
        AlertDialog.Builder(a).setTitle(name).setItems(labels.toTypedArray()) { _, i -> acts[i]() }.setNegativeButton(android.R.string.cancel, null).show()
    }

    /** A film or series: hide it or rename it. */
    fun item(a: Activity, accountId: String, kind: String, id: Long, name: String, onChanged: () -> Unit) {
        val c = a.applicationContext
        val labels = arrayOf("Hide this title", "Rename...")
        AlertDialog.Builder(a).setTitle(name).setItems(labels) { _, i ->
            if (i == 0) { rules(c).save(accountId, IptvItemEdits.hide(rules(c).rules(accountId), kind, id)); onChanged() }
            else ask(a, "Rename title", name) { n -> rules(c).save(accountId, IptvItemEdits.rename(rules(c).rules(accountId), kind, id, n)); onChanged() }
        }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun pickList(a: Activity, accountId: String, id: Long, onChanged: () -> Unit) {
        val lists = IptvLists(AppPrefs(a.applicationContext), accountId)
        val names = lists.names()
        val labels = names.map { it + (if (lists.contains(it, id)) "  \u2713" else "") } + "New list..."
        AlertDialog.Builder(a).setTitle("Add to a list").setItems(labels.toTypedArray()) { _, i ->
            if (i < names.size) { lists.add(names[i], id); onChanged() }
            else ask(a, "New list", "") { n -> if (n.isNotBlank()) { lists.add(n, id); onChanged() } }
        }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun ask(a: Activity, title: String, current: String, done: (String) -> Unit) {
        val edit = EditText(a).apply { setText(current); setSingleLine(true); setSelection(text.length) }
        val dlg = AlertDialog.Builder(a).setTitle(title).setView(edit)
            .setPositiveButton(android.R.string.ok) { _, _ -> done(edit.text.toString().trim()) }.setNegativeButton(android.R.string.cancel, null).create()
        dlg.setOnShowListener { edit.requestFocus(); dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE) }
        dlg.show()
    }
}
