package com.ribin.lumentv

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

/** Persisted LumenTV backend configuration. */
data class LumenConfig(
    val jellyfinUrl: String = "",
    val jellyfinUser: String = "",
    val jellyfinToken: String = "",
    val jellyfinUserId: String = "",
    val plexUrl: String = "",
    val plexToken: String = "",
)

fun LumenConfig.jellyfinReady(): Boolean =
    jellyfinUrl.isNotBlank() && jellyfinToken.isNotBlank() && jellyfinUserId.isNotBlank()

fun LumenConfig.plexReady(): Boolean =
    plexUrl.isNotBlank() && plexToken.isNotBlank()

/** DataStore-backed settings store for backend credentials. */
object SettingsStore {
    private val Context.dataStore by preferencesDataStore(name = "lumen_settings")

    private val JELLYFIN_URL = stringPreferencesKey("jellyfin_url")
    private val JELLYFIN_USER = stringPreferencesKey("jellyfin_user")
    private val JELLYFIN_TOKEN = stringPreferencesKey("jellyfin_token")
    private val JELLYFIN_USER_ID = stringPreferencesKey("jellyfin_user_id")
    private val PLEX_URL = stringPreferencesKey("plex_url")
    private val PLEX_TOKEN = stringPreferencesKey("plex_token")

    private fun String.trimUrl(): String = trim().trimEnd('/')

    suspend fun read(context: Context): LumenConfig {
        val prefs = context.dataStore.data.first()
        return LumenConfig(
            jellyfinUrl = prefs[JELLYFIN_URL].orEmpty(),
            jellyfinUser = prefs[JELLYFIN_USER].orEmpty(),
            jellyfinToken = prefs[JELLYFIN_TOKEN].orEmpty(),
            jellyfinUserId = prefs[JELLYFIN_USER_ID].orEmpty(),
            plexUrl = prefs[PLEX_URL].orEmpty(),
            plexToken = prefs[PLEX_TOKEN].orEmpty(),
        )
    }

    suspend fun saveJellyfin(
        context: Context,
        url: String,
        user: String,
        token: String,
        userId: String,
    ) {
        context.dataStore.edit { prefs ->
            prefs[JELLYFIN_URL] = url.trimUrl()
            prefs[JELLYFIN_USER] = user.trim()
            prefs[JELLYFIN_TOKEN] = token
            prefs[JELLYFIN_USER_ID] = userId
        }
    }

    suspend fun savePlex(
        context: Context,
        url: String,
        token: String,
    ) {
        context.dataStore.edit { prefs ->
            prefs[PLEX_URL] = url.trimUrl()
            prefs[PLEX_TOKEN] = token.trim()
        }
    }
}
