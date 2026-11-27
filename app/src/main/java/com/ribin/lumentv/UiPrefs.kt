package com.ribin.lumentv

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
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
    /** Last-chosen device sleep timeout in ms (Int.MAX_VALUE = Never); -1 = never set. */
    val sleepTimeoutMs: Int = -1,
)

/**
 * DataStore-backed store for display preferences.
 *
 * NOTE: intentionally uses a DIFFERENT datastore name ("lumen_ui_prefs") and a
 * DIFFERENT extension property name ("uiPrefsDataStore") than SettingsStore's
 * "lumen_settings" / "dataStore", so the two can coexist in one process.
 */
object UiPrefs {
    private val Context.uiPrefsDataStore by preferencesDataStore(name = "lumen_ui_prefs")

    private val SHOW_CLOCK = booleanPreferencesKey("show_clock")
    private val SHOW_WEATHER = booleanPreferencesKey("show_weather")
    private val WEATHER_EFFECTS = booleanPreferencesKey("weather_effects")
    private val TEMP_UNIT = stringPreferencesKey("temp_unit")
    private val HIDDEN_APPS = stringSetPreferencesKey("hidden_apps")
    private val APP_ORDER = stringPreferencesKey("app_order")
    private val SLEEP_TIMEOUT_MS = intPreferencesKey("sleep_timeout_ms")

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
                sleepTimeoutMs = prefs[SLEEP_TIMEOUT_MS] ?: -1,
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

    suspend fun setSleepTimeoutMs(context: Context, value: Int) {
        context.uiPrefsDataStore.edit { it[SLEEP_TIMEOUT_MS] = value }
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
}

/** Convenience: observe [UiSettings] from within a Composable. */
@Composable
fun rememberUiSettings(): State<UiSettings> {
    val context = LocalContext.current
    return UiPrefs.uiSettingsFlow(context).collectAsState(initial = UiSettings())
}
