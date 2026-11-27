package com.ribin.lumentv

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

object WeatherClient {
    private val http = Http.client

    // Location auto-detected via IP. Only SUCCESSFUL lookups are cached (in memory and
    // persisted), so a failure at boot (no network yet) retries next time instead of
    // pinning the Berlin fallback for the whole process lifetime (C2).
    @Volatile private var cachedGeo: Pair<Double, Double>? = null
    private val FALLBACK = 52.52 to 13.405 // Berlin

    private suspend fun geo(context: Context): Pair<Double, Double> {
        cachedGeo?.let { return it }
        val fresh = runCatching {
            val req = Request.Builder().url("https://ipapi.co/json/").header("User-Agent", "LumenTV/0.1").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val o = JSONObject(resp.limitedBody())
                o.getDouble("latitude") to o.getDouble("longitude")
            }
        }.getOrNull()
        if (fresh != null) {
            cachedGeo = fresh
            runCatching { UiPrefs.setLastGeo(context, fresh) }
            return fresh
        }
        return runCatching { UiPrefs.lastGeo(context) }.getOrNull() ?: FALLBACK
    }

    suspend fun fetch(context: Context, fahrenheit: Boolean = false): WeatherState = withContext(Dispatchers.IO) {
        runCatching {
            val (lat, lon) = geo(context)
            val unitParam = if (fahrenheit) "&temperature_unit=fahrenheit" else ""
            val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,weather_code,is_day$unitParam"
            val req = Request.Builder().url(url).header("User-Agent", "LumenTV/0.1").build()
            http.newCall(req).execute().use { resp ->
                val cur = JSONObject(resp.limitedBody()).getJSONObject("current")
                val temp = cur.getDouble("temperature_2m").toInt()
                val code = cur.getInt("weather_code")
                val isDay = cur.optInt("is_day", 1) == 1
                WeatherState(codeToWeather(code), temp, isDay, if (fahrenheit) "F" else "C")
            }
        }.getOrDefault(WeatherState(Weather.CLEAR, null, true, if (fahrenheit) "F" else "C"))
    }

    private fun codeToWeather(code: Int): Weather = when (code) {
        0 -> Weather.CLEAR
        1, 2, 3, 45, 48 -> Weather.CLOUDS
        in 51..67, in 80..82, in 95..99 -> Weather.RAIN
        in 71..77, 85, 86 -> Weather.SNOW
        else -> Weather.CLOUDS
    }
}
