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
    /** Jellyfin DeviceId sent with the token (LumenPlay's for a linked server). */
    val jellyfinDeviceId: String = DEFAULT_JELLYFIN_DEVICE_ID,
    /** Where each server came from: "" = set up in LumenTV, "lumenplay" = easy link. */
    val plexSource: String = "",
    val jellyfinSource: String = "",
    val plexServerName: String = "",
    val jellyfinServerName: String = "",
    /** The user removed this server in LumenTV: the LumenPlay easy link must not re-import it. */
    val plexRemoved: Boolean = false,
    val jellyfinRemoved: Boolean = false,
    /** Signed in but switched off: kept, yet left out of Continue Watching. */
    val plexPaused: Boolean = false,
    val jellyfinPaused: Boolean = false,
) {
    override fun toString() =
        "LumenConfig(jellyfinUrl=$jellyfinUrl, jellyfinUser=$jellyfinUser, plexUrl=$plexUrl, " +
            "plexSource=$plexSource, jellyfinSource=$jellyfinSource, tokens=***)"
}

/** DeviceId LumenTV's own Jellyfin sign-ins use. */
internal const val DEFAULT_JELLYFIN_DEVICE_ID = "lumentv"

internal fun LumenConfig.plexState(): LocalServer = when {
    !plexReady() -> LocalServer.NONE
    plexSource == LinkContract.SOURCE_LUMENPLAY -> LocalServer.LINKED
    else -> LocalServer.OWN
}

internal fun LumenConfig.jellyfinState(): LocalServer = when {
    !jellyfinReady() -> LocalServer.NONE
    jellyfinSource == LinkContract.SOURCE_LUMENPLAY -> LocalServer.LINKED
    else -> LocalServer.OWN
}

fun LumenConfig.jellyfinReady(): Boolean =
    jellyfinUrl.isNotBlank() && jellyfinToken.isNotBlank() && jellyfinUserId.isNotBlank()

fun LumenConfig.plexReady(): Boolean =
    plexUrl.isNotBlank() && plexToken.isNotBlank()

/** Configured AND switched on: Continue Watching reads from it. */
fun LumenConfig.plexActive(): Boolean = plexReady() && !plexPaused
fun LumenConfig.jellyfinActive(): Boolean = jellyfinReady() && !jellyfinPaused

/** DataStore-backed settings store for backend credentials. */
object SettingsStore {
    private val Context.dataStore by preferencesDataStore(name = "lumen_settings")

    private val JELLYFIN_URL = stringPreferencesKey("jellyfin_url")
    private val JELLYFIN_USER = stringPreferencesKey("jellyfin_user")
    private val JELLYFIN_TOKEN = stringPreferencesKey("jellyfin_token")
    private val JELLYFIN_USER_ID = stringPreferencesKey("jellyfin_user_id")
    private val PLEX_URL = stringPreferencesKey("plex_url")
    private val PLEX_TOKEN = stringPreferencesKey("plex_token")
    private val JELLYFIN_DEVICE_ID = stringPreferencesKey("jellyfin_device_id")
    private val PLEX_SOURCE = stringPreferencesKey("plex_source")
    private val JELLYFIN_SOURCE = stringPreferencesKey("jellyfin_source")
    private val PLEX_SERVER_NAME = stringPreferencesKey("plex_server_name")
    private val JELLYFIN_SERVER_NAME = stringPreferencesKey("jellyfin_server_name")
    private val PLEX_REMOVED = androidx.datastore.preferences.core.booleanPreferencesKey("plex_removed")
    private val JELLYFIN_REMOVED = androidx.datastore.preferences.core.booleanPreferencesKey("jellyfin_removed")
    private val PLEX_PAUSED = androidx.datastore.preferences.core.booleanPreferencesKey("plex_paused")
    private val JELLYFIN_PAUSED = androidx.datastore.preferences.core.booleanPreferencesKey("jellyfin_paused")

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
                jellyfinDeviceId = prefs[JELLYFIN_DEVICE_ID]?.ifBlank { null } ?: DEFAULT_JELLYFIN_DEVICE_ID,
                plexSource = prefs[PLEX_SOURCE].orEmpty(),
                jellyfinSource = prefs[JELLYFIN_SOURCE].orEmpty(),
                plexServerName = prefs[PLEX_SERVER_NAME].orEmpty(),
                jellyfinServerName = prefs[JELLYFIN_SERVER_NAME].orEmpty(),
                plexRemoved = prefs[PLEX_REMOVED] ?: false,
                jellyfinRemoved = prefs[JELLYFIN_REMOVED] ?: false,
                plexPaused = prefs[PLEX_PAUSED] ?: false,
                jellyfinPaused = prefs[JELLYFIN_PAUSED] ?: false,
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
        deviceId: String = DEFAULT_JELLYFIN_DEVICE_ID,
        source: String = "",
        serverName: String = "",
    ) {
        val enc = withContext(Dispatchers.IO) { SecretBox.encrypt(token) }
        context.dataStore.edit { prefs ->
            prefs[JELLYFIN_URL] = url.trimUrl()
            prefs[JELLYFIN_USER] = user.trim()
            prefs[JELLYFIN_TOKEN] = enc
            prefs[JELLYFIN_USER_ID] = userId
            prefs[JELLYFIN_DEVICE_ID] = deviceId
            prefs[JELLYFIN_SOURCE] = source
            prefs[JELLYFIN_SERVER_NAME] = serverName
            prefs[JELLYFIN_REMOVED] = false
        }
    }

    /** Forget the Jellyfin server (and keep LumenPlay's easy link from bringing it back). */
    suspend fun removeJellyfin(context: Context) {
        context.dataStore.edit { prefs ->
            listOf(JELLYFIN_URL, JELLYFIN_USER, JELLYFIN_TOKEN, JELLYFIN_USER_ID, JELLYFIN_DEVICE_ID, JELLYFIN_SOURCE, JELLYFIN_SERVER_NAME)
                .forEach { prefs.remove(it) }
            prefs[JELLYFIN_REMOVED] = true
        }
    }

    /** Forget the Plex server (and keep LumenPlay's easy link from bringing it back). */
    suspend fun removePlex(context: Context) {
        context.dataStore.edit { prefs ->
            listOf(PLEX_URL, PLEX_TOKEN, PLEX_SOURCE, PLEX_SERVER_NAME).forEach { prefs.remove(it) }
            prefs[PLEX_REMOVED] = true
        }
    }

    /** Switch a configured server off (kept, not used) or back on. */
    suspend fun setPaused(context: Context, plex: Boolean, paused: Boolean) {
        context.dataStore.edit { it[if (plex) PLEX_PAUSED else JELLYFIN_PAUSED] = paused }
    }

    /** An explicit "Sync with LumenPlay" undoes earlier removals. */
    suspend fun clearRemoved(context: Context) {
        context.dataStore.edit { prefs -> prefs.remove(PLEX_REMOVED); prefs.remove(JELLYFIN_REMOVED) }
    }

    suspend fun savePlex(
        context: Context,
        url: String,
        token: String,
        source: String = "",
        serverName: String = "",
    ) {
        val enc = withContext(Dispatchers.IO) { SecretBox.encrypt(token.trim()) }
        context.dataStore.edit { prefs ->
            prefs[PLEX_URL] = url.trimUrl()
            prefs[PLEX_TOKEN] = enc
            prefs[PLEX_SOURCE] = source
            prefs[PLEX_SERVER_NAME] = serverName
            prefs[PLEX_REMOVED] = false
        }
    }
}
