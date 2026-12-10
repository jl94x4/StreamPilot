package com.servermanagerportal.mediaplayer.data

import java.text.Collator
import java.util.Locale

/**
 * `a.localeCompare(b, undefined, { sensitivity, numeric })` as Chromium runs it (ICU). On the phone this is ICU's own
 * collator, so punctuation sorts as in the page (`#` before `+` before digits); the JVM unit tests have no ICU and fall back to
 * java.text.Collator plus a digit-run split, which agrees on letters and digits.
 */
object JsCollator {
    /** [base] = `sensitivity: 'base'` (case and accents ignored); [numeric] = `numeric: true`. */
    fun comparator(base: Boolean = false, numeric: Boolean = false): Comparator<String> {
        val icu = try {
            (android.icu.text.Collator.getInstance(Locale.getDefault()) as? android.icu.text.RuleBasedCollator)?.also {
                if (base) it.strength = android.icu.text.Collator.PRIMARY
                if (numeric) it.numericCollation = true
            }
        } catch (_: Throwable) { null }
        if (icu != null) return Comparator { a, b -> icu.compare(a, b) }
        val java = Collator.getInstance(Locale.ROOT).apply { if (base) strength = Collator.PRIMARY }
        if (!numeric) return Comparator { a, b -> java.compare(a, b) }
        return Comparator { a, b -> numericCompare(a, b, java) }
    }

    private fun numericCompare(a: String, b: String, collator: Collator): Int {
        val runs = Regex("(\\d+)|(\\D+)")
        val x = runs.findAll(a).map { it.value }.toList()
        val y = runs.findAll(b).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val p = x[i]; val q = y[i]
            val c = if (p[0].isDigit() && q[0].isDigit()) p.trimStart('0').let { l -> q.trimStart('0').let { r -> if (l.length != r.length) l.length.compareTo(r.length) else l.compareTo(r) } }
            else collator.compare(p, q)
            if (c != 0) return c
        }
        return x.size.compareTo(y.size)
    }
}
