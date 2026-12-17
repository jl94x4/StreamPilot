package com.servermanagerportal.mediaplayer.data.iptv

import java.io.Reader

/**
 * A guide read from an XMLTV file (the provider's `xmltv.php`, or the playlist's url-tvg). Files can be 100 MB or more, so it is read
 * as a stream and only the programmes that end after [from] and start before [to] are kept, at most [MAX] in all.
 */
class XmltvGuide(private val byChannel: Map<String, List<EpgEntry>>) {
    companion object {
        const val MAX = 600_000

        fun parse(reader: Reader, from: Long, to: Long): XmltvGuide {
            val out = HashMap<String, MutableList<EpgEntry>>()
            var count = 0
            val buf = CharArray(64 * 1024)
            val pending = StringBuilder()
            val near = from + 38 * 3600 // beyond this only programmes that look like a game are kept, and without their text: three days of everything was too much memory for a small device
            val sporty = Regex("""(?i)\s(v|vs\.?|versus|@)\s|\blive\b|grand prix|formula""")
            while (count < MAX) {
                val n = reader.read(buf); if (n < 0) break
                pending.append(buf, 0, n)
                while (true) {
                    val s = pending.indexOf("<programme")
                    if (s < 0) { if (pending.length > 20) pending.delete(0, pending.length - 20); break }
                    val e = pending.indexOf("</programme>", s)
                    if (e < 0) { if (s > 0) pending.delete(0, s); break }
                    val block = pending.substring(s, e)
                    pending.delete(0, e + "</programme>".length)
                    val gt = block.indexOf('>'); if (gt < 0) continue
                    val attrs = block.substring(10, gt)
                    val st = time(attr(attrs, "start")); if (st == 0L || st >= to) continue
                    val en = time(attr(attrs, "stop")); if (en <= st || en <= from) continue
                    val ch = attr(attrs, "channel"); if (ch.isEmpty()) continue
                    val body = block.substring(gt + 1)
                    val title = tag(body, "title")
                    if (st >= near && !sporty.containsMatchIn(title)) continue
                    out.getOrPut(ch.lowercase()) { ArrayList() }.add(EpgEntry(title, tag(body, "desc").take(240), st, en)); count++
                }
            }
            return XmltvGuide(out.mapValues { (_, v) -> v.sortedBy { it.start } })
        }

        /** The value of name="..." in a tag's attributes (read by hand: a regex built for every programme made big files take minutes on a TV box). */
        private fun attr(attrs: String, name: String): String {
            var i = attrs.indexOf(" $name=\""); if (i < 0) { i = attrs.indexOf(" $name = \""); if (i < 0) return Regex("""\b$name\s*=\s*"([^"]*)"""").find(attrs)?.groupValues?.get(1)?.let(::unescape).orEmpty() }
            val s = attrs.indexOf('"', i) + 1; val e = attrs.indexOf('"', s); if (s <= 0 || e < 0) return ""
            val v = attrs.substring(s, e)
            return if (v.indexOf('&') >= 0) unescape(v) else v
        }

        private fun tag(body: String, name: String): String {
            val s = body.indexOf("<$name"); if (s < 0) return ""
            val gt = body.indexOf('>', s); if (gt < 0) return ""
            val e = body.indexOf("</$name>", gt); if (e < 0) return ""
            return unescape(body.substring(gt + 1, e).replace("<![CDATA[", "").replace("]]>", "")).trim()
        }

        private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

        /** `20261217180000 +0100` (the zone is optional and means UTC when missing) as epoch seconds; 0 when it is not a time. */
        fun time(t: String): Long {
            // fast path: 20261217180000 +0100 read digit by digit
            if (t.length >= 14) {
                var ok = true; for (i in 0 until 14) if (t[i] !in '0'..'9') { ok = false; break }
                if (ok) {
                    fun n(a: Int, b: Int): Int { var v = 0; for (i in a until b) v = v * 10 + (t[i] - '0'); return v }
                    var secs = daysFromCivil(n(0, 4), n(4, 6), n(6, 8)) * 86400 + n(8, 10) * 3600 + n(10, 12) * 60 + n(12, 14)
                    var i = 14; while (i < t.length && t[i] == ' ') i++
                    if (i + 5 <= t.length && (t[i] == '+' || t[i] == '-')) {
                        var zok = true; for (k in i + 1 until i + 5) if (t[k] !in '0'..'9') zok = false
                        if (zok) secs -= (if (t[i] == '-') -1 else 1) * (n(i + 1, i + 3) * 3600 + n(i + 3, i + 5) * 60)
                    }
                    return secs
                }
            }
            val m = Regex("""^(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})?\s*([+-]\d{4})?""").find(t.trim()) ?: return 0L
            val g = m.groupValues
            val days = daysFromCivil(g[1].toInt(), g[2].toInt(), g[3].toInt())
            var secs = days * 86400 + g[4].toInt() * 3600 + g[5].toInt() * 60 + (g[6].toIntOrNull() ?: 0)
            val z = g[7]; if (z.length == 5) secs -= (if (z[0] == '-') -1 else 1) * (z.substring(1, 3).toInt() * 3600 + z.substring(3, 5).toInt() * 60)
            return secs
        }

        private fun daysFromCivil(y0: Int, m: Int, d: Int): Long {
            val y = if (m <= 2) y0 - 1 else y0
            val era = (if (y >= 0) y else y - 399) / 400
            val yoe = y - era * 400
            val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + d - 1
            val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
            return era * 146097L + doe - 719468
        }
    }

    val channelCount get() = byChannel.size
    fun forChannel(epgId: String): List<EpgEntry> = if (epgId.isEmpty()) emptyList() else byChannel[epgId.lowercase()].orEmpty()
}
