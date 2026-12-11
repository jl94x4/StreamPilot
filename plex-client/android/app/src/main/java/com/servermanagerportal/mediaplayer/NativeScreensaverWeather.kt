package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * Weather for the TV screensaver (port of screensaverWeather.ts). The place comes from the internet connection (or the city typed in
 * Settings), the forecast from Open-Meteo; only a rounded coordinate pair is sent. Answers are cached so the screensaver never waits.
 */
object NativeScreensaverWeather {
    private const val WEATHER_KEY = "smp-ss-weather-native-v1"
    private const val PLACE_KEY = "smp-ss-place-native-v1"
    private const val WEATHER_TTL = 30 * 60_000L
    private const val PLACE_TTL = 24 * 3600_000L
    @Volatile private var busy = false

    private fun fetch(url: String): JSONObject? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 9000; c.readTimeout = 9000
        c.inputStream.bufferedReader().use { JSONObject(it.readText()) }
    } catch (_: Exception) { null }

    private fun kind(code: Int, day: Boolean): Pair<String, String> = when {
        code == 0 -> if (day) "clear" to "Sunny" else "clearNight" to "Clear"
        code == 1 || code == 2 -> if (day) "partly" to "Partly cloudy" else "partlyNight" to "Partly cloudy"
        code == 3 -> "cloud" to "Cloudy"
        code == 45 || code == 48 -> "fog" to "Foggy"
        code in 51..57 -> "drizzle" to "Drizzle"
        code in 61..67 || code in 80..82 -> "rain" to "Rain"
        code in 71..77 || code == 85 || code == 86 -> "snow" to "Snow"
        code >= 95 -> "storm" to "Thunderstorm"
        else -> "cloud" to "Cloudy"
    }

    private fun place(prefs: CapacitorPrefs, query: String): JSONObject? {
        val q = query.trim()
        val stored = prefs.get(PLACE_KEY)?.let { try { JSONObject(it) } catch (_: Exception) { null } }
        val cached = stored?.takeIf { it.optString("q") == q }
        if (cached != null && System.currentTimeMillis() - cached.optLong("at") < PLACE_TTL) return cached
        val out = if (q.isNotEmpty()) {
            val hit = fetch("https://geocoding-api.open-meteo.com/v1/search?name=${URLEncoder.encode(q, "UTF-8")}&count=1&language=en&format=json")?.optJSONArray("results")?.optJSONObject(0)
            if (hit == null || !hit.has("latitude")) null
            else JSONObject().put("lat", Math.round(hit.optDouble("latitude") * 100) / 100.0).put("lon", Math.round(hit.optDouble("longitude") * 100) / 100.0).put("city", hit.optString("name", q).trim())
        } else {
            val d = fetch("https://ipwho.is/?fields=success,latitude,longitude,city")
            if (d == null || !d.optBoolean("success", true) || !d.has("latitude")) null
            else JSONObject().put("lat", Math.round(d.optDouble("latitude") * 10) / 10.0).put("lon", Math.round(d.optDouble("longitude") * 10) / 10.0).put("city", d.optString("city").trim())
        }
        if (out == null) return cached
        out.put("at", System.currentTimeMillis()).put("q", q)
        prefs.put(PLACE_KEY, out.toString())
        return out
    }

    private fun cached(prefs: CapacitorPrefs, city: String): JSONObject? =
        prefs.get(WEATHER_KEY)?.let { try { JSONObject(it) } catch (_: Exception) { null } }?.takeIf { it.optString("q") == city.trim() }

    /** The cached forecast (maybe a little old) or null; refreshes in the background when older than half an hour, then calls [done] once with the new one. */
    fun current(context: Context, city: String, done: () -> Unit): JSONObject? {
        val prefs = CapacitorPrefs(context)
        val have = cached(prefs, city)
        if (have != null && System.currentTimeMillis() - have.optLong("at") < WEATHER_TTL) return have
        if (!busy) {
            busy = true
            Thread {
                try {
                    val p = place(prefs, city) ?: return@Thread
                    val data = fetch("https://api.open-meteo.com/v1/forecast?latitude=${p.optDouble("lat")}&longitude=${p.optDouble("lon")}" +
                        "&current=temperature_2m,weather_code,is_day&daily=weather_code,temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=3") ?: return@Thread
                    val cur = data.optJSONObject("current") ?: return@Thread
                    val daily = data.optJSONObject("daily") ?: return@Thread
                    val times = daily.optJSONArray("time") ?: return@Thread
                    val now = kind(cur.optInt("weather_code"), cur.optInt("is_day", 1) != 0)
                    val days = JSONArray()
                    for (i in 0 until minOf(3, times.length())) {
                        val date = try { LocalDate.parse(times.optString(i)) } catch (_: Exception) { null }
                        days.put(JSONObject().put("kind", kind(daily.optJSONArray("weather_code")?.optInt(i) ?: 3, true).first)
                            .put("hi", daily.optJSONArray("temperature_2m_max")?.optDouble(i) ?: 0.0).put("lo", daily.optJSONArray("temperature_2m_min")?.optDouble(i) ?: 0.0)
                            .put("label", if (i == 0) "Today" else date?.dayOfWeek?.getDisplayName(TextStyle.SHORT, Locale.getDefault()).orEmpty()))
                    }
                    val out = JSONObject().put("city", p.optString("city")).put("tempC", cur.optDouble("temperature_2m")).put("text", now.second)
                        .put("days", days).put("at", System.currentTimeMillis()).put("q", city.trim())
                    prefs.put(WEATHER_KEY, out.toString())
                    done()
                } catch (_: Exception) {
                } finally { busy = false }
            }.start()
        }
        return have
    }

    private fun fahrenheit(unit: String): Boolean = when (unit) {
        "f" -> true
        "c" -> false
        else -> Regex("(^|[-_])(US|LR|MM|BS|BZ|KY|PW)$", RegexOption.IGNORE_CASE).containsMatchIn(Locale.getDefault().toLanguageTag())
    }

    private fun temp(c: Double, f: Boolean) = "${Math.round(if (f) c * 9 / 5 + 32 else c)}°"

    /** The `weather` block NativeScreensaverView.addWeather draws, or null when off / nothing known yet. */
    fun payload(context: Context, s: JSONObject, clockPos: String, isClock: Boolean, done: () -> Unit): JSONObject? {
        val style = s.optString("screensaverWeather", "off")
        if (style == "off") return null
        val city = s.optString("screensaverWeatherCity", "")
        val w = current(context, city, done) ?: return null
        val pos = s.optString("screensaverWeatherPos", "bottomRight")
        val f = fahrenheit(s.optString("screensaverWeatherUnit", "auto"))
        val tempC = w.optDouble("tempC")
        val daysIn = w.optJSONArray("days") ?: JSONArray()
        val days = JSONArray()
        if (style == "forecast") for (i in 0 until daysIn.length()) {
            val d = daysIn.getJSONObject(i)
            days.put(JSONObject().put("l", d.optString("label")).put("hi", temp(if (i == 0) tempC else d.optDouble("hi"), f)).put("lo", temp(d.optDouble("lo"), f)))
        }
        val sameCorner = (pos == "bottomRight" && clockPos == "bottomRight") || (pos == "bottomLeft" && clockPos == "bottomLeft" && !isClock)
        return JSONObject().put("pos", pos).put("raised", sameCorner).put("temp", temp(tempC, f))
            .put("text", if (style == "minimal" || style == "badge") "" else w.optString("text"))
            .put("city", if (style == "glass" || style == "stacked" || style == "forecast") w.optString("city") else "")
            .put("days", days)
    }
}
