package com.servermanagerportal.mediaplayer.sptv

import com.servermanagerportal.mediaplayer.data.KeyValueWriter
import org.json.JSONArray
import org.json.JSONObject

/** Saves channels and their guides as JSON. Plain org.json, so it is unit-tested without Android. */
object SptvJson {
    const val VERSION = 1

    fun channel(c: Channel): JSONObject = JSONObject().put("v", VERSION).put("id", c.id).put("name", c.name).put("number", c.number)
        .put("pick", c.pick.name).put("fillers", c.fillers).put("breakMin", c.breakMinMs).put("breakMax", c.breakMaxMs).put("seed", c.seed)
        .put("tracks", JSONArray(c.tracks.map { t ->
            JSONObject().put("id", t.id).put("order", t.order.name).put("weight", t.weight).put("atEnd", t.atEnd.name)
                .put("src", t.source?.let { JSONObject().put("kind", it.kind.name).put("srv", it.serverId).put("key", it.key).put("title", it.title).put("q", it.query) } ?: JSONObject.NULL)
        }))

    fun channel(o: JSONObject) = Channel(
        id = o.getString("id"), name = o.optString("name"), number = o.optInt("number"),
        tracks = arr(o.optJSONArray("tracks")).map {
            Track(it.getString("id"), enumOf(it.optString("order"), Order.SEQ_RANDOM_START), it.optInt("weight", 1), enumOf(it.optString("atEnd"), AtEnd.WRAP),
                it.optJSONObject("src")?.let { r -> SourceRef(enumOf(r.optString("kind"), SourceKind.SHOW), r.optString("srv"), r.optString("key"), r.optString("title"), r.optString("q")) })
        },
        pick = enumOf(o.optString("pick"), PickMode.ROTATION), fillers = o.optBoolean("fillers", true),
        breakMinMs = o.optLong("breakMin", 150_000), breakMaxMs = o.optLong("breakMax", 300_000), seed = o.optLong("seed"),
    )

    fun state(s: ChannelState): JSONObject = JSONObject().put("v", VERSION).put("rng", s.rng).put("end", s.endMs)
        .put("last", s.lastTrack ?: JSONObject.NULL).put("rot", JSONArray(s.rotationBag)).put("recent", JSONArray(s.recentFillers))
        .put("cursors", JSONObject().also { m -> s.cursors.forEach { (k, c) ->
            m.put(k, JSONObject().put("key", c.lastKey ?: JSONObject.NULL).put("i", c.index).put("bag", JSONArray(c.bag)).put("ended", c.ended))
        } })
        .put("p", JSONArray(s.programmes.map { p ->
            JSONObject().put("c", p.channelId).put("s", p.startMs).put("e", p.endMs).put("k", p.kind.name).put("key", p.key).put("srv", p.serverId)
                .put("t", p.trackId).put("title", p.title).put("show", p.showTitle).put("se", p.season).put("ep", p.episode).put("th", p.thumb).put("ar", p.art)
        }))

    fun state(o: JSONObject): ChannelState {
        val cur = HashMap<String, Cursor>()
        o.optJSONObject("cursors")?.let { m -> m.keys().forEach { k ->
            val c = m.getJSONObject(k)
            cur[k] = Cursor(if (c.isNull("key")) null else c.getString("key"), c.optInt("i", -1), strings(c.optJSONArray("bag")), c.optBoolean("ended"))
        } }
        return ChannelState(
            rng = o.optLong("rng"), endMs = o.optLong("end"), cursors = cur, rotationBag = strings(o.optJSONArray("rot")),
            lastTrack = if (o.isNull("last")) null else o.optString("last"), recentFillers = strings(o.optJSONArray("recent")),
            programmes = arr(o.optJSONArray("p")).map {
                Programme(it.optString("c"), it.optLong("s"), it.optLong("e"), enumOf(it.optString("k"), Kind.PROGRAMME), it.optString("key"), it.optString("srv"),
                    it.optString("t"), it.optString("title"), it.optString("show"), it.optInt("se"), it.optInt("ep"), it.optString("th"), it.optString("ar"))
            },
        )
    }

    fun item(i: Item): JSONObject = JSONObject().put("k", i.key).put("s", i.serverId).put("t", i.title).put("sh", i.showTitle).put("se", i.season).put("ep", i.episode)
        .put("d", i.durationMs).put("a", i.addedAtMs).put("w", i.watched).put("th", i.thumb).put("ar", i.art)

    fun item(o: JSONObject) = Item(o.getString("k"), o.optString("s"), o.optString("t"), o.optString("sh"), o.optInt("se"), o.optInt("ep"), o.optLong("d"), o.optLong("a"), o.optBoolean("w"), o.optString("th"), o.optString("ar"))

    private fun arr(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
    private inline fun <reified E : Enum<E>> enumOf(name: String, fallback: E): E = enumValues<E>().firstOrNull { it.name == name } ?: fallback
}

/**
 * Where channels live: one entry per profile ([scope], the profile's data prefix) in the app's key-value store.
 * A channel and its guide are saved apart, so a top-up rewrites only the guide.
 */
class SptvStore(private val kv: KeyValueWriter, private val scope: String) {
    private val listKey = "smp.native.sptv.v1:$scope:channels"
    private fun stateKey(id: String) = "smp.native.sptv.v1:$scope:state:$id"

    fun channels(): List<Channel> = try {
        val a = JSONArray(kv.get(listKey) ?: "[]")
        (0 until a.length()).mapNotNull { try { SptvJson.channel(a.getJSONObject(it)) } catch (_: Exception) { null } }
    } catch (_: Exception) { emptyList() }

    /** Adds or replaces (by id) a channel. */
    fun save(channel: Channel) {
        val all = channels().filter { it.id != channel.id } + channel
        kv.put(listKey, JSONArray(all.map { SptvJson.channel(it) }).toString())
    }

    fun delete(id: String) {
        kv.put(listKey, JSONArray(channels().filter { it.id != id }.map { SptvJson.channel(it) }).toString())
        kv.remove(stateKey(id))
    }

    fun state(channel: Channel): ChannelState = try {
        kv.get(stateKey(channel.id))?.let { SptvJson.state(JSONObject(it)) } ?: ChannelState.fresh(channel)
    } catch (_: Exception) { ChannelState.fresh(channel) }

    fun saveState(channel: Channel, state: ChannelState) = kv.put(stateKey(channel.id), SptvJson.state(state).toString())

    /** "Reset where I am": forgets the guide and every show's place, so the channel starts again from its first titles. */
    fun reset(channel: Channel) = kv.remove(stateKey(channel.id))
}
