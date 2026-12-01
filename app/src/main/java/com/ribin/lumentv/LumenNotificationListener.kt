package com.ribin.lumentv

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The one piece of plumbing behind the now-playing card and the notification bell. The system
 * binds it only once the user has granted notification access (see the manifest comment);
 * until then nothing here runs and [NotificationHub] stays empty. It only forwards events.
 */
class LumenNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() = NotificationHub.attach(this)
    override fun onListenerDisconnected() = NotificationHub.detach(this)
    override fun onDestroy() { NotificationHub.detach(this); super.onDestroy() }
    override fun onNotificationPosted(sbn: StatusBarNotification?) { if (sbn != null) NotificationHub.posted(this, sbn) }
    override fun onNotificationRemoved(sbn: StatusBarNotification?) { if (sbn != null) NotificationHub.removed(sbn.key) }
}

/** A notification worth showing on Home: just the strings, no icons / RemoteViews kept. */
data class SystemNote(
    val key: String,
    val pkg: String,
    val app: String,
    val title: String,
    val text: String,
    val postTime: Long,
    /** The user may dismiss it (not FLAG_NO_CLEAR). */
    val clearable: Boolean,
    val autoCancel: Boolean,
    val contentIntent: PendingIntent?,
)

/** What is playing (or paused) in another app right now. */
data class NowPlaying(
    val pkg: String,
    val app: String,
    val title: String,
    val subtitle: String?,
    val playing: Boolean,
    /** Session artwork, already downscaled to at most [NotificationHub.ART_PX]. */
    val art: ImageBitmap?,
    /** Artwork URI, only when the session gave no bitmap. */
    val artUri: String?,
)

/**
 * Listener state for the UI: plain StateFlows fed by the service's callbacks (main thread),
 * no polling. Without notification access everything stays at its empty default.
 */
object NotificationHub {
    /** Session artwork is kept no larger than this on its long side (~64 KB at most). */
    const val ART_PX = 128
    private const val MAX_NOTES = 30

    private val _connected = MutableStateFlow(false)
    private val _notes = MutableStateFlow<List<SystemNote>>(emptyList())
    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    /** True while the system has our listener bound, i.e. access is granted and live. */
    val connected: StateFlow<Boolean> = _connected
    val notifications: StateFlow<List<SystemNote>> = _notes
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying

    private val main = Handler(Looper.getMainLooper())
    private var service: LumenNotificationListener? = null
    private var sessionManager: MediaSessionManager? = null
    private val labels = HashMap<String, String>()

    fun component(ctx: Context) = ComponentName(ctx, LumenNotificationListener::class.java)

    /** `com.ribin.lumentv/.LumenNotificationListener`, as `cmd notification allow_listener` takes it. */
    fun componentShort(ctx: Context): String = component(ctx).flattenToShortString()

    /** Is LumenTV an enabled notification listener? (One cheap binder call; callers ask on resume.) */
    fun accessGranted(ctx: Context): Boolean = runCatching {
        ctx.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component(ctx))
    }.getOrDefault(false)

    private fun label(ctx: Context, pkg: String): String = labels.getOrPut(pkg) {
        runCatching { ctx.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)
    }

    // ---- service lifecycle ----

    internal fun attach(svc: LumenNotificationListener) {
        service = svc
        _connected.value = true
        _notes.value = runCatching {
            svc.activeNotifications.orEmpty().mapNotNull { toNote(svc, it) }.sortedByDescending { it.postTime }.take(MAX_NOTES)
        }.getOrDefault(emptyList())
        // media sessions are readable for as long as we are an enabled listener
        runCatching {
            val msm = svc.getSystemService(MediaSessionManager::class.java)
            msm.addOnActiveSessionsChangedListener(sessionsChanged, component(svc), main)
            sessionManager = msm
            onSessions(msm.getActiveSessions(component(svc)))
        }
    }

    internal fun detach(svc: LumenNotificationListener) {
        if (service !== svc) return
        service = null
        runCatching { sessionManager?.removeOnActiveSessionsChangedListener(sessionsChanged) }
        sessionManager = null
        onSessions(emptyList())
        _notes.value = emptyList()
        _connected.value = false
    }

    // ---- notifications ----

    /**
     * The filter. Shown: anything with a title or text that is not
     *  - LumenTV's own,
     *  - ongoing or a foreground-service notification (downloads, "running" chips, USB debugging),
     *  - a group summary (its children carry the content),
     *  - media-style / transport (the now-playing card covers playback),
     *  - a content recommendation or service/progress chatter (by category),
     *  - ranked IMPORTANCE_MIN by the system.
     * FLAG_NO_CLEAR ones (e.g. "storage space running out") are shown but can't be dismissed.
     */
    private fun toNote(svc: LumenNotificationListener, sbn: StatusBarNotification): SystemNote? = runCatching {
        val n = sbn.notification ?: return null
        if (sbn.packageName == svc.packageName) return null
        val skipFlags = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_GROUP_SUMMARY
        if (n.flags and skipFlags != 0) return null
        when (n.category) {
            Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_RECOMMENDATION,
            Notification.CATEGORY_SERVICE, Notification.CATEGORY_PROGRESS -> return null
        }
        val x = n.extras ?: return null
        if (x.containsKey(Notification.EXTRA_MEDIA_SESSION)) return null
        if (x.getString(Notification.EXTRA_TEMPLATE)?.contains("Media") == true) return null
        val ranking = NotificationListenerService.Ranking()
        if (svc.currentRanking?.getRanking(sbn.key, ranking) == true && ranking.importance <= NotificationManager.IMPORTANCE_MIN) return null
        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (x.getCharSequence(Notification.EXTRA_TEXT) ?: x.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return null
        val app = label(svc, sbn.packageName)
        SystemNote(
            key = sbn.key, pkg = sbn.packageName, app = app,
            title = title.ifEmpty { app }.take(120), text = text.take(300),
            postTime = sbn.postTime,
            clearable = sbn.isClearable,
            autoCancel = n.flags and Notification.FLAG_AUTO_CANCEL != 0,
            contentIntent = n.contentIntent,
        )
    }.getOrNull() // a notification whose extras can't be unparcelled is simply not shown

    internal fun posted(svc: LumenNotificationListener, sbn: StatusBarNotification) {
        val note = toNote(svc, sbn)
        val old = _notes.value
        // filtered noise (progress updates and the like) costs nothing beyond this check
        if (note == null) { if (old.any { it.key == sbn.key }) removed(sbn.key); return }
        _notes.value = (old.filter { it.key != note.key } + note).sortedByDescending { it.postTime }.take(MAX_NOTES)
    }

    internal fun removed(key: String) {
        val old = _notes.value
        if (old.any { it.key == key }) _notes.value = old.filter { it.key != key }
    }

    /** Fire the notification's contentIntent. Returns false when it has none / it's stale. */
    fun open(note: SystemNote): Boolean {
        val ok = note.contentIntent?.fire() ?: false
        // the system only auto-cancels on a tap in ITS shade; as the surface showing it, we do it
        if (ok && note.autoCancel) dismiss(note)
        return ok
    }

    fun dismiss(note: SystemNote) {
        if (note.clearable) runCatching { service?.cancelNotification(note.key) }
    }

    /** Clear every dismissable notification we list (never the ones we filter out). */
    fun dismissAll() {
        val keys = _notes.value.filter { it.clearable }.map { it.key }
        if (keys.isNotEmpty()) runCatching { service?.cancelNotifications(keys.toTypedArray()) }
    }

    // ---- media sessions ----

    /** One active session: its callback keeps a tiny extract, never the MediaMetadata itself. */
    private class Tracked(val controller: MediaController) : MediaController.Callback() {
        var state = PlaybackState.STATE_NONE
        var title: String? = null
        var subtitle: String? = null
        var art: ImageBitmap? = null
        var artUri: String? = null

        fun read(m: MediaMetadata?) {
            title = (m?.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: m?.getText(MediaMetadata.METADATA_KEY_TITLE))
                ?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            subtitle = sequenceOf(
                MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ARTIST,
                MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_ALBUM,
            ).mapNotNull { m?.getText(it)?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }.firstOrNull()
            val bmp = sequenceOf(
                MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_DISPLAY_ICON,
            ).mapNotNull { k -> runCatching { m?.getBitmap(k) }.getOrNull() }.firstOrNull()
            art = bmp?.let(::downscale)
            artUri = if (art != null) null else sequenceOf(
                MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI,
            ).mapNotNull { m?.getString(it)?.takeIf { s -> s.isNotBlank() } }.firstOrNull()
        }

        override fun onPlaybackStateChanged(s: PlaybackState?) { state = s?.state ?: PlaybackState.STATE_NONE; publish() }
        override fun onMetadataChanged(m: MediaMetadata?) { read(m); publish() }
        override fun onSessionDestroyed() { drop(this) }
    }

    /**
     * Session art arrives over binder at up to a few hundred px a side; only a copy no larger
     * than [ART_PX] is kept, so the original is garbage as soon as the callback returns.
     */
    private fun downscale(src: Bitmap): ImageBitmap? = runCatching {
        val long = maxOf(src.width, src.height)
        if (long <= 0) return null
        val out = if (long <= ART_PX) src else {
            val s = ART_PX.toFloat() / long
            Bitmap.createScaledBitmap(src, (src.width * s).toInt().coerceAtLeast(1), (src.height * s).toInt().coerceAtLeast(1), true)
        }
        out.asImageBitmap()
    }.getOrNull()

    private val tracked = LinkedHashMap<MediaSession.Token, Tracked>()
    private var order: List<MediaSession.Token> = emptyList() // the system's priority order
    private var current: Tracked? = null

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { onSessions(it.orEmpty()) }

    private fun onSessions(list: List<MediaController>) {
        val own = service?.packageName
        val live = list.filter { it.packageName != own } // never our own sessions
        val tokens = live.map { it.sessionToken }
        tracked.keys.filter { it !in tokens }.forEach { t ->
            tracked.remove(t)?.let { runCatching { it.controller.unregisterCallback(it) } }
        }
        for (c in live) {
            if (c.sessionToken in tracked) continue
            val t = Tracked(c)
            runCatching {
                c.registerCallback(t, main)
                t.state = c.playbackState?.state ?: PlaybackState.STATE_NONE
                t.read(c.metadata) // the one metadata fetch; later changes come through the callback
                tracked[c.sessionToken] = t
            }
        }
        order = tokens
        publish()
    }

    private fun drop(t: Tracked) {
        runCatching { t.controller.unregisterCallback(t) }
        tracked.remove(t.controller.sessionToken)
        publish()
    }

    private fun isPlaying(state: Int) = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING ||
        state == PlaybackState.STATE_FAST_FORWARDING || state == PlaybackState.STATE_REWINDING

    /** First playing session in priority order, else the first paused one; untitled ones never show. */
    private fun publish() {
        val all = order.mapNotNull { tracked[it] }.filter { it.title != null }
        val pick = all.firstOrNull { isPlaying(it.state) } ?: all.firstOrNull { it.state == PlaybackState.STATE_PAUSED }
        current = pick
        val ctx = service
        _nowPlaying.value = if (pick == null || ctx == null) null else NowPlaying(
            pkg = pick.controller.packageName, app = label(ctx, pick.controller.packageName),
            title = pick.title!!, subtitle = pick.subtitle, playing = isPlaying(pick.state),
            art = pick.art, artUri = pick.artUri,
        )
    }

    fun togglePlayPause() {
        val t = current ?: return
        runCatching { t.controller.transportControls.run { if (isPlaying(t.state)) pause() else play() } }
    }

    /** Bring the playing app forward: its session activity, else its normal launcher entry. */
    fun openPlayingApp(ctx: Context) {
        val c = current?.controller ?: return
        if (runCatching { c.sessionActivity }.getOrNull()?.fire() == true) return
        val pm = ctx.packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(c.packageName) ?: pm.getLaunchIntentForPackage(c.packageName) ?: return
        runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Send another app's PendingIntent; Android 14+ wants an explicit opt-in to let it start an activity. */
    private fun PendingIntent.fire(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= 34) {
            val opts = ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            send(null, 0, null, null, null, null, opts.toBundle())
        } else send()
        true
    }.getOrDefault(false)
}
