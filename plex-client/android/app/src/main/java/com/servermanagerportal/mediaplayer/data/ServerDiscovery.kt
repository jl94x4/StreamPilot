package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** What was chosen: the servers that answered and which of them are switched on (empty = all). */
class Discovery(val servers: List<PlexServer>, val enabledIds: List<String>)

/**
 * `discoverServers` of plexDirect.ts: list the account's servers from plex.tv and pick, for each, one address that
 * answers (the address that worked last time, then secure local, then secure remote, then any local, then any direct, then
 * the relay). The caller stores the result; [save] runs at the same moments the JS writes its list, and [late] when a slow
 * server turns up after the first answer.
 */
class ServerDiscovery(
    private val state: PlexState,
    private val transport: PlexTransport,
    private val probe: (uri: String, token: String, timeoutMs: Int) -> Boolean,
    private val previous: () -> Discovery = { Discovery(state.allServers(), state.enabledIds()) },
    private val save: (Discovery) -> Unit = {},
    private val late: (Discovery) -> Unit = {},
    private val pool: ExecutorService = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } },
    private val graceMs: Long = 1500,
    private val resourcesTimeoutMs: Int = 8000,
) {
    companion object {
        /** `=== true || === 1`. */
        private fun on(v: Any?) = v == true || (v is Number && v.toDouble() == 1.0)
        private fun isRelay(c: JSONObject) = on(c.opt("relay"))
        private fun isLocal(c: JSONObject) = on(c.opt("local")) && !isRelay(c)
        private fun isHttps(c: JSONObject) = Js.str(c.opt("protocol")) == "https" || Js.str(c.opt("uri")).startsWith("https")
        private fun trimUri(c: JSONObject) = Js.str(c.opt("uri")).trimEnd('/')
        private fun isOwned(r: JSONObject) = r.opt("owned") == true || Js.str(r.opt("owned")) == "1"

        fun resourceId(r: JSONObject) = Js.str(Js.first(r.opt("clientIdentifier"), r.opt("machineIdentifier"), r.opt("name"))).trim()
    }

    private fun target(c: JSONObject, id: String, name: String, token: String): PlexServer? {
        val uri = trimUri(c)
        if (uri.isEmpty()) return null
        return PlexServer(id, name, uri, token, isLocal(c))
    }

    private fun probeFull(uri: String, token: String) = probe(uri, token, 4500) || probe(uri, token, 6000)

    /** `firstOf`: probe the addresses together; the first to answer wins. */
    private fun firstOf(connections: List<JSONObject>, id: String, name: String, token: String): PlexServer? {
        val jobs = connections.mapNotNull { target(it, id, name, token) }
        if (jobs.isEmpty()) return null
        val done = ExecutorCompletionService<PlexServer?>(pool)
        jobs.forEach { s -> done.submit(Callable { if (probeFull(s.uri, token)) s else null }) }
        repeat(jobs.size) { done.take().get()?.let { return it } }
        return null
    }

    /**
     * The Plex app uses a server's home-network address whenever it answers. Sign-in keeps whichever address answered first
     * (often the public one), so this moves each saved server onto a local one that works, and off a local one that no longer
     * does. Only the address changes: the saved token (a Home profile's own) stays. True when something changed.
     */
    fun preferLocal(token: String): Boolean {
        val current = previous()
        if (current.servers.isEmpty()) return false
        val resources = resources(token)
        var changed = false
        val next = current.servers.map { server ->
            val resource = resources.firstOrNull { resourceId(it) == server.id } ?: return@map server
            val answers = probe(server.uri, server.accessToken, 2500)
            if (server.local == true && answers) return@map server
            val connections = Js.list(resource.opt("connections"))
            fun first(match: (JSONObject) -> Boolean) = firstOf(connections.filter(match), server.id, server.name, server.accessToken)
            // A saved address that no longer answers (a public one the home network cannot loop back to, a server that moved) falls back the same way a
            // local one does: another direct address, then Plex's relay. One that still answers is only ever swapped for a home-network address.
            val pick = first { isLocal(it) }
                ?: if (!answers) first { !isLocal(it) && !isRelay(it) } ?: first { isRelay(it) } else null
            if (pick == null || pick.uri == server.uri) server else { changed = true; server.copy(uri = pick.uri, local = pick.local) }
        }
        if (changed) save(Discovery(next, current.enabledIds))
        return changed
    }

    private fun resources(token: String): List<JSONObject> {
        val body = transport.get(ItemService.withPlexQuery("https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1", token, state.clientId()),
            PlexHeaders.build(state.clientId(), token), resourcesTimeoutMs)
        val data: Any? = body?.trim()?.let { t -> if (t.startsWith("[")) JSONArray(t) else if (t.startsWith("{")) JSONObject(t) else null }
        return (if (data is JSONArray) Js.list(data) else if (data is JSONObject) listOf(data) else emptyList())
            .filter { Js.str(it.opt("provides")).contains("server") && Js.str(it.opt("product")) == "Plex Media Server" }
    }

    private fun firstReachable(resource: JSONObject, token: String, knownUri: String?): PlexServer? {
        val id = resourceId(resource)
        if (id.isEmpty()) return null
        val accessToken = Js.str(resource.opt("accessToken")).ifEmpty { token }
        val name = Js.str(resource.opt("name")).ifEmpty { "Plex" }
        val connections = Js.list(resource.opt("connections"))
        val known = if (knownUri != null) connections.firstOrNull { trimUri(it) == knownUri } else null
        if (known != null && knownUri != null && probe(knownUri, accessToken, 2500)) return target(known, id, name, accessToken)
        val picked = ArrayList<JSONObject>()
        fun take(match: (JSONObject) -> Boolean) { connections.firstOrNull { match(it) && it !in picked }?.let { picked.add(it) } }
        take { isLocal(it) && isHttps(it) }
        take { !isLocal(it) && !isRelay(it) && isHttps(it) }
        firstOf(picked, id, name, accessToken)?.let { return it }
        val extra = ArrayList<JSONObject>()
        fun takeExtra(match: (JSONObject) -> Boolean) { connections.firstOrNull { match(it) && it !in picked && it !in extra }?.let { extra.add(it) } }
        takeExtra { isLocal(it) }
        takeExtra { !isRelay(it) }
        return firstOf(extra, id, name, accessToken)
    }

    /** The account's servers that answered; throws when none did. */
    fun discover(token: String): Discovery {
        val resources = resources(token)
            .sortedBy { if (isOwned(it)) 0 else 1 }
        val before = previous()
        val knownUri = { r: JSONObject -> before.servers.firstOrNull { it.id == resourceId(r) }?.uri }
        val results = arrayOfNulls<PlexServer>(resources.size)
        val jobs: List<Future<PlexServer?>> = resources.mapIndexed { i, r ->
            pool.submit(Callable { (try { firstReachable(r, token, knownUri(r)) } catch (_: Exception) { null }).also { results[i] = it } })
        }
        val ownsAny = resources.any { isOwned(it) }
        // Go on once one server answered and the rest had a short grace; an owner's server counts first when there is one.
        val firstGood = java.util.concurrent.CountDownLatch(1)
        jobs.forEachIndexed { i, job ->
            pool.submit {
                val server = try { job.get() } catch (_: Exception) { null }
                if (server != null && (!ownsAny || isOwned(resources[i]))) firstGood.countDown()
            }
        }
        val all = pool.submit(Callable { jobs.forEach { try { it.get() } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) } } })
        var settledAll = false
        while (true) {
            if (all.isDone) { settledAll = true; break }
            if (firstGood.await(20, TimeUnit.MILLISECONDS)) {
                settledAll = try { all.get(graceMs, TimeUnit.MILLISECONDS); true } catch (_: java.util.concurrent.TimeoutException) { false }
                break
            }
        }
        fun reachable() = results.toList().filterNotNull()
        val found = reachable().toMutableList()
        val ids = resources.map { resourceId(it) }
        if (!settledAll && found.isNotEmpty()) {
            pool.submit {
                try { all.get() } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
                val lateList = reachable()
                if (lateList.size <= found.size) return@submit
                // The choice as it is now, not as it was: a server the person never saw joins as enabled, one they unticked stays off.
                val current = previous()
                val seen = current.servers.map { it.id }.toSet()
                val enabled = if (current.enabledIds.isNotEmpty())
                    current.enabledIds.filter { id -> lateList.any { it.id == id } } + lateList.filter { it.id !in seen }.map { it.id }
                else emptyList()
                val d = Discovery(lateList, enabled)
                save(d)
                late(d)
            }
            val d = Discovery(found, before.enabledIds.filter { it in ids })
            save(d)
            return d
        }
        if (found.isEmpty()) {
            for (r in resources) {
                val relay = Js.list(r.opt("connections")).firstOrNull { isRelay(it) }
                val id = resourceId(r)
                val uri = relay?.let { trimUri(it) }.orEmpty()
                if (id.isEmpty() || uri.isEmpty()) continue
                val accessToken = Js.str(r.opt("accessToken")).ifEmpty { token }
                if (!probeFull(uri, accessToken)) continue
                found.add(PlexServer(id, Js.str(r.opt("name")).ifEmpty { "Plex" }, uri, accessToken, false))
            }
        }
        if (found.isEmpty()) throw PlexHttpException(0, "Signed in, but no Plex server was reachable from this device.")
        val d = Discovery(found, before.enabledIds.filter { id -> found.any { it.id == id } })
        save(d)
        return d
    }
}
