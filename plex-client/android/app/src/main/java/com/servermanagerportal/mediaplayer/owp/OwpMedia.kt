package com.servermanagerportal.mediaplayer.owp

import org.json.JSONObject

/** Media descriptors (a port of `media.js`, SDK.md 9.7). Descriptors are `JSONObject`s. */
object OwpMedia {
    /** The longest media: 7 days. */
    const val MAX_DURATION_MS = 604_800_000L
    private const val MAX_MEDIA_BYTES = 4096
    private const val MAX_EXT_BYTES = 1024
    private val EXT_KEY = Regex("^[a-z0-9-]+(\\.[a-z0-9-]+)+$")
    private val OSHASH = Regex("^[0-9a-f]{16}$")

    private fun obj(v: Any?) = v as? JSONObject
    private fun get(o: JSONObject, k: String): Any? = if (o.has(k)) o.get(k) else null

    private fun checkIds(ids: Any?, present: Boolean, where: String): String? {
        if (!present) return null
        val o = obj(ids) ?: return "$where must be an object"
        for (ns in o.keys()) {
            val id = o.get(ns)
            if (id !is String || id.isEmpty()) return "$where.$ns must be a non-empty string"
            if (!OwpText.wellFormedUtf16(ns) || !OwpText.wellFormedUtf16(id)) return "$where must not hold unpaired surrogates"
        }
        return null
    }

    private fun checkLabel(v: Any?, where: String): String? {
        if (v !is String || v.isEmpty()) return "$where must be a non-empty string"
        if (!OwpText.wellFormedUtf16(v)) return "$where must not hold unpaired surrogates"
        return if (OwpText.hasForbidden(v)) "$where must not hold control or bidi control characters" else null
    }

    /** The shape and value rules of SDK.md 9.7, on send and receipt alike. */
    fun checkShape(v: Any?): String? {
        val m = obj(v) ?: return "a descriptor is an object"
        val kind = get(m, "kind")
        if (kind != "movie" && kind != "episode" && kind != "video") return "kind must be movie, episode or video"
        checkLabel(get(m, "title"), "title")?.let { return it }
        if (m.has("year") && !OwpJson.isInt(get(m, "year"))) return "year must be an integer"
        checkIds(get(m, "ids"), m.has("ids"), "ids")?.let { return it }
        if (m.has("series")) {
            val series = obj(get(m, "series")) ?: return "series must be an object"
            checkLabel(get(series, "title"), "series.title")?.let { return it }
            if (series.has("year") && !OwpJson.isInt(get(series, "year"))) return "series.year must be an integer"
            checkIds(get(series, "ids"), series.has("ids"), "series.ids")?.let { return it }
        } else if (kind == "episode") return "an episode needs series"
        if (m.has("season") && !(OwpJson.isInt(get(m, "season")) && OwpJson.long(get(m, "season")) >= 0)) return "season must be an integer ≥ 0"
        if (m.has("episode") && !(OwpJson.isInt(get(m, "episode")) && OwpJson.long(get(m, "episode")) >= 0)) return "episode must be an integer ≥ 0"
        val dur = get(m, "durationMs")
        if (!OwpJson.isInt(dur) || OwpJson.long(dur) < 1 || OwpJson.long(dur) > MAX_DURATION_MS) return "durationMs must be an integer from 1 to $MAX_DURATION_MS"
        if (m.has("file")) {
            val f = obj(get(m, "file")) ?: return "file must be an object"
            if (f.has("sizeBytes") && !(OwpJson.isInt(get(f, "sizeBytes")) && OwpJson.long(get(f, "sizeBytes")) >= 0)) return "file.sizeBytes must be an integer ≥ 0"
            if (f.has("oshash") && !(get(f, "oshash").let { it is String && OSHASH.matches(it) })) return "file.oshash must be 16 lower-case hex digits"
            if (f.has("name")) {
                checkLabel(get(f, "name"), "file.name")?.let { return it }
                val name = get(f, "name") as String
                if (name.contains('/') || name.contains('\\')) return "file.name must not hold / or \\"
                if (name == "." || name == "..") return "file.name must not be . or .."
            }
        }
        if (m.has("ext")) {
            val ext = obj(get(m, "ext")) ?: return "ext must be an object"
            for (key in ext.keys()) if (!EXT_KEY.matches(key)) return "ext member $key must be a reverse-DNS name"
            if (!OwpJson.wellFormed(ext)) return "ext must not hold unpaired surrogates"
        }
        return null
    }

    private fun copyIds(ids: JSONObject): JSONObject {
        val out = JSONObject()
        for (k in ids.keys()) (ids.get(k) as? String)?.let { out.put(k, it) }
        return out
    }

    /** Copies the known members of a descriptor that passed [checkShape]. */
    private fun copy(v: JSONObject): JSONObject {
        val m = JSONObject().put("kind", v.get("kind")).put("title", v.get("title")).put("durationMs", v.get("durationMs"))
        if (get(v, "year") is Number) m.put("year", v.get("year"))
        obj(get(v, "ids"))?.let { m.put("ids", copyIds(it)) }
        obj(get(v, "series"))?.let { s ->
            val series = JSONObject().put("title", s.get("title"))
            if (get(s, "year") is Number) series.put("year", s.get("year"))
            obj(get(s, "ids"))?.let { series.put("ids", copyIds(it)) }
            m.put("series", series)
        }
        if (get(v, "season") is Number) m.put("season", v.get("season"))
        if (get(v, "episode") is Number) m.put("episode", v.get("episode"))
        obj(get(v, "file"))?.let { f ->
            val file = JSONObject()
            if (get(f, "sizeBytes") is Number) file.put("sizeBytes", f.get("sizeBytes"))
            if (get(f, "oshash") is String) file.put("oshash", f.get("oshash"))
            if (get(f, "name") is String) file.put("name", f.get("name"))
            m.put("file", file)
        }
        obj(get(v, "ext"))?.let { m.put("ext", JSONObject(it.toString())) }
        return m
    }

    private fun utf8(s: String) = s.toByteArray(Charsets.UTF_8).size

    private fun checkSize(m: JSONObject): String? {
        if (m.has("ext") && utf8(OwpJson.stringify(m.get("ext"))) > MAX_EXT_BYTES) return "ext must be at most $MAX_EXT_BYTES bytes"
        if (utf8(OwpJson.stringify(m)) > MAX_MEDIA_BYTES) return "a descriptor must be at most $MAX_MEDIA_BYTES bytes"
        return null
    }

    /** The first send rule a descriptor breaks, or null when it passes them all (SDK.md 9.7). */
    fun check(media: Any?): String? {
        checkShape(media)?.let { return it }
        return checkSize(copy(media as JSONObject))
    }

    /** The send checks on a descriptor for `setMedia` and its copy. Throws `invalid_message`. */
    fun sendable(value: Any?): JSONObject {
        check(value)?.let { throw PartyException("invalid_message", "media: $it") }
        return copy(value as JSONObject)
    }

    /** The receive check on a descriptor from the relay, and its copy; null when it fails (sizes are skipped). */
    fun received(value: Any?): JSONObject? = if (checkShape(value) != null) null else copy(value as JSONObject)

    /** Whether two descriptors are the same JSON value (member order does not matter). */
    fun equal(a: Any?, b: Any?) = OwpJson.stringify(a, true) == OwpJson.stringify(b, true)
}
