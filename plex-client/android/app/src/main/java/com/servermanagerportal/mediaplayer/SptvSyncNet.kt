package com.servermanagerportal.mediaplayer

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.sptv.SptvController
import com.servermanagerportal.mediaplayer.sptv.SptvPeer
import com.servermanagerportal.mediaplayer.sptv.SptvSnapshot
import com.servermanagerportal.mediaplayer.sptv.SptvSync
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * SPTV channels kept the same on two devices on the same Wi-Fi. Each device listens on a small port while the app is open and advertises itself on
 * the local network; no server or account is involved and nothing leaves the network. See [SptvSync] for what is compared and how messages are signed.
 */
object SptvSyncNet {
    private const val TAG = "SptvSyncNet"
    private const val SERVICE_TYPE = "_sptvsync._tcp."

    class Found(val id: String, val name: String, val host: String, val port: Int)
    class Outcome(val ok: Boolean, val message: String, val changed: Boolean = false, val peer: SptvPeer? = null)

    @Volatile private var app: Context? = null
    private var server: ServerSocket? = null
    private var registration: NsdManager.RegistrationListener? = null
    @Volatile private var code = ""
    @Volatile private var codeTries = 0
    @Volatile private var codeUntil = 0L
    private val random = SecureRandom()
    private val seen = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, String>>()
    private val busy = java.util.concurrent.atomic.AtomicInteger(0)
    private val used = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** True the first time a signed request is seen: one captured off the Wi-Fi cannot be sent again inside its minute. */
    private fun firstUse(sig: String): Boolean {
        val now = System.currentTimeMillis()
        if (used.size > 256) used.entries.removeIf { now - it.value > 120_000L }
        return used.putIfAbsent(sig.lowercase(), now) == null
    }
    private val known = object {
        private val m = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Int>>()
        private fun key(id: String) = "smp.native.sptv.v1:addr:$id"
        operator fun get(id: String): Pair<String, Int>? = m[id] ?: try {
            app?.let { AppPrefs(it).get(key(id)) }?.split(":")?.takeIf { it.size == 2 }?.let { (it[0] to it[1].toInt()).also { p -> m[id] = p } }
        } catch (_: Exception) { null }
        operator fun set(id: String, v: Pair<String, Int>) { m[id] = v; try { app?.let { AppPrefs(it).put(key(id), v.first + ":" + v.second) } } catch (_: Exception) { } }
        fun remove(id: String) { m.remove(id) }
    }

    /** Names of paired devices that pinged or synced in the last 40 seconds. */
    fun companions(now: Long = System.currentTimeMillis()): List<String> = seen.values.filter { now - it.first < 40_000 }.map { it.second.ifBlank { "Phone" } }

    @Volatile private var controlAt = 0L

    /** A paired phone sent a command in the last 20 seconds (its remote screen is open). */
    fun controlling(now: Long = System.currentTimeMillis()): Boolean = now - controlAt < 20_000

    private val reach = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** The paired TV, when this phone reached it in the last 45 seconds (by a ping or a command). */
    fun reachableTv(c: Context, now: Long = System.currentTimeMillis()): SptvPeer? = try {
        SptvController.store(c).peers().firstOrNull { it.tv && now - (reach[it.id] ?: 0L) < 45_000 }
    } catch (_: Exception) { null }

    /** The first paired TV, reachable or not. */
    fun pairedTv(c: Context): SptvPeer? = try { SptvController.store(c).peers().firstOrNull { it.tv } } catch (_: Exception) { null }

    private fun mark(peer: SptvPeer) { seen[peer.id] = System.currentTimeMillis() to peer.name }

    private fun prefs(c: Context) = AppPrefs(c.applicationContext)

    fun deviceId(c: Context): String {
        app = c.applicationContext
        val p = prefs(c); val k = "smp.native.sptv.v1:device"
        return p.get(k)?.takeIf { it.length >= 8 } ?: SptvSync.hex(ByteArray(8).also { random.nextBytes(it) }).also { p.put(k, it) }
    }

    fun isTv(c: Context): Boolean = c.packageManager.let { it.hasSystemFeature("android.software.leanback") || it.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK) }

    fun deviceName(): String = (Build.MODEL ?: "Device").take(30)

    // ---- listening ----

    /** Starts listening (once) and advertising. Returns the port. Safe to call again. */
    @Synchronized
    fun ensureServer(context: Context): Int {
        app = context.applicationContext
        server?.let { if (!it.isClosed) return it.localPort }
        val s = try { ServerSocket(47877) } catch (_: Exception) { ServerSocket(0) } // the same port each time when it is free, so a saved address keeps working
        server = s
        Thread({
            while (!s.isClosed) {
                try {
                    val client = s.accept()
                    // a few at a time: a flood of idle connections from the Wi-Fi cannot pile up threads
                    if (busy.incrementAndGet() > 12) { busy.decrementAndGet(); try { client.close() } catch (_: Exception) { }; continue }
                    Thread { try { handle(client) } finally { busy.decrementAndGet() } }.also { it.isDaemon = true }.start()
                } catch (_: Exception) { if (s.isClosed) break }
            }
        }, "sptv-sync").also { it.isDaemon = true }.start()
        advertise(context.applicationContext, s.localPort)
        return s.localPort
    }

    private fun advertise(c: Context, port: Int) {
        try {
            val nsd = c.getSystemService(Context.NSD_SERVICE) as NsdManager
            val info = NsdServiceInfo().apply {
                serviceName = "SPTV-" + deviceId(c).take(8); serviceType = SERVICE_TYPE; setPort(port)
                setAttribute("n", deviceName()); setAttribute("i", deviceId(c))
            }
            val l = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(i: NsdServiceInfo) {}
                override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) { android.util.Log.w(TAG, "advertise failed $e") }
                override fun onServiceUnregistered(i: NsdServiceInfo) {}
                override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) {}
            }
            registration = l
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (e: Exception) { android.util.Log.w(TAG, "advertise failed: ${e.message}") }
    }

    /** A new 6 digit code to show on this device for a few minutes; the other device types it to pair. */
    fun newCode(): String {
        code = "%06d".format(random.nextInt(1_000_000)); codeTries = 0; codeUntil = System.currentTimeMillis() + 10 * 60_000L
        return code
    }

    /** This device's address on the Wi-Fi, "192.168.1.20:41234", for typing on the other device when discovery cannot see it. */
    fun address(c: Context): String {
        val port = ensureServer(c)
        val ip = try {
            NetworkInterface.getNetworkInterfaces().asSequence().flatMap { it.inetAddresses.asSequence() }
                .firstOrNull { !it.isLoopbackAddress && it is java.net.Inet4Address }?.hostAddress
        } catch (_: Exception) { null }
        return (ip ?: "?") + ":" + port
    }

    // ---- minimal HTTP ----

    private class Request(val path: String, val headers: Map<String, String>, val body: String)

    private fun read(input: InputStream): Request? {
        val head = ByteArrayOutputStream()
        var last = 0; var n = 0
        while (n < 16 * 1024) {
            val b = input.read(); if (b < 0) return null
            head.write(b); n++
            last = (last shl 8 or b) and 0xFFFFFFFF.toInt()
            if (last == 0x0D0A0D0A) break
        }
        val lines = head.toString("UTF-8").split("\r\n")
        val path = lines.firstOrNull()?.split(" ")?.getOrNull(1) ?: return null
        val headers = lines.drop(1).filter { ':' in it }.associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        if (len > 4_000_000) return null
        val body = ByteArray(len); var got = 0
        while (got < len) { val r = input.read(body, got, len - got); if (r < 0) return null; got += r }
        return Request(path, headers, String(body, Charsets.UTF_8))
    }

    private fun respond(client: Socket, status: Int, body: String, sig: String = "") {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $status X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\n" + (if (sig.isNotEmpty()) "X-Sptv-Sig: $sig\r\n" else "") + "Connection: close\r\n\r\n"
        client.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
    }

    private fun handle(client: Socket) {
        client.use {
            try {
                client.soTimeout = 8000
                val req = read(client.getInputStream()) ?: return
                val c = app ?: return
                when (req.path) {
                    "/pair" -> handlePair(c, client, req)
                    "/sync" -> handleSync(c, client, req)
                    "/ping" -> handlePing(c, client, req)
                    "/cmd" -> handleCmd(c, client, req)
                    else -> respond(client, 404, "{}")
                }
            } catch (e: Exception) { android.util.Log.w(TAG, "request failed: ${e.message}") }
        }
    }

    private fun scopeOf() = com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix()

    private fun handlePair(c: Context, client: Socket, req: Request) {
        val o = JSONObject(req.body)
        val ok = code.isNotEmpty() && System.currentTimeMillis() < codeUntil && codeTries < 5
        codeTries++
        if (!ok || SptvSync.proof(code, o.optString("nonce"), o.optString("id")) != o.optString("proof")) { respond(client, 403, JSONObject().put("error", "code").toString()); return }
        if (o.optString("scope") != scopeOf()) { respond(client, 409, JSONObject().put("error", "profile").toString()); return }
        val secret = ByteArray(32).also { random.nextBytes(it) }
        val nonce = o.optString("nonce")
        SptvController.store(c).savePeer(SptvPeer(o.optString("id"), o.optString("name"), SptvSync.hex(secret), o.optBoolean("tv", false)))
        val usedCode = code
        code = "" // one pairing per code
        respond(client, 200, JSONObject().put("id", deviceId(c)).put("name", deviceName()).put("tv", isTv(c)).put("key", SptvSync.hex(SptvSync.mask(secret, usedCode, nonce))).toString())
    }

    private fun handlePing(c: Context, client: Socket, req: Request) {
        val peer = SptvController.store(c).peers().firstOrNull { it.id == req.headers["x-sptv-peer"].orEmpty() }
        val ts = try { JSONObject(req.body).optLong("ts") } catch (_: Exception) { 0L }
        if (peer == null || !SptvSync.verify(peer.key, req.body, req.headers["x-sptv-sig"].orEmpty()) || Math.abs(System.currentTimeMillis() - ts) > 60_000 || !firstUse(req.headers["x-sptv-sig"].orEmpty())) { respond(client, 403, "{}"); return }
        mark(peer); respond(client, 200, "{}")
    }

    private fun handleCmd(c: Context, client: Socket, req: Request) {
        val peer = SptvController.store(c).peers().firstOrNull { it.id == req.headers["x-sptv-peer"].orEmpty() }
        val o = try { JSONObject(req.body) } catch (_: Exception) { null }
        if (peer == null || o == null || !SptvSync.verify(peer.key, req.body, req.headers["x-sptv-sig"].orEmpty()) || Math.abs(System.currentTimeMillis() - o.optLong("ts")) > 60_000 || !firstUse(req.headers["x-sptv-sig"].orEmpty())) { respond(client, 403, "{}"); return }
        mark(peer); controlAt = System.currentTimeMillis()
        val out = try { TvRemote.handle(c, o, peer) } catch (e: Exception) { JSONObject().put("ok", false).put("error", e.message ?: "failed") }
        respond(client, 200, out.toString())
    }

    /** Sends a command to a paired TV and returns its reply (state and, for some commands, a list), or null when it could not be reached. */
    fun command(c: Context, peer: SptvPeer, cmd: String, args: JSONObject = JSONObject()): JSONObject? {
        fun once(): JSONObject? {
            val addr = known[peer.id] ?: return null
            return try {
                val body = JSONObject(args.toString()).put("cmd", cmd).put("ts", System.currentTimeMillis()).toString()
                val (st, text, _) = post(addr.first, addr.second, "/cmd", mapOf("X-Sptv-Peer" to deviceId(c), "X-Sptv-Sig" to SptvSync.sign(peer.key, body)), body)
                if (st == 200) JSONObject(text).also { reach[peer.id] = System.currentTimeMillis() } else null
            } catch (_: Exception) { known.remove(peer.id); null }
        }
        return once() ?: run { rememberFromDiscovery(c, peer); once() }
    }

    /** A light "still here" to a paired device, at the address last used or found. False when it could not be reached. */
    fun ping(c: Context, peer: SptvPeer): Boolean {
        val addr = known[peer.id] ?: return false
        return try {
            val body = JSONObject().put("ts", System.currentTimeMillis()).toString()
            (post(addr.first, addr.second, "/ping", mapOf("X-Sptv-Peer" to deviceId(c), "X-Sptv-Sig" to SptvSync.sign(peer.key, body)), body).first == 200).also { if (it) reach[peer.id] = System.currentTimeMillis() }
        } catch (_: Exception) { known.remove(peer.id); false }
    }

    /** Looks for [peer] on the Wi-Fi and remembers where it is. */
    fun rememberFromDiscovery(c: Context, peer: SptvPeer) {
        try { discover(c, 2500).firstOrNull { it.id == peer.id }?.let { known[peer.id] = it.host to it.port } } catch (_: Exception) { }
    }

    private fun handleSync(c: Context, client: Socket, req: Request) {
        val peerId = req.headers["x-sptv-peer"].orEmpty()
        val store = SptvController.store(c)
        val peer = store.peers().firstOrNull { it.id == peerId }
        if (peer == null || !SptvSync.verify(peer.key, req.body, req.headers["x-sptv-sig"].orEmpty())) { respond(client, 403, JSONObject().put("error", "pairing").toString()); return }
        if (JSONObject(req.body).optString("scope") != scopeOf()) { respond(client, 409, JSONObject().put("error", "profile").toString()); return }
        mark(peer)
        val theirs = SptvSync.decode(req.body)
        val plan = SptvController.syncMerge(c, theirs)
        val out = SptvSync.encodePlan(plan, scopeOf(), deviceId(c))
        respond(client, 200, out, SptvSync.sign(peer.key, out))
    }

    // ---- talking to another device ----

    private fun post(host: String, port: Int, path: String, headers: Map<String, String>, body: String): Triple<Int, String, Map<String, String>> {
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), 4000); s.soTimeout = 15000
            val bytes = body.toByteArray(Charsets.UTF_8)
            val head = "POST $path HTTP/1.1\r\nHost: $host\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\n" + headers.entries.joinToString("") { "${it.key}: ${it.value}\r\n" } + "Connection: close\r\n\r\n"
            s.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
            val input = s.getInputStream()
            val first = ByteArrayOutputStream(); var last = 0
            while (true) { val b = input.read(); if (b < 0) break; first.write(b); last = (last shl 8 or b) and 0xFFFFFFFF.toInt(); if (last == 0x0D0A0D0A) break }
            val lines = first.toString("UTF-8").split("\r\n")
            val status = lines.first().split(" ").getOrNull(1)?.toIntOrNull() ?: 0
            val hs = lines.drop(1).filter { ':' in it }.associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
            val len = hs["content-length"]?.toIntOrNull() ?: 0
            val buf = ByteArray(len); var got = 0
            while (got < len) { val r = input.read(buf, got, len - got); if (r < 0) break; got += r }
            return Triple(status, String(buf, 0, got, Charsets.UTF_8), hs)
        }
    }

    /** Pairs with the device at [host]:[port] using the code shown on it. */
    fun pair(c: Context, host: String, port: Int, typedCode: String): Outcome = try {
        val nonce = SptvSync.hex(ByteArray(8).also { random.nextBytes(it) })
        val id = deviceId(c)
        val body = JSONObject().put("id", id).put("name", deviceName()).put("tv", isTv(c)).put("nonce", nonce).put("scope", scopeOf()).put("proof", SptvSync.proof(typedCode.trim(), nonce, id)).toString()
        val (status, text, _) = post(host, port, "/pair", emptyMap(), body)
        when (status) {
            200 -> {
                val o = JSONObject(text)
                val secret = SptvSync.mask(SptvSync.unhex(o.getString("key")), typedCode.trim(), nonce)
                val peer = SptvPeer(o.getString("id"), o.optString("name"), SptvSync.hex(secret), o.optBoolean("tv", false))
                SptvController.store(c).savePeer(peer)
                known[peer.id] = host to port
                Outcome(true, "Paired with ${o.optString("name")}.", peer = peer)
            }
            403 -> Outcome(false, "That code is not right, or it ran out. Check the other screen.")
            409 -> Outcome(false, "The other device is on a different profile.")
            else -> Outcome(false, "Could not pair.")
        }
    } catch (e: Exception) { Outcome(false, "Could not reach that device. Are both on the same Wi-Fi?") }

    /** One sync with a paired device at [host]:[port]. */
    fun sync(c: Context, peer: SptvPeer, host: String, port: Int): Outcome = try {
        val mine = SptvController.syncSnapshot(c)
        val body = SptvSync.encode(mine, scopeOf(), deviceId(c))
        val (status, text, hs) = post(host, port, "/sync", mapOf("X-Sptv-Peer" to deviceId(c), "X-Sptv-Sig" to SptvSync.sign(peer.key, body)), body)
        when {
            status == 409 -> Outcome(false, "The other device is on a different profile.")
            status != 200 -> Outcome(false, "That device does not know this one any more. Pair them again.")
            !SptvSync.verify(peer.key, text, hs["x-sptv-sig"].orEmpty()) -> Outcome(false, "The reply could not be trusted.")
            else -> {
                known[peer.id] = host to port
                val back = SptvSync.decode(text)
                val changed = SptvController.syncApply(c, back.channels, back.gone)
                Outcome(true, "In sync with ${peer.name}.", changed)
            }
        }
    } catch (e: Exception) { Outcome(false, "Could not reach ${peer.name}.") }

    // ---- finding devices ----

    /** Devices advertising on the Wi-Fi (not this one), looked for up to [ms]. */
    fun discover(c: Context, ms: Long = 3000): List<Found> {
        val nsd = c.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
        val me = deviceId(c)
        val found = java.util.concurrent.CopyOnWriteArrayList<Found>()
        val queue = java.util.concurrent.LinkedBlockingQueue<NsdServiceInfo>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) {}
            override fun onServiceFound(i: NsdServiceInfo) { queue.add(i) }
            override fun onServiceLost(i: NsdServiceInfo) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) {}
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
        }
        try { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) } catch (e: Exception) { return emptyList() }
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            val info = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
            val latch = CountDownLatch(1)
            try {
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(i: NsdServiceInfo, e: Int) { latch.countDown() }
                    override fun onServiceResolved(i: NsdServiceInfo) {
                        val id = i.attributes["i"]?.toString(Charsets.UTF_8).orEmpty()
                        val host = i.host?.hostAddress
                        if (id.isNotEmpty() && id != me && host != null && found.none { it.id == id }) found.add(Found(id, i.attributes["n"]?.toString(Charsets.UTF_8) ?: "Device", host, i.port))
                        latch.countDown()
                    }
                })
                latch.await(2, TimeUnit.SECONDS)
            } catch (_: Exception) { }
        }
        try { nsd.stopServiceDiscovery(listener) } catch (_: Exception) { }
        return found.toList()
    }


    private var lastAuto = 0L
    @Volatile private var autoRunning = false

    /** When the SPTV tab opens: listen for paired devices, and (at most once a minute) sync with any that are around. [onChanged] runs when channels arrived or went. */
    fun autoSync(c: Context, onChanged: () -> Unit) {
        try { if (SptvController.store(c).peers().isEmpty()) return } catch (_: Exception) { return }
        if (autoRunning || System.currentTimeMillis() - lastAuto < 60_000) return
        autoRunning = true; lastAuto = System.currentTimeMillis()
        Thread {
            try { if (syncAll(c)) onChanged() } catch (e: Exception) { android.util.Log.w(TAG, "auto sync failed: ${e.message}") } finally { autoRunning = false }
        }.start()
    }
    /** Syncs with every paired device that can be found. Quiet when none. Returns true when channels changed here. */
    fun syncAll(c: Context): Boolean {
        val peers = SptvController.store(c).peers()
        if (peers.isEmpty()) return false
        ensureServer(c)
        var changed = false
        for (f in discover(c, 2500)) {
            val peer = peers.firstOrNull { it.id == f.id } ?: continue
            val r = sync(c, peer, f.host, f.port)
            android.util.Log.i(TAG, "sync with ${peer.name}: ${r.message}")
            if (r.changed) changed = true
        }
        return changed
    }
}
