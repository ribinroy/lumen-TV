package com.ribin.lumentv

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/**
 * "Easy link": picks up the Plex / Jellyfin / Emby servers configured in LumenPlay so the user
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
            val embyNow = now.embyState()
            // nothing could change: don't wake LumenPlay's process at all
            if (!refreshLinked && plexNow != LocalServer.NONE && jfNow != LocalServer.NONE && embyNow != LocalServer.NONE) return@withLock false
            if (plexNow == LocalServer.OWN && jfNow == LocalServer.OWN && embyNow == LocalServer.OWN) return@withLock false
            val offered = fetch(app) ?: return@withLock false
            val plan = planImport(plexNow, jfNow, offered, refreshLinked, embyNow)
            if (plan.isEmpty) return@withLock false
            var changed = false
            // a server the user removed in LumenTV stays removed (until an explicit Sync)
            plan.plex?.takeUnless { now.plexRemoved }?.let { p ->
                if (now.plexState() != LocalServer.LINKED || p.baseUrl != now.plexUrl || p.token != now.plexToken || p.serverName != now.plexServerName) {
                    SettingsStore.savePlex(app, p.baseUrl, p.token, LinkContract.SOURCE_LUMENPLAY, p.serverName)
                    changed = true
                }
            }
            plan.jellyfin?.takeUnless { now.jellyfinRemoved }?.let { j ->
                val device = j.deviceId ?: DEFAULT_JELLYFIN_DEVICE_ID
                if (now.jellyfinState() != LocalServer.LINKED || j.baseUrl != now.jellyfinUrl || j.token != now.jellyfinToken ||
                    j.userId != now.jellyfinUserId || device != now.jellyfinDeviceId || j.serverName != now.jellyfinServerName
                ) {
                    SettingsStore.saveJellyfin(app, j.baseUrl, j.userName, j.token, j.userId, device, LinkContract.SOURCE_LUMENPLAY, j.serverName)
                    changed = true
                }
            }
            plan.emby?.takeUnless { now.embyRemoved }?.let { e ->
                val device = e.deviceId ?: DEFAULT_JELLYFIN_DEVICE_ID
                if (now.embyState() != LocalServer.LINKED || e.baseUrl != now.embyUrl || e.token != now.embyToken ||
                    e.userId != now.embyUserId || device != now.embyDeviceId || e.serverName != now.embyServerName
                ) {
                    SettingsStore.saveEmby(app, e.baseUrl, e.userName, e.token, e.userId, device, LinkContract.SOURCE_LUMENPLAY, e.serverName)
                    changed = true
                }
            }
            if (changed) Log.i(TAG, "imported from LumenPlay: plex=${plan.plex != null} jellyfin=${plan.jellyfin != null} emby=${plan.emby != null}")
            changed
        }
    }

    /**
     * Open a Plex / Jellyfin card in LumenPlay (resume position included) when the user
     * prefers it, LumenPlay is the genuine app and it has that card's server configured.
     * False → the caller falls back to the server's own app.
     */
    suspend fun openTitle(context: Context, item: MediaItem): Boolean {
        if (UiPrefs.read(context).openIn != OPEN_IN_LUMENPLAY) return false
        // a merged card: the chosen (most recently played) copy first, then the other server's
        val keys = withContext(Dispatchers.IO) { serverKeys(context) } ?: return false
        return item.allCopies.any { openCopy(context, it, keys) }
    }

    private fun openCopy(context: Context, item: MediaItem, keys: Set<String>): Boolean {
        val kind = when (item.origin) {
            Origin.PLEX -> "plex"
            Origin.JELLYFIN -> "jellyfin"
            Origin.EMBY -> "emby"
            else -> return false
        }
        val link = lumenPlayLink(kind, item.serverId, item.id, item.positionMs) ?: return false
        if ("$kind:${item.serverId}" !in keys) return false
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(link))
            .setClassName(LinkContract.LUMENPLAY_PACKAGE, LinkContract.LUMENPLAY_ACTIVITY)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return runCatching { context.startActivity(intent); true }
            .onFailure { Log.w(TAG, "couldn't open LumenPlay: ${it.javaClass.simpleName}") }
            .getOrDefault(false)
    }

    /**
     * LumenPlay's Continue Watching + Recently Added for LumenTV's Home (see [HomeLinkCodec]):
     * its saved Home when at most [maxAgeMs] old, else freshly loaded. Null when LumenPlay is
     * missing / untrusted / too old to know the method, or doesn't answer within [timeoutMs]
     * (the binder call can't be interrupted, so it is awaited detached and simply abandoned).
     *
     * At most one call is in flight: a load while one is still running waits on that same call
     * instead of blocking another thread. After a timeout LumenPlay isn't asked again for
     * [HOME_BACKOFF_MS] (null at once, so Home goes straight to the servers instead of waiting
     * the full timeout on every load while LumenPlay is stuck).
     */
    suspend fun home(context: Context, maxAgeMs: Long = 5 * 60_000L, timeoutMs: Long = 15_000L): String? {
        if (System.currentTimeMillis() < homeSkipUntil) return null
        val app = context.applicationContext // the detached call must not hold an Activity
        if (!providerTrusted(app.packageManager)) return null
        val call = synchronized(homeLock) {
            homeCall?.takeIf { it.isActive } ?: homeScope.async {
                runCatching {
                    app.contentResolver.call(
                        Uri.parse("content://${LinkContract.AUTHORITY}"), HomeLinkContract.METHOD_GET_HOME, null,
                        android.os.Bundle().apply { putLong(HomeLinkContract.EXTRA_MAX_AGE_MS, maxAgeMs) },
                    )?.getString(HomeLinkContract.KEY_PAYLOAD)
                }.onFailure { Log.w(TAG, "LumenPlay home unavailable: ${it.javaClass.simpleName}") }.getOrNull()
            }.also { homeCall = it }
        }
        return kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { call.await() }
            .also {
                if (it == null && !call.isCompleted) {
                    homeSkipUntil = System.currentTimeMillis() + HOME_BACKOFF_MS
                    Log.w(TAG, "LumenPlay home: no answer in ${timeoutMs}ms; not asking for ${HOME_BACKOFF_MS / 1000}s")
                }
            }
    }

    private const val HOME_BACKOFF_MS = 3 * 60_000L
    private val homeLock = Any()
    private val homeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var homeCall: Deferred<String?>? = null // guarded by homeLock
    @Volatile private var homeSkipUntil = 0L

    /** LumenPlay's configured servers ("plex:<id>"), no tokens; null if unavailable. */
    private fun serverKeys(context: Context): Set<String>? {
        if (!providerTrusted(context.packageManager)) return null
        return runCatching {
            context.contentResolver.call(
                Uri.parse("content://${LinkContract.AUTHORITY}"), LinkContract.METHOD_SERVER_KEYS, null, null,
            )?.getStringArrayList(LinkContract.KEY_SERVER_KEYS)?.toSet()
        }.getOrNull()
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
        // The signature check (signing certs + SHA-256) runs on every Home load, twice: remember
        // the verdict per install of that package. Any reinstall / update changes lastUpdateTime.
        val updated = runCatching { pm.getPackageInfo(pkg, 0).lastUpdateTime }.getOrNull() ?: return false
        val key = "$pkg@$updated"
        trustCache?.let { (k, trusted) -> if (k == key) return trusted }
        val trusted = LinkTrust.isTrusted(listOf(pkg), signerDigests(pm, pkg), LinkContract.LUMENPLAY_PACKAGE, LinkContract.LUMENPLAY_CERT_SHA256)
        trustCache = key to trusted
        return trusted
    }

    @Volatile private var trustCache: Pair<String, Boolean>? = null

    private fun signerDigests(pm: PackageManager, pkg: String): List<String> = runCatching {
        val signing = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return emptyList()
        signing.apkContentsSigners.orEmpty().map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }.getOrDefault(emptyList())
}
