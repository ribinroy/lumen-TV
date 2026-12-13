package com.ribin.lumentv

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

object WeatherClient {
    private val http = Http.client

    // Location auto-detected via IP. Only SUCCESSFUL lookups are cached (in memory and
    // persisted), so a failure at boot (no network yet) retries next time instead of
    // pinning the Berlin fallback for the whole process lifetime (C2).
    // A saved location is used straight away (no ipapi.co round trip before every cold start's
    // forecast); it is refreshed at most once per [GEO_REFRESH_MS], after the forecast.
    @Volatile private var cachedGeo: Pair<Double, Double>? = null
    private val FALLBACK = 52.52 to 13.405 // Berlin
    private const val GEO_REFRESH_MS = 24 * 60 * 60 * 1000L
    private val geoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val geoRefreshing = java.util.concurrent.atomic.AtomicBoolean(false)

    private suspend fun geo(context: Context): Pair<Double, Double> {
        cachedGeo?.let { return it }
        runCatching { UiPrefs.lastGeo(context) }.getOrNull()?.let { cachedGeo = it; return it }
        return lookupGeo(context) ?: FALLBACK // first ever start: nothing saved yet
    }

    /** Ask ipapi.co; a success is cached and saved (with when). Null on failure. */
    private suspend fun lookupGeo(context: Context): Pair<Double, Double>? {
        val fresh = runCatching {
            val req = Request.Builder().url("https://ipapi.co/json/").header("User-Agent", "LumenTV/0.1").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val o = JSONObject(resp.limitedBody())
                o.getDouble("latitude") to o.getDouble("longitude")
            }
        }.getOrNull() ?: return null
        cachedGeo = fresh
        runCatching { UiPrefs.setLastGeo(context, fresh) }
        return fresh
    }

    /** In the background: refresh the IP location when the saved one is over a day old. */
    private fun refreshGeoIfDue(context: Context) {
        if (!geoRefreshing.compareAndSet(false, true)) return
        val app = context.applicationContext
        geoScope.launch {
            try {
                val at = runCatching { UiPrefs.lastGeoAt(app) }.getOrDefault(0L)
                if (System.currentTimeMillis() - at >= GEO_REFRESH_MS) lookupGeo(app)
            } finally {
                geoRefreshing.set(false)
            }
        }
    }

    /**
     * Current weather + hourly forecast, or null when the fetch failed (offline, bad reply):
     * the caller then keeps what it already shows. A success is also persisted, see [cached].
     */
    suspend fun fetch(context: Context, fahrenheit: Boolean = false): WeatherState? = withContext(Dispatchers.IO) {
        runCatching {
            val (lat, lon) = geo(context)
            val unitParam = if (fahrenheit) "&temperature_unit=fahrenheit" else ""
            val windParam = if (fahrenheit) "&wind_speed_unit=mph" else ""
            val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,apparent_temperature,weather_code,is_day" +
                "&hourly=temperature_2m,apparent_temperature,weather_code,is_day,precipitation_probability,wind_speed_10m" +
                "&forecast_days=2&timezone=auto$unitParam$windParam" // today + tomorrow: always ≥ 24 h ahead
            val req = Request.Builder().url(url).header("User-Agent", "LumenTV/0.1").build()
            http.newCall(req).execute().use { resp ->
                val root = JSONObject(resp.limitedBody())
                val cur = root.getJSONObject("current")
                val temp = Math.round(cur.getDouble("temperature_2m")).toInt()
                val code = cur.getInt("weather_code")
                val isDay = cur.optInt("is_day", 1) == 1
                val feels = cur.optDouble("apparent_temperature").takeIf { !it.isNaN() }?.let { Math.round(it).toInt() }
                val now = runCatching { java.time.LocalDateTime.parse(cur.getString("time")) }.getOrNull()
                WeatherState(
                    codeToWeather(code), temp, isDay, if (fahrenheit) "F" else "C",
                    feelsLike = feels,
                    condition = conditionText(code),
                    hours = runCatching { parseHours(root.getJSONObject("hourly"), now) }.getOrDefault(emptyList()),
                    fetchedAt = System.currentTimeMillis(),
                    // timezone=auto: the times above are local to the location, not to this device
                    utcOffsetSec = root.optInt("utc_offset_seconds", java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000),
                )
            }
        }.getOrNull()?.also { w ->
            runCatching { UiPrefs.setWeatherCache(context, toJson(w).toString()) }
            refreshGeoIfDue(context) // the next forecast uses it
        }
    }

    /** The last successful [fetch] as persisted (survives sleep / process death), or null. */
    suspend fun cached(context: Context): WeatherState? = withContext(Dispatchers.IO) {
        runCatching { UiPrefs.weatherCache(context)?.let { fromJson(JSONObject(it)) } }.getOrNull()
    }

    private fun toJson(w: WeatherState) = JSONObject().apply {
        put("at", w.fetchedAt); put("off", w.utcOffsetSec); put("unit", w.unit)
        put("w", w.weather.name); put("t", w.tempC ?: error("no data")); put("day", w.isDay)
        w.feelsLike?.let { put("feels", it) }
        put("cond", w.condition)
        put("hours", org.json.JSONArray().also { a ->
            for (h in w.hours) a.put(JSONObject().apply {
                put("time", h.time.toString()); put("t", h.temp); put("w", h.weather.name)
                put("day", h.isDay); put("cond", h.condition)
                h.feelsLike?.let { put("feels", it) }
                h.rainPct?.let { put("rain", it) }
                h.wind?.let { put("wind", it) }
            })
        })
    }

    /** Throws on anything unexpected: a cache from another version just counts as no cache. */
    private fun fromJson(o: JSONObject): WeatherState {
        fun JSONObject.intOrNull(k: String): Int? = if (isNull(k)) null else getInt(k)
        val hs = o.getJSONArray("hours")
        return WeatherState(
            Weather.valueOf(o.getString("w")), o.getInt("t"), o.getBoolean("day"), o.getString("unit"),
            feelsLike = o.intOrNull("feels"),
            condition = o.getString("cond"),
            hours = (0 until hs.length()).map { i ->
                val h = hs.getJSONObject(i)
                HourForecast(
                    time = java.time.LocalDateTime.parse(h.getString("time")),
                    temp = h.getInt("t"),
                    feelsLike = h.intOrNull("feels"),
                    weather = Weather.valueOf(h.getString("w")),
                    isDay = h.getBoolean("day"),
                    condition = h.getString("cond"),
                    rainPct = h.intOrNull("rain"),
                    wind = h.intOrNull("wind"),
                )
            },
            fetchedAt = o.getLong("at"),
            utcOffsetSec = o.getInt("off"),
        )
    }

    /** Hourly arrays -> forecasts, starting at the hour that contains [now]. */
    private fun parseHours(h: JSONObject, now: java.time.LocalDateTime?): List<HourForecast> {
        val times = h.getJSONArray("time")
        val temp = h.getJSONArray("temperature_2m")
        val feels = h.optJSONArray("apparent_temperature")
        val codes = h.getJSONArray("weather_code")
        val day = h.optJSONArray("is_day")
        val rain = h.optJSONArray("precipitation_probability")
        val wind = h.optJSONArray("wind_speed_10m")
        val from = now?.withMinute(0)?.withSecond(0)?.withNano(0)
        fun num(a: org.json.JSONArray?, i: Int): Int? =
            a?.optDouble(i)?.takeIf { !it.isNaN() }?.let { Math.round(it).toInt() }
        // "Now" + the next 24 hours (the strip doesn't need more; less to parse and lay out)
        return (0 until times.length()).asSequence().mapNotNull { i ->
            val t = java.time.LocalDateTime.parse(times.getString(i))
            if (from != null && t.isBefore(from)) return@mapNotNull null
            val c = codes.optInt(i, 0)
            HourForecast(
                time = t,
                temp = num(temp, i) ?: return@mapNotNull null,
                feelsLike = num(feels, i),
                weather = codeToWeather(c),
                isDay = (day?.optInt(i, 1) ?: 1) == 1,
                condition = conditionText(c),
                rainPct = num(rain, i),
                wind = num(wind, i),
            )
        }.take(HOURS_AHEAD + 1).toList()
    }

    private const val HOURS_AHEAD = 24

    /** WMO weather code -> short text. */
    private fun conditionText(code: Int): String = when (code) {
        0 -> "Clear"
        1 -> "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        51, 53, 55, 56, 57 -> "Drizzle"
        61, 80 -> "Light rain"
        63, 81 -> "Rain"
        65, 82 -> "Heavy rain"
        66, 67 -> "Freezing rain"
        71, 85 -> "Light snow"
        73 -> "Snow"
        75, 86 -> "Heavy snow"
        77 -> "Snow grains"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm, hail"
        else -> "Cloudy"
    }

    private fun codeToWeather(code: Int): Weather = when (code) {
        0 -> Weather.CLEAR
        1, 2, 3, 45, 48 -> Weather.CLOUDS
        in 51..67, in 80..82, in 95..99 -> Weather.RAIN
        in 71..77, 85, 86 -> Weather.SNOW
        else -> Weather.CLOUDS
    }
}
