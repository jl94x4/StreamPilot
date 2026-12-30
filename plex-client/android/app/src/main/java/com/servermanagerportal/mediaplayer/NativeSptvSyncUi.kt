package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import com.servermanagerportal.mediaplayer.NativeSptvUi.Option
import com.servermanagerportal.mediaplayer.sptv.SptvController

/** The "Sync with another device" screens (TV and phone): show a code, pair with a device nearby, sync now, forget a device. */
object NativeSptvSyncUi {
    private const val KICK = "COMPANION"
    private fun toast(a: Activity, text: String) = AppToast.show(a, text, false)
    private fun ui(a: Activity, f: () -> Unit) = a.runOnUiThread { if (!a.isFinishing) f() }

    fun open(a: Activity, done: () -> Unit) {
        val c = a.applicationContext
        val peers = SptvController.store(c).peers()
        val opts = ArrayList<Option>()
        val acts = ArrayList<() -> Unit>()
        fun add(o: Option, f: () -> Unit) { opts.add(o); acts.add(f) }
        add(Option("When I send a title: " + PhoneRemote.sendDefaultLabel(c), "What tapping a title on the phone remote does. Tap to change.")) { PhoneRemote.cycleSendDefault(c); toast(a, "Sending a title: " + PhoneRemote.sendDefaultLabel(c)); open(a, done) }
        if (peers.isNotEmpty() && !a.packageManager.hasSystemFeature("android.software.leanback")) add(Option("Lock-screen controls: " + if (PhoneNowPlaying.enabled(c)) "On" else "Off", "A quiet notification on this phone with Play/Pause and Stop while the TV is playing.")) {
            val on = PhoneNowPlaying.toggle(c)
            if (on && android.os.Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) a.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 71)
            toast(a, "Lock-screen controls " + if (on) "on" else "off"); open(a, done)
        }
        add(Option("Show a code on this screen", "The other device types it to pair with this one.")) { showCode(a, done) }
        add(Option("Pair with a device nearby", "Find the other device on this Wi-Fi and type the code it shows.")) { findDevices(a, done) }
        if (peers.isNotEmpty()) add(Option("Sync SPTV channels now", peers.joinToString(", ") { it.name })) { syncNow(a, done) }
        peers.forEach { p -> add(Option("Sync settings with ${p.name}", "Look, Home layout and playback choices. Only when you press it.")) { settingsSync(a, p, done) } }
        peers.forEach { p -> add(Option("Forget ${p.name}", "Stop sharing with it.")) { SptvController.store(c).forgetPeer(p.id); toast(a, "${p.name} forgotten."); done() } }
        NativeSptvUi.screen(a, KICK, "Companion devices", "Pair your phone and TV to use the phone as a remote, send titles to the TV and share SPTV channels. Both must be on the same Wi-Fi and the same profile.", opts, 0, 56f) { i -> acts.getOrNull(i)?.invoke() }
    }

    /** One button for everything: send this device's settings over, or take the other device's. Asked first; nothing changes otherwise. */
    private fun settingsSync(a: Activity, p: com.servermanagerportal.mediaplayer.sptv.SptvPeer, done: () -> Unit) {
        val c = a.applicationContext
        ui(a) {
            android.app.AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Sync settings with ${p.name}")
                .setMessage("Copies your look, Home layout, hidden libraries and playback choices between the two devices. Your account, servers and pairing are not touched.")
                .setItems(arrayOf("Send mine to ${p.name}", "Get ${p.name}'s settings", "Cancel")) { _, w ->
                    if (w == 2) return@setItems
                    Thread {
                        val msg = try {
                            if (w == 0) {
                                val r = SptvSyncNet.command(c, p, "settingsPut", JSONObject().put("settings", CompanionSettings.export(c)))
                                if (r == null) "Could not reach ${p.name}. Same Wi-Fi?" else if (r.optBoolean("ok")) "Settings sent to ${p.name}." else "${p.name} did not take them."
                            } else {
                                val r = SptvSyncNet.command(c, p, "settingsGet")
                                val s = r?.optJSONObject("settings")
                                if (s == null) "Could not reach ${p.name}. Same Wi-Fi?" else "Settings from ${p.name} applied (${CompanionSettings.import(c, s)} choices)."
                            }
                        } catch (e: Exception) { "Could not sync settings." }
                        ui(a) { toast(a, msg) }
                    }.start()
                }.show()
        }
    }

    private fun showCode(a: Activity, done: () -> Unit) {
        val c = a.applicationContext
        val before = SptvController.store(c).peers().map { it.id + it.key }.toSet() // a device pairing again gets a new key
        var dlg: android.app.Dialog? = null
        val h = Handler(Looper.getMainLooper())
        var live = true
        Thread {
            val code = try { SptvSyncNet.ensureServer(c); SptvSyncNet.newCode() } catch (e: Exception) { null }
            val addr = try { SptvSyncNet.address(c) } catch (e: Exception) { "?" }
            ui(a) {
                if (code == null) { toast(a, "Could not start sharing on this Wi-Fi."); return@ui }
                dlg = NativeSptvUi.busy(a, KICK, code.substring(0, 3) + " " + code.substring(3), "On your other device choose Pair with a device nearby and type this code. If it cannot find this device, choose Type an address instead and enter $addr", 6) { live = false; done() }
                val tick = object : Runnable { override fun run() {
                    if (!live) return
                    val now = SptvController.store(c).peers()
                    val added = now.firstOrNull { it.id + it.key !in before }
                    if (added != null) { live = false; dlg?.dismiss(); toast(a, "Paired with ${added.name}."); syncNow(a, done); return }
                    h.postDelayed(this, 1000)
                } }
                h.postDelayed(tick, 1000)
            }
        }.start()
    }

    private fun findDevices(a: Activity, done: () -> Unit) {
        val c = a.applicationContext
        var cancelled = false
        val dlg = NativeSptvUi.busy(a, KICK, "Looking for devices", "Make sure the other one shows a code") { cancelled = true }
        Thread {
            val found = try { SptvSyncNet.ensureServer(c); SptvSyncNet.discover(c, 4000) } catch (e: Exception) { emptyList() }
            ui(a) {
                if (cancelled) return@ui
                dlg.dismiss()
                val opts = found.map { Option(it.name, "On this Wi-Fi") } + Option("Type an address instead", "Shown under the code on the other device, like 192.168.1.20:41234.")
                NativeSptvUi.screen(a, KICK, if (found.isEmpty()) "No devices found" else "Pick a device", if (found.isEmpty()) "Open Show a code on the other device and try again, or type its address." else "", opts, 0, 56f) { i ->
                    if (i < found.size) askCode(a, found[i].host, found[i].port, done)
                    else NativeSptvUi.ask(a, KICK, "Address", "Like 192.168.1.20:41234", "", false) { t ->
                        val host = t.substringBeforeLast(':', "").trim(); val port = t.substringAfterLast(':', "").trim().toIntOrNull()
                        if (host.isEmpty() || port == null) toast(a, "That is not an address.") else askCode(a, host, port, done)
                    }
                }
            }
        }.start()
    }

    private fun askCode(a: Activity, host: String, port: Int, done: () -> Unit) {
        val c = a.applicationContext
        NativeSptvUi.ask(a, KICK, "Code", "The 6 digit code on the other device.", "", true) { code ->
            val dlg = NativeSptvUi.busy(a, KICK, "Pairing", "Checking the code") { }
            Thread {
                val r = SptvSyncNet.pair(c, host, port, code.filter { it.isDigit() })
                val s = r.peer?.let { SptvSyncNet.sync(c, it, host, port) } // straight away, at the address just used
                ui(a) {
                    dlg.dismiss(); toast(a, if (s != null) r.message + " " + s.message else r.message)
                    done()
                }
            }.start()
        }
    }

    private fun syncNow(a: Activity, done: () -> Unit) {
        val c = a.applicationContext
        var cancelled = false
        val dlg = NativeSptvUi.busy(a, KICK, "Syncing", "Sharing channels") { cancelled = true }
        Thread {
            val peers = SptvController.store(c).peers()
            var msg = "No paired device found on this Wi-Fi."
            try {
                SptvSyncNet.ensureServer(c)
                val seen = SptvSyncNet.discover(c, 3000)
                for (f in seen) {
                    val p = peers.firstOrNull { it.id == f.id } ?: continue
                    msg = SptvSyncNet.sync(c, p, f.host, f.port).message
                }
            } catch (e: Exception) { msg = "Could not sync." }
            ui(a) { dlg.dismiss(); if (!cancelled) { toast(a, msg); done() } }
        }.start()
    }
}
