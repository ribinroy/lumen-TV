package com.ribin.lumentv

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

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

    suspend fun read(context: Context): LumenConfig {
        val prefs = context.dataStore.data.first()
        val jfStored = prefs[JELLYFIN_TOKEN].orEmpty()
        val plexStored = prefs[PLEX_TOKEN].orEmpty()
        val config = withContext(Dispatchers.IO) {
            LumenConfig(
                jellyfinUrl = prefs[JELLYFIN_URL].orEmpty(),
                jellyfinUser = prefs[JELLYFIN_USER].orEmpty(),
                jellyfinToken = SecretBox.decrypt(jfStored),
                jellyfinUserId = prefs[JELLYFIN_USER_ID].orEmpty(),
                plexUrl = prefs[PLEX_URL].orEmpty(),
                plexToken = SecretBox.decrypt(plexStored),
            )
        }
        // One-time migration: tokens saved by older builds are plaintext — re-save them
        // encrypted. Values are unchanged, so the existing Plex/Jellyfin setup keeps working.
        val migrateJf = jfStored.isNotEmpty() && !SecretBox.isEncrypted(jfStored)
        val migratePlex = plexStored.isNotEmpty() && !SecretBox.isEncrypted(plexStored)
        if (migrateJf || migratePlex) runCatching {
            val jfEnc = if (migrateJf) withContext(Dispatchers.IO) { SecretBox.encrypt(jfStored) } else null
            val plexEnc = if (migratePlex) withContext(Dispatchers.IO) { SecretBox.encrypt(plexStored) } else null
            context.dataStore.edit { p ->
                // only replace if still the same plaintext (no concurrent save in between)
                if (jfEnc != null && p[JELLYFIN_TOKEN] == jfStored) p[JELLYFIN_TOKEN] = jfEnc
                if (plexEnc != null && p[PLEX_TOKEN] == plexStored) p[PLEX_TOKEN] = plexEnc
            }
        }.onFailure { android.util.Log.w("SettingsStore", "token migration failed (kept plaintext)", it) }
        return config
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
            prefs[JELLYFIN_TOKEN] = SecretBox.encrypt(token)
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
            prefs[PLEX_TOKEN] = SecretBox.encrypt(token.trim())
        }
    }
}
