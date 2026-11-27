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

    // Default: Berlin (the stick reports this region). Later: from settings / geo-IP.
    suspend fun fetch(lat: Double = 52.52, lon: Double = 13.405): WeatherState = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,weather_code,is_day"
            val req = Request.Builder().url(url).header("User-Agent", "LumenTV/0.1").build()
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val cur = JSONObject(body).getJSONObject("current")
                val temp = cur.getDouble("temperature_2m").toInt()
                val code = cur.getInt("weather_code")
                val isDay = cur.optInt("is_day", 1) == 1
                WeatherState(codeToWeather(code), temp, isDay)
            }
        }.getOrDefault(WeatherState(Weather.CLEAR, null))
    }

    private fun codeToWeather(code: Int): Weather = when (code) {
        0 -> Weather.CLEAR
        1, 2, 3, 45, 48 -> Weather.CLOUDS
        in 51..67, in 80..82, in 95..99 -> Weather.RAIN
        in 71..77, 85, 86 -> Weather.SNOW
        else -> Weather.CLOUDS
    }
}
