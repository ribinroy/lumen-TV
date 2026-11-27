package com.ribin.lumentv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object WeatherClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    // Location auto-detected via IP (cached for the process), fallback Berlin.
    @Volatile private var cachedGeo: Pair<Double, Double>? = null

    private fun geo(): Pair<Double, Double> {
        cachedGeo?.let { return it }
        val g = runCatching {
            val req = Request.Builder().url("https://ipapi.co/json/").header("User-Agent", "LumenTV/0.1").build()
            http.newCall(req).execute().use { resp ->
                val o = JSONObject(resp.body?.string().orEmpty())
                o.getDouble("latitude") to o.getDouble("longitude")
            }
        }.getOrDefault(52.52 to 13.405)
        cachedGeo = g
        return g
    }

    suspend fun fetch(fahrenheit: Boolean = false): WeatherState = withContext(Dispatchers.IO) {
        runCatching {
            val (lat, lon) = geo()
            val unitParam = if (fahrenheit) "&temperature_unit=fahrenheit" else ""
            val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,weather_code,is_day$unitParam"
            val req = Request.Builder().url(url).header("User-Agent", "LumenTV/0.1").build()
            http.newCall(req).execute().use { resp ->
                val cur = JSONObject(resp.body?.string().orEmpty()).getJSONObject("current")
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
