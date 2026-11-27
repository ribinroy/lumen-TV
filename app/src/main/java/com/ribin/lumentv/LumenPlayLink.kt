package com.ribin.lumentv

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/**
 * "Easy link": picks up the Plex / Jellyfin servers configured in LumenPlay so the user
 * never signs in twice. LumenPlay's provider only answers LumenTV (package + pinned signing
 * certificate), and LumenTV only asks a provider that is LumenPlay signed with ITS pinned
 * certificate. Imported tokens go straight into LumenTV's own Keystore-encrypted store
 * ([SettingsStore], marked source = "lumenplay"); nothing is logged.
 *
 * Choice: LumenTV keeps its imported copy if the user later signs out in LumenPlay (the
 * launcher's Continue Watching must not break because of the player). A server the user
 * set up in LumenTV itself is never replaced. See [planImport].
 */
object LumenPlayLink {
    private const val TAG = "LumenPlayLink"
    private val lock = Mutex()

    /** True if LumenPlay is installed AND signed with the pinned key. */
    fun isAvailable(context: Context): Boolean = providerTrusted(context.packageManager)

    /**
     * Import what's missing (and, when [refreshLinked], update copies that came from
     * LumenPlay). Runs off the main thread; returns true if anything was saved.
     */
    suspend fun sync(context: Context, refreshLinked: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val app = context.applicationContext
            val now = SettingsStore.read(app)
            val plexNow = now.plexState()
            val jfNow = now.jellyfinState()
            // nothing could change: don't wake LumenPlay's process at all
            if (!refreshLinked && plexNow != LocalServer.NONE && jfNow != LocalServer.NONE) return@withLock false
            if (plexNow == LocalServer.OWN && jfNow == LocalServer.OWN) return@withLock false
            val offered = fetch(app) ?: return@withLock false
            val plan = planImport(plexNow, jfNow, offered, refreshLinked)
            if (plan.isEmpty) return@withLock false
            var changed = false
            plan.plex?.let { p ->
                if (now.plexState() != LocalServer.LINKED || p.baseUrl != now.plexUrl || p.token != now.plexToken || p.serverName != now.plexServerName) {
                    SettingsStore.savePlex(app, p.baseUrl, p.token, LinkContract.SOURCE_LUMENPLAY, p.serverName)
                    changed = true
                }
            }
            plan.jellyfin?.let { j ->
                val device = j.deviceId ?: DEFAULT_JELLYFIN_DEVICE_ID
                if (now.jellyfinState() != LocalServer.LINKED || j.baseUrl != now.jellyfinUrl || j.token != now.jellyfinToken ||
                    j.userId != now.jellyfinUserId || device != now.jellyfinDeviceId || j.serverName != now.jellyfinServerName
                ) {
                    SettingsStore.saveJellyfin(app, j.baseUrl, j.userName, j.token, j.userId, device, LinkContract.SOURCE_LUMENPLAY, j.serverName)
                    changed = true
                }
            }
            if (changed) Log.i(TAG, "imported from LumenPlay: plex=${plan.plex != null} jellyfin=${plan.jellyfin != null}")
            changed
        }
    }

    /** Ask LumenPlay's provider; null if it's absent, untrusted or refuses us. */
    private fun fetch(context: Context): LinkedServers? {
        if (!providerTrusted(context.packageManager)) return null
        return runCatching {
            val bundle = context.contentResolver.call(
                Uri.parse("content://${LinkContract.AUTHORITY}"),
                LinkContract.METHOD_GET_SERVERS, null, null,
            )
            LinkPayload.decode(bundle?.getString(LinkContract.KEY_PAYLOAD))
        }.onFailure {
            // SecurityException (not allowed / permission missing), provider gone, …
            Log.w(TAG, "LumenPlay link unavailable: ${it.javaClass.simpleName}")
        }.getOrNull()
    }

    /** The provider for the authority must belong to LumenPlay signed with the pinned key. */
    private fun providerTrusted(pm: PackageManager): Boolean {
        val info = runCatching { pm.resolveContentProvider(LinkContract.AUTHORITY, 0) }.getOrNull() ?: return false
        val pkg = info.packageName ?: return false
        return LinkTrust.isTrusted(listOf(pkg), signerDigests(pm, pkg), LinkContract.LUMENPLAY_PACKAGE, LinkContract.LUMENPLAY_CERT_SHA256)
    }

    private fun signerDigests(pm: PackageManager, pkg: String): List<String> = runCatching {
        val signing = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return emptyList()
        signing.apkContentsSigners.orEmpty().map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }.getOrDefault(emptyList())
}
