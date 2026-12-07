package com.servermanagerportal.mediaplayer.data

import kotlin.math.abs

/**
 * Subtitle auto-sync (port of `subtitleAutoSync.js`): correlate an SRT's cue starts with the server's speech onsets and
 * pick a delay between -5 s and +5 s, or 0 when the match is not convincing.
 */
object SubtitleAutoSync {
    private val cue = Regex("""(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->""")

    fun parseSrtCueStartsMs(srt: String): List<Long> {
        val out = ArrayList<Long>()
        for (m in cue.findAll(srt)) {
            if (out.size >= 80) break
            val h = m.groupValues[1].toLong()
            val mi = m.groupValues[2].toLong()
            val s = m.groupValues[3].toLong()
            val ms = m.groupValues[4].padEnd(3, '0').take(3).toLong()
            out.add(((h * 60 + mi) * 60 + s) * 1000 + ms)
        }
        return out
    }

    fun computeOffsetMs(cueStartsMs: List<Long>, speechOnsetsMs: List<Long>): Int {
        val cues = cueStartsMs.filter { it >= 0 }.take(50)
        val speech = speechOnsetsMs.filter { it >= 0 }.take(400)
        if (cues.size < 4 || speech.size < 4) return 0
        var best = 0
        var bestHits = -1
        var bestError = Double.POSITIVE_INFINITY
        var offset = -5000
        while (offset <= 5000) {
            var hits = 0
            var errorSum = 0.0
            for (c in cues) {
                val target = c + offset
                var nearest = Long.MAX_VALUE
                for (o in speech) { val d = abs(o - target); if (d < nearest) nearest = d }
                if (nearest <= 250) { hits += 1; errorSum += nearest }
            }
            val meanError = if (hits > 0) errorSum / hits else Double.POSITIVE_INFINITY
            if (hits > bestHits || (hits == bestHits && meanError < bestError)) { bestHits = hits; bestError = meanError; best = offset }
            offset += 100
        }
        return if (bestHits >= maxOf(3, (cues.size * 0.35).toInt())) best else 0
    }
}
