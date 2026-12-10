package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * JavaScript coercion rules, so the Kotlin ports of plexDirect.ts behave the same on loose Plex JSON.
 * A missing key is Kotlin null; a JSON null is [JSONObject.NULL].
 */
object Js {
    fun isNullish(v: Any?) = v == null || v == JSONObject.NULL

    fun truthy(v: Any?): Boolean = when (v) {
        null, JSONObject.NULL -> false
        is Boolean -> v
        is Number -> v.toDouble() != 0.0 && !v.toDouble().isNaN()
        is String -> v.isNotEmpty()
        else -> true
    }

    /** `String(x)` for scalars (null / undefined become "null" / "undefined" in JS; callers use [str] for `String(x || '')`). */
    fun str(v: Any?): String = if (truthy(v)) text(v) else ""

    /** `String(x ?? '')`. */
    fun strNullish(v: Any?): String = if (isNullish(v)) "" else text(v)

    private fun text(v: Any?): String = when (v) {
        is Double -> numberText(v)
        is Float -> numberText(v.toDouble())
        is Number -> v.toString()
        else -> v.toString()
    }

    private fun numberText(d: Double): String =
        if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString()

    /** `Number(x)`: missing is NaN, null / "" / false are 0, numeric strings parse, anything else NaN. */
    fun number(v: Any?): Double = when (v) {
        null -> Double.NaN
        JSONObject.NULL -> 0.0
        is Boolean -> if (v) 1.0 else 0.0
        is Number -> v.toDouble()
        is String -> {
            val t = v.trim()
            if (t.isEmpty()) 0.0 else t.toDoubleOrNull() ?: Double.NaN
        }
        else -> Double.NaN
    }

    /** `Math.round`: halves go up. */
    fun round(x: Double): Double = Math.floor(x + 0.5)

    /** `asList` for objects: a single object or an array of them. */
    fun list(v: Any?): List<JSONObject> = when (v) {
        is JSONArray -> (0 until v.length()).mapNotNull { v.optJSONObject(it) }
        is JSONObject -> if (v == JSONObject.NULL) emptyList() else listOf(v)
        else -> emptyList()
    }

    /** A number as JSON would carry it: whole numbers stay integers, NaN / Infinity become null. */
    fun json(d: Double): Any = when {
        d.isNaN() || d.isInfinite() -> JSONObject.NULL
        d == Math.rint(d) && Math.abs(d) < 1e15 -> d.toLong()
        else -> d
    }

    /** First truthy value (JS `a || b || c`), or null. */
    fun first(vararg v: Any?): Any? = v.firstOrNull { truthy(it) }

    /** First value that is not null / undefined (JS `a ?? b ?? c`), or null. */
    fun firstNonNullish(vararg v: Any?): Any? = v.firstOrNull { !isNullish(it) }

    /** `x || null`. */
    fun orNull(v: Any?): Any = if (truthy(v)) v!! else JSONObject.NULL

    /** `x ? Number(x) : null`. */
    fun numIfTruthy(v: Any?): Any = if (truthy(v)) json(number(v)) else JSONObject.NULL

    /** `x != null ? Number(x) : null`. */
    fun numIfPresent(v: Any?): Any = if (!isNullish(v)) json(number(v)) else JSONObject.NULL

    /** `Number(x) || 0`. */
    fun numOr0(v: Any?): Double = number(v).let { if (it.isNaN()) 0.0 else it }
}
