package com.ribin.lumentv

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Persisted LumenTV display / UI preferences. */
data class UiSettings(
    val showClock: Boolean = true,
    val showWeather: Boolean = true,
    val weatherEffects: Boolean = true,
    val tempUnit: String = "C", // "C" or "F"
    val hiddenApps: Set<String> = emptySet(),
    val appOrder: List<String> = emptyList(),
    /** Navigation chime on carousel / dock moves. */
    val navSound: Boolean = true,
    /** Chime loudness: "low" | "medium" | "high" (see [navSoundVolume]). */
    val navSoundLevel: String = "medium",
    /** Watch Next rows the user removed from Continue Watching (local hide; key = title + owner). */
    val hiddenWatchNext: Set<String> = emptySet(),
    /** Where Continue Watching cards open: [OPEN_IN_LUMENPLAY] (when installed) or [OPEN_IN_SERVER_APP]. */
    val openIn: String = OPEN_IN_LUMENPLAY,
    /** Lead Home with recently added titles (badged "New"). */
    val showNew: Boolean = true,
    /** Package opened once after each boot (see BootLaunch); "" = none. */
    val startupApp: String = "",
    /** Now-playing pill under the clock (needs notification access). */
    val showNowPlaying: Boolean = true,
    /** Notification bell + panel in the header (needs notification access). */
    val showNotifications: Boolean = true,
)

const val OPEN_IN_LUMENPLAY = "lumenplay"
const val OPEN_IN_SERVER_APP = "server"

/** SoundPool volume for a chime level. Medium = the original 0.55. */
fun navSoundVolume(level: String): Float = when (level) {
    "low" -> 0.3f
    "high" -> 0.85f
    else -> 0.55f
}

val NAV_SOUND_LEVELS = listOf("low", "medium", "high")

/**
 * DataStore-backed store for display preferences.
 *
 * NOTE: intentionally uses a DIFFERENT datastore name ("lumen_ui_prefs") and a
 * DIFFERENT extension property name ("uiPrefsDataStore") than SettingsStore's
 * "lumen_settings" / "dataStore", so the two can coexist in one process.
 */
object UiPrefs {
    private val Context.uiPrefsDataStore by preferencesDataStore(
        name = "lumen_ui_prefs",
        // a file that can't be parsed (e.g. zero-filled by a reboot mid-write) is replaced by empty
        // prefs instead of crashing every start; without this one bad file is a permanent crash loop
        corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler {
            android.util.Log.e("LumenTV", "lumen_ui_prefs was corrupt and has been reset", it)
            androidx.datastore.preferences.core.emptyPreferences()
        },
    )

    private val SHOW_CLOCK = booleanPreferencesKey("show_clock")
    private val SHOW_WEATHER = booleanPreferencesKey("show_weather")
    private val WEATHER_EFFECTS = booleanPreferencesKey("weather_effects")
    private val TEMP_UNIT = stringPreferencesKey("temp_unit")
    private val HIDDEN_APPS = stringSetPreferencesKey("hidden_apps")
    private val APP_ORDER = stringPreferencesKey("app_order")
    private val NAV_SOUND = booleanPreferencesKey("nav_sound")
    private val NAV_SOUND_LEVEL = stringPreferencesKey("nav_sound_level")
    private val HIDDEN_WATCH_NEXT = stringSetPreferencesKey("hidden_watch_next")
    private val LAST_UPDATE_CHECK = longPreferencesKey("last_update_check")
    private val LAST_GEO = stringPreferencesKey("last_geo")
    private val WEATHER_CACHE = stringPreferencesKey("weather_cache")
    private val OPEN_IN = stringPreferencesKey("open_in")
    private val SHOW_NEW = booleanPreferencesKey("show_new")
    private val SHOW_NOW_PLAYING = booleanPreferencesKey("show_now_playing")
    private val SHOW_NOTIFICATIONS = booleanPreferencesKey("show_notifications")
    private val STARTUP_APP = stringPreferencesKey("startup_app")
    private val LAST_BOOT_COUNT = androidx.datastore.preferences.core.intPreferencesKey("last_boot_count")

    fun uiSettingsFlow(context: Context): Flow<UiSettings> =
        context.uiPrefsDataStore.data.map { prefs ->
            UiSettings(
                showClock = prefs[SHOW_CLOCK] ?: true,
                showWeather = prefs[SHOW_WEATHER] ?: true,
                weatherEffects = prefs[WEATHER_EFFECTS] ?: true,
                tempUnit = prefs[TEMP_UNIT] ?: "C",
                hiddenApps = prefs[HIDDEN_APPS] ?: emptySet(),
                appOrder = prefs[APP_ORDER]
                    ?.split("\n")
                    ?.filter { it.isNotBlank() }
                    ?: emptyList(),
                navSound = prefs[NAV_SOUND] ?: true,
                navSoundLevel = prefs[NAV_SOUND_LEVEL] ?: "medium",
                hiddenWatchNext = prefs[HIDDEN_WATCH_NEXT] ?: emptySet(),
                openIn = prefs[OPEN_IN] ?: OPEN_IN_LUMENPLAY,
                showNew = prefs[SHOW_NEW] ?: true,
                startupApp = prefs[STARTUP_APP] ?: "",
                showNowPlaying = prefs[SHOW_NOW_PLAYING] ?: true,
                showNotifications = prefs[SHOW_NOTIFICATIONS] ?: true,
            )
        }

    suspend fun read(context: Context): UiSettings = uiSettingsFlow(context).first()

    suspend fun setShowClock(context: Context, value: Boolean) {
        context.uiPrefsDataStore.edit { it[SHOW_CLOCK] = value }
    }

    suspend fun setShowWeather(context: Context, value: Boolean) {
        context.uiPrefsDataStore.edit { it[SHOW_WEATHER] = value }
    }

    suspend fun setWeatherEffects(context: Context, value: Boolean) {
        context.uiPrefsDataStore.edit { it[WEATHER_EFFECTS] = value }
    }

    suspend fun setTempUnit(context: Context, value: String) {
        context.uiPrefsDataStore.edit { it[TEMP_UNIT] = value }
    }

    suspend fun setNavSound(context: Context, value: Boolean) {
        context.uiPrefsDataStore.edit { it[NAV_SOUND] = value }
    }

    suspend fun setShowNew(context: Context, value: Boolean) {
        context.uiPrefsDataStore.edit { it[SHOW_NEW] = value }
    }

    suspend fun setOpenIn(context: Context, value: String) {
        context.uiPrefsDataStore.edit { it[OPEN_IN] = value }
    }

    suspend fun setNavSoundLevel(context: Context, value: String) {
        context.uiPrefsDataStore.edit { it[NAV_SOUND_LEVEL] = value }
    }

    /** Last successfully detected location for weather ("lat,lon"), or null. */
    suspend fun lastGeo(context: Context): Pair<Double, Double>? =
        context.uiPrefsDataStore.data.first()[LAST_GEO]?.split(',')?.let { p ->
            val lat = p.getOrNull(0)?.toDoubleOrNull(); val lon = p.getOrNull(1)?.toDoubleOrNull()
            if (lat != null && lon != null) lat to lon else null
        }

    suspend fun setLastGeo(context: Context, geo: Pair<Double, Double>) {
        context.uiPrefsDataStore.edit { it[LAST_GEO] = "${geo.first},${geo.second}" }
    }

    /** Last successful weather result (JSON, see WeatherClient), or null. */
    suspend fun weatherCache(context: Context): String? =
        context.uiPrefsDataStore.data.first()[WEATHER_CACHE]

    suspend fun setWeatherCache(context: Context, json: String) {
        context.uiPrefsDataStore.edit { it[WEATHER_CACHE] = json }
    }

    /** When the updater last checked GitHub (epoch ms); 0 = never. */
    suspend fun lastUpdateCheck(context: Context): Long =
        context.uiPrefsDataStore.data.first()[LAST_UPDATE_CHECK] ?: 0L

    suspend fun setLastUpdateCheck(context: Context, value: Long) {
        context.uiPrefsDataStore.edit { it[LAST_UPDATE_CHECK] = value }
    }

    /** Locally hide a Watch Next row (it belongs to another app, so we can't delete it). */
    suspend fun hideWatchNext(context: Context, key: String) {
        context.uiPrefsDataStore.edit { prefs ->
            prefs[HIDDEN_WATCH_NEXT] = (prefs[HIDDEN_WATCH_NEXT] ?: emptySet()) + key
        }
    }

    suspend fun setHiddenApps(context: Context, hidden: Set<String>) {
        context.uiPrefsDataStore.edit { it[HIDDEN_APPS] = hidden }
    }

    /** Toggle membership of [pkg] in the hidden-apps set. */
    suspend fun toggleHidden(context: Context, pkg: String) {
        context.uiPrefsDataStore.edit { prefs ->
            val current = prefs[HIDDEN_APPS] ?: emptySet()
            prefs[HIDDEN_APPS] = if (pkg in current) current - pkg else current + pkg
        }
    }

    suspend fun setAppOrder(context: Context, order: List<String>) {
        context.uiPrefsDataStore.edit { prefs ->
            prefs[APP_ORDER] = order.filter { it.isNotBlank() }.joinToString("\n")
        }
    }

    /** Move [pkg] one slot earlier (up) or later (down) within the saved order. */
    suspend fun moveApp(context: Context, pkg: String, up: Boolean) {
        context.uiPrefsDataStore.edit { prefs ->
            val order = (prefs[APP_ORDER]
                ?.split("\n")
                ?.filter { it.isNotBlank() }
                ?: emptyList()).toMutableList()
            val index = order.indexOf(pkg)
            if (index < 0) return@edit
            val target = if (up) index - 1 else index + 1
            if (target < 0 || target >= order.size) return@edit
            order[index] = order[target].also { order[target] = order[index] }
            prefs[APP_ORDER] = order.joinToString("\n")
        }
    }

    suspend fun setShowNowPlaying(context: Context, value: Boolean) {
        context.uiPrefsDataStore.edit { it[SHOW_NOW_PLAYING] = value }
    }

    suspend fun setShowNotifications(context: Context, value: Boolean) {
        context.uiPrefsDataStore.edit { it[SHOW_NOTIFICATIONS] = value }
    }

    suspend fun setStartupApp(context: Context, pkg: String) {
        context.uiPrefsDataStore.edit { it[STARTUP_APP] = pkg }
    }

    /** Settings.Global.BOOT_COUNT of the boot whose startup app was already handled; -1 = none yet. */
    suspend fun lastBootCount(context: Context): Int =
        context.uiPrefsDataStore.data.first()[LAST_BOOT_COUNT] ?: -1

    suspend fun setLastBootCount(context: Context, value: Int) {
        context.uiPrefsDataStore.edit { it[LAST_BOOT_COUNT] = value }
    }
}

/** Convenience: observe [UiSettings] from within a Composable. */
@Composable
fun rememberUiSettings(): State<UiSettings> {
    val context = LocalContext.current
    // remember the Flow: building a new one each recomposition would resubscribe (C5)
    val flow = remember(context) { UiPrefs.uiSettingsFlow(context) }
    return flow.collectAsState(initial = UiSettings())
}
