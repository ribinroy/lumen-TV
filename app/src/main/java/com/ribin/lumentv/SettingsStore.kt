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
    /** Emby — only ever imported from LumenPlay (same API as Jellyfin; no own sign-in here). */
    val embyUrl: String = "",
    val embyUser: String = "",
    val embyToken: String = "",
    val embyUserId: String = "",
    val embyDeviceId: String = DEFAULT_JELLYFIN_DEVICE_ID,
    val embySource: String = "",
    val embyServerName: String = "",
    val embyRemoved: Boolean = false,
    val embyPaused: Boolean = false,
    /**
     * A stored token couldn't be decrypted (Keystore key lost / failing): that server reads as
     * not set up, but it IS configured, so Home must count the load as failed, not "no server".
     */
    val decryptFailed: Boolean = false,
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

internal fun LumenConfig.embyState(): LocalServer = when {
    !embyReady() -> LocalServer.NONE
    embySource == LinkContract.SOURCE_LUMENPLAY -> LocalServer.LINKED
    else -> LocalServer.OWN
}

fun LumenConfig.embyReady(): Boolean = embyUrl.isNotBlank() && embyToken.isNotBlank() && embyUserId.isNotBlank()

fun LumenConfig.embyActive(): Boolean = embyReady() && !embyPaused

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
    private val Context.dataStore by preferencesDataStore(
        name = "lumen_settings",
        // a file that can't be parsed (e.g. zero-filled by a reboot mid-write) is replaced by empty
        // prefs instead of crashing every start; without this one bad file is a permanent crash loop
        // ... and restored from its backup copy (PrefsBackup) rather than reset
        corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler {
            PrefsBackup.restore(SETTINGS_NAME, it)
        },
    )

    private const val SETTINGS_NAME = "lumen_settings"

    /** Every change goes through here: saved, then mirrored to the backup. */
    private suspend fun edit(context: Context, block: suspend (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit(block)
        PrefsBackup.write(context, SETTINGS_NAME) { context.dataStore.data.first() }
    }

    /** First start of a version with backups: copy the current settings once. */
    suspend fun ensureBackup(context: Context) {
        PrefsBackup.ensure(context, SETTINGS_NAME) { context.dataStore.data.first() }
    }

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
    private val EMBY_URL = stringPreferencesKey("emby_url")
    private val EMBY_USER = stringPreferencesKey("emby_user")
    private val EMBY_TOKEN = stringPreferencesKey("emby_token")
    private val EMBY_USER_ID = stringPreferencesKey("emby_user_id")
    private val EMBY_DEVICE_ID = stringPreferencesKey("emby_device_id")
    private val EMBY_SOURCE = stringPreferencesKey("emby_source")
    private val EMBY_SERVER_NAME = stringPreferencesKey("emby_server_name")
    private val EMBY_REMOVED = androidx.datastore.preferences.core.booleanPreferencesKey("emby_removed")
    private val EMBY_PAUSED = androidx.datastore.preferences.core.booleanPreferencesKey("emby_paused")

    suspend fun read(context: Context): LumenConfig {
        val prefs = context.dataStore.data.first()
        val jfStored = prefs[JELLYFIN_TOKEN].orEmpty()
        val plexStored = prefs[PLEX_TOKEN].orEmpty()
        val embyStored = prefs[EMBY_TOKEN].orEmpty()
        val config = withContext(Dispatchers.IO) {
            val jfToken = SecretBox.decrypt(jfStored)
            val plexToken = SecretBox.decrypt(plexStored)
            val embyToken = SecretBox.decrypt(embyStored)
            // stored but unreadable ("" back from a non-empty value): configured, yet unusable
            val lost = listOf(jfStored to jfToken, plexStored to plexToken, embyStored to embyToken)
                .any { (stored, plain) -> stored.isNotEmpty() && plain.isEmpty() }
            if (lost) android.util.Log.w("SettingsStore", "a stored server token could not be decrypted")
            LumenConfig(
                jellyfinUrl = prefs[JELLYFIN_URL].orEmpty(),
                jellyfinUser = prefs[JELLYFIN_USER].orEmpty(),
                jellyfinToken = jfToken,
                jellyfinUserId = prefs[JELLYFIN_USER_ID].orEmpty(),
                plexUrl = prefs[PLEX_URL].orEmpty(),
                plexToken = plexToken,
                jellyfinDeviceId = prefs[JELLYFIN_DEVICE_ID]?.ifBlank { null } ?: DEFAULT_JELLYFIN_DEVICE_ID,
                plexSource = prefs[PLEX_SOURCE].orEmpty(),
                jellyfinSource = prefs[JELLYFIN_SOURCE].orEmpty(),
                plexServerName = prefs[PLEX_SERVER_NAME].orEmpty(),
                jellyfinServerName = prefs[JELLYFIN_SERVER_NAME].orEmpty(),
                plexRemoved = prefs[PLEX_REMOVED] ?: false,
                jellyfinRemoved = prefs[JELLYFIN_REMOVED] ?: false,
                plexPaused = prefs[PLEX_PAUSED] ?: false,
                jellyfinPaused = prefs[JELLYFIN_PAUSED] ?: false,
                embyUrl = prefs[EMBY_URL].orEmpty(),
                embyUser = prefs[EMBY_USER].orEmpty(),
                embyToken = embyToken,
                embyUserId = prefs[EMBY_USER_ID].orEmpty(),
                embyDeviceId = prefs[EMBY_DEVICE_ID]?.ifBlank { null } ?: DEFAULT_JELLYFIN_DEVICE_ID,
                embySource = prefs[EMBY_SOURCE].orEmpty(),
                embyServerName = prefs[EMBY_SERVER_NAME].orEmpty(),
                embyRemoved = prefs[EMBY_REMOVED] ?: false,
                embyPaused = prefs[EMBY_PAUSED] ?: false,
                decryptFailed = lost,
            )
        }
        // One-time migration: tokens saved by older builds are plaintext — re-save them
        // encrypted. Values are unchanged, so the existing Plex/Jellyfin setup keeps working.
        val migrateJf = jfStored.isNotEmpty() && !SecretBox.isEncrypted(jfStored)
        val migratePlex = plexStored.isNotEmpty() && !SecretBox.isEncrypted(plexStored)
        if (migrateJf || migratePlex) runCatching {
            val jfEnc = if (migrateJf) withContext(Dispatchers.IO) { SecretBox.encrypt(jfStored) } else null
            val plexEnc = if (migratePlex) withContext(Dispatchers.IO) { SecretBox.encrypt(plexStored) } else null
            edit(context) { p ->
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
        edit(context) { prefs ->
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
        edit(context) { prefs ->
            listOf(JELLYFIN_URL, JELLYFIN_USER, JELLYFIN_TOKEN, JELLYFIN_USER_ID, JELLYFIN_DEVICE_ID, JELLYFIN_SOURCE, JELLYFIN_SERVER_NAME)
                .forEach { prefs.remove(it) }
            prefs[JELLYFIN_REMOVED] = true
        }
    }

    /** Emby imported from LumenPlay (token Keystore-encrypted, like the others). */
    suspend fun saveEmby(
        context: Context,
        url: String,
        user: String,
        token: String,
        userId: String,
        deviceId: String,
        source: String,
        serverName: String,
    ) {
        val enc = withContext(Dispatchers.IO) { SecretBox.encrypt(token) }
        edit(context) { prefs ->
            prefs[EMBY_URL] = url.trimUrl()
            prefs[EMBY_USER] = user.trim()
            prefs[EMBY_TOKEN] = enc
            prefs[EMBY_USER_ID] = userId
            prefs[EMBY_DEVICE_ID] = deviceId
            prefs[EMBY_SOURCE] = source
            prefs[EMBY_SERVER_NAME] = serverName
            prefs[EMBY_REMOVED] = false
        }
    }

    /** Forget the Emby server (and keep LumenPlay's easy link from bringing it back). */
    suspend fun removeEmby(context: Context) {
        edit(context) { prefs ->
            listOf(EMBY_URL, EMBY_USER, EMBY_TOKEN, EMBY_USER_ID, EMBY_DEVICE_ID, EMBY_SOURCE, EMBY_SERVER_NAME).forEach { prefs.remove(it) }
            prefs[EMBY_REMOVED] = true
        }
    }

    suspend fun setEmbyPaused(context: Context, paused: Boolean) {
        edit(context) { it[EMBY_PAUSED] = paused }
    }

    /** Forget the Plex server (and keep LumenPlay's easy link from bringing it back). */
    suspend fun removePlex(context: Context) {
        edit(context) { prefs ->
            listOf(PLEX_URL, PLEX_TOKEN, PLEX_SOURCE, PLEX_SERVER_NAME).forEach { prefs.remove(it) }
            prefs[PLEX_REMOVED] = true
        }
    }

    /** Switch a configured server off (kept, not used) or back on. */
    suspend fun setPaused(context: Context, plex: Boolean, paused: Boolean) {
        edit(context) { it[if (plex) PLEX_PAUSED else JELLYFIN_PAUSED] = paused }
    }

    /** An explicit "Sync with LumenPlay" undoes earlier removals. */
    suspend fun clearRemoved(context: Context) {
        edit(context) { prefs -> prefs.remove(PLEX_REMOVED); prefs.remove(JELLYFIN_REMOVED); prefs.remove(EMBY_REMOVED) }
    }

    suspend fun savePlex(
        context: Context,
        url: String,
        token: String,
        source: String = "",
        serverName: String = "",
    ) {
        val enc = withContext(Dispatchers.IO) { SecretBox.encrypt(token.trim()) }
        edit(context) { prefs ->
            prefs[PLEX_URL] = url.trimUrl()
            prefs[PLEX_TOKEN] = enc
            prefs[PLEX_SOURCE] = source
            prefs[PLEX_SERVER_NAME] = serverName
            prefs[PLEX_REMOVED] = false
        }
    }
}
