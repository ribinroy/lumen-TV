package com.ribin.lumentv

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * "Get LumenPlay" (Settings → Media, shown while LumenPlay isn't installed): downloads the
 * latest release from LumenPlay's public GitHub repo and hands it to the system installer.
 * The APK must be `com.ribin.lumenplay` signed with the pinned certificate
 * ([LinkContract.LUMENPLAY_CERT_SHA256]) — the same pin the easy link trusts — so nothing
 * else can be installed through this row. Android still asks the user to confirm.
 */
object LumenPlayInstaller {
    private const val TAG = "LumenPlayInstaller"
    private const val REPO = "ribinroy/lumenPlay"
    internal const val ACTION_RESULT = "com.ribin.lumentv.LUMENPLAY_INSTALL_RESULT"

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class Downloading(val version: String, val progress: Float) : State
        data object Installing : State
        data object NeedsPermission : State
        data object Done : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val downloadHttp by lazy {
        Http.client.newBuilder().readTimeout(60, TimeUnit.SECONDS).callTimeout(10, TimeUnit.MINUTES).build()
    }

    fun isInstalled(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(LinkContract.LUMENPLAY_PACKAGE, 0); true }.getOrDefault(false)

    fun describe(s: State): String = when (s) {
        State.Idle, State.Done -> "One player for Plex and Jellyfin — it also signs LumenTV in"
        State.Checking -> "Finding the latest version…"
        is State.Downloading -> "Downloading LumenPlay ${s.version}… ${(s.progress * 100).toInt()}%"
        State.Installing -> "Confirm the install on screen…"
        State.NeedsPermission -> "Allow “Install unknown apps” for LumenTV, then press OK again"
        is State.Failed -> s.message
    }

    /** The row's OK: start (or retry) the install; asks for the permission first if needed. */
    suspend fun start(context: Context) {
        val app = context.applicationContext
        val now = _state.value
        if (now is State.Checking || now is State.Downloading || now is State.Installing) return
        if (!app.packageManager.canRequestPackageInstalls()) {
            // one-time: "Install unknown apps" for LumenTV (the same switch its own updates use)
            _state.value = State.NeedsPermission
            Updater.openUnknownSourcesSettings(app)
            return
        }
        _state.value = State.Checking
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val (version, url) = latest() ?: error("no release")
                val file = download(app, version, url)
                verify(app, file)?.let { error(it) }
                _state.value = State.Installing
                install(app, file)
            }
        }
        result.onFailure {
            Log.w(TAG, "install failed", it)
            _state.value = State.Failed(
                when {
                    it.message == "no release" -> "No LumenPlay release found — try again later"
                    it is IllegalStateException && it.message != null -> it.message!!
                    else -> "Couldn't get LumenPlay — check the connection"
                },
            )
        }
    }

    /** Newest non-draft release with an .apk asset: (version, url). */
    private fun latest(): Pair<String, String>? {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "LumenTV")
            .build()
        Http.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val json = JSONObject(resp.limitedBody())
            val version = json.optString("tag_name").removePrefix("v")
            val assets = json.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val url = a.optString("browser_download_url")
                if (a.optString("name").endsWith(".apk", true) && url.startsWith("https://")) return version to url
            }
            return null
        }
    }

    private const val MAX_APK_BYTES = 200L * 1024 * 1024

    private fun download(context: Context, version: String, url: String): File {
        val dir = File(context.cacheDir, "lumenplay").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "lumenplay.apk")
        _state.value = State.Downloading(version, 0f)
        downloadHttp.newCall(Request.Builder().url(url).header("User-Agent", "LumenTV").build()).execute().use { resp ->
            if (!resp.isSuccessful) throw java.io.IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw java.io.IOException("empty body")
            val total = body.contentLength()
            if (total > MAX_APK_BYTES) error("The download is unexpectedly large — not installing")
            body.byteStream().use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var last = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        // the length may be unknown (-1): enforce the cap on what actually arrives
                        if (done > MAX_APK_BYTES) error("The download is unexpectedly large — not installing")
                        output.write(buf, 0, n)
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != last) { last = pct; _state.value = State.Downloading(version, pct / 100f) }
                        }
                    }
                }
            }
        }
        return out
    }

    /** Right package, signed only with LumenPlay's pinned certificate. Null = OK. */
    private fun verify(context: Context, file: File): String? {
        val info = context.packageManager.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: return "The download isn't a valid app"
        if (info.packageName != LinkContract.LUMENPLAY_PACKAGE) return "The download isn't LumenPlay — not installing"
        // an archive's signingInfo needs its path set on applicationInfo on some versions
        info.applicationInfo?.let { it.sourceDir = file.path; it.publicSourceDir = file.path }
        val signers = info.signingInfo?.apkContentsSigners.orEmpty().map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }
        val trusted = LinkTrust.isTrusted(
            listOf(info.packageName), signers, LinkContract.LUMENPLAY_PACKAGE, LinkContract.LUMENPLAY_CERT_SHA256,
        )
        return if (trusted) null else "LumenPlay's signature doesn't match — not installing"
    }

    private fun install(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(LinkContract.LUMENPLAY_PACKAGE)
            setSize(file.length())
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("lumenplay.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out, 64 * 1024) }
                session.fsync(out)
            }
            val intent = Intent(context, UpdateInstallReceiver::class.java).setAction(ACTION_RESULT)
            val pi = PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(pi.intentSender)
        }
    }

    /** Session result (routed here by [UpdateInstallReceiver]). */
    internal fun onInstallResult(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Log.i(TAG, "install status=$status")
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { _state.value = State.Failed("Couldn't open the installer") }
            }
            PackageInstaller.STATUS_SUCCESS -> _state.value = State.Done
            PackageInstaller.STATUS_FAILURE_ABORTED -> _state.value = State.Failed("Install cancelled — press OK to try again")
            PackageInstaller.STATUS_FAILURE_STORAGE -> _state.value = State.Failed("Not enough storage for LumenPlay")
            else -> _state.value = State.Failed("Install failed — press OK to try again")
        }
    }
}
