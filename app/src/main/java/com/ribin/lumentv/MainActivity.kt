package com.ribin.lumentv

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.SoundPool
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.graphics.drawable.BitmapDrawable
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val DEFAULT_AMBIENT = Color(0xFF2F6FB0)
private val SCREEN_BG = Color(0xFF05070D)
private val DESIGN_W = 960.dp
private val DESIGN_H = 540.dp
private const val DEMO_WEATHER = false // real weather from Open-Meteo
// Open-Meteo's current data updates ~every 15 min; 30 min is a calm buffer
private const val WEATHER_EVERY_MS = 30 * 60 * 1000L
private const val WEATHER_RETRY_MIN_MS = 60_000L
private const val WEATHER_RETRY_MAX_MS = 10 * 60 * 1000L
private const val MEDIA_EVERY_MS = 5 * 60 * 1000L
private const val MEDIA_RETRY_MIN_MS = 10_000L

/**
 * Fresh = in the wanted unit and fetched less than a refresh interval ago. A fetch time in
 * the future (clock wrong at boot, or set back since) counts as stale, not fresh forever.
 */
private fun weatherFresh(w: WeatherState, unit: String, now: Long): Boolean =
    w.unit == unit && (now - w.fetchedAt) in 0L until WEATHER_EVERY_MS


enum class NetStatus { CONNECTED, ATTENTION, DISCONNECTED }

private fun netStatus(ctx: Context): NetStatus {
    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return NetStatus.DISCONNECTED
    val net = cm.activeNetwork ?: return NetStatus.DISCONNECTED
    return netStatus(cm.getNetworkCapabilities(net))
}

private fun netStatus(caps: NetworkCapabilities?): NetStatus {
    if (caps == null) return NetStatus.DISCONNECTED
    val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    return when {
        hasInternet && validated -> NetStatus.CONNECTED
        hasInternet -> NetStatus.ATTENTION
        else -> NetStatus.DISCONNECTED
    }
}

/**
 * Launch a Continue Watching item: try its deep link (resumes the exact title in
 * the owning app, #1); fall back to just opening the app if there's no link or it
 * can't be handled.
 */
private fun launchMedia(ctx: Context, item: MediaItem) {
    if (com.ribin.lumentv.demo.DemoMode.active) return // made-up titles: nothing to open
    // Plex / Jellyfin / Emby cards open in LumenPlay when it's installed, has the server and
    // the user hasn't chosen "Server app" (Settings); otherwise the owning app as before.
    if ((item.origin == Origin.PLEX || item.origin == Origin.JELLYFIN || item.origin == Origin.EMBY) && LumenPlayLink.isAvailable(ctx)) {
        val owner = ctx as? androidx.lifecycle.LifecycleOwner
        if (owner != null) {
            owner.lifecycleScope.launch {
                if (!LumenPlayLink.openTitle(ctx, item)) launchInOwnerApp(ctx, item)
            }
            return
        }
    }
    launchInOwnerApp(ctx, item)
}

private fun launchInOwnerApp(ctx: Context, item: MediaItem) {
    // Watch Next items carry a raw intent: URI written by another app. It's sanitised
    // and pinned to the row's system-stamped owner package before launch (S1); if it
    // doesn't validate we fall through to just opening the owner app.
    val wnOpened = WatchNextClient.safeIntent(ctx, item.launchIntentUri, item.launchPackage)?.let { intent ->
        runCatching { ctx.startActivity(intent); true }.getOrDefault(false)
    } ?: false
    if (wnOpened) return

    val opened = item.deepLink?.let { link ->
        runCatching {
            val view = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link)).apply {
                item.launchPackage?.let { setPackage(it) }
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            ctx.startActivity(view)
            true
        }.getOrDefault(false)
    } ?: false
    if (opened) return
    item.launchPackage?.let { pkg ->
        val pm = ctx.packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
        if (intent != null) runCatching { ctx.startActivity(intent) }
    }
}

/** Filter out hidden apps and apply the saved order (ordered first, remainder keeps load order). */
private fun orderApps(apps: List<AppInfo>, order: List<String>, hidden: Set<String>): List<AppInfo> {
    val visible = apps.filter { it.packageName !in hidden }
    if (order.isEmpty()) return visible
    val byPkg = visible.associateBy { it.packageName }
    val ordered = order.mapNotNull { byPkg[it] }
    val remainder = visible.filter { it.packageName !in order }
    return ordered + remainder
}

private fun loadApps(ctx: Context): List<AppInfo> {
    val pm = ctx.packageManager
    return queryLauncherActivities(ctx).mapNotNull { (ri, cat) ->
        val ai = ri.activityInfo
        val launch = Intent(Intent.ACTION_MAIN).apply {
            addCategory(cat)
            setClassName(ai.packageName, ai.name)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        }
        val bmp = runCatching { ai.loadIcon(pm).toBitmap(APP_ICON_PX, APP_ICON_PX) }.getOrNull() ?: return@mapNotNull null
        AppInfo(
            label = ri.loadLabel(pm).toString(),
            packageName = ai.packageName,
            launch = launch,
            icon = bmp.asImageBitmap(),
            color = dominantColor(bmp),
        )
    }.sortedBy { it.label.lowercase(Locale.getDefault()) }
}

class MainActivity : ComponentActivity() {
    private var lastStepAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // crash loop: plain-View safe mode instead of the dashboard (must stay before setContent)
        if (CrashGuard.intercept(this)) return
        StartupTrace.mark("onCreate")
        // debug builds only (README screenshots): fictional Continue Watching, see DemoMode
        com.ribin.lumentv.demo.DemoMode.startIfRequested(intent)
        setContent { Dashboard() }
    }

    /** As Home this activity is usually running already: a demo launch rebuilds it in demo mode. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        CrashGuard.onNewIntent(this, intent) // debug builds: adb crash-test extras
        val was = com.ribin.lumentv.demo.DemoMode.active
        com.ribin.lumentv.demo.DemoMode.startIfRequested(intent)
        if (!was && com.ribin.lumentv.demo.DemoMode.active) recreate()
        HomeReset.onNewIntent(intent) // Home pressed while already in front -> resting state
    }

    /**
     * Remote scroll wheels (e.g. LG Magic Remote) and mice arrive as ACTION_SCROLL.
     * Translate each notch into a D-pad step so it drives the same focus logic
     * (left-anchored carousel, zoom, sound). Wheel down / right = next.
     */
    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.action == android.view.MotionEvent.ACTION_SCROLL) {
            val v = ev.getAxisValue(android.view.MotionEvent.AXIS_VSCROLL)
            val h = ev.getAxisValue(android.view.MotionEvent.AXIS_HSCROLL)
            if (BuildConfig.DEBUG) android.util.Log.d(INPUT_TAG, "scroll v=$v h=$h source=${ev.source}")
            val d = if (kotlin.math.abs(h) > kotlin.math.abs(v)) h else -v
            if (d != 0f) { stepFocus(forward = d > 0f); return true }
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    /** Page up/down (what some remotes send for the wheel) also step the carousel. */
    // RestrictedApi: lint false positive. androidx.core's ComponentActivity marks its override
    // of the platform's public Activity.dispatchKeyEvent as library-internal; overriding and
    // calling super is ordinary Activity API.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (BootLaunch.onKey(event)) return true // any key cancels the pending "open at startup"
        if (event.action == android.view.KeyEvent.ACTION_DOWN) {
            if (BuildConfig.DEBUG) android.util.Log.d(INPUT_TAG, "key ${android.view.KeyEvent.keyCodeToString(event.keyCode)} source=${event.source}")
            if (event.keyCode in NAV_KEYS) NavInput.lastUserMoveAt = android.os.SystemClock.uptimeMillis()
        }
        val forward = when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_PAGE_DOWN -> true
            android.view.KeyEvent.KEYCODE_PAGE_UP -> false
            else -> null
        }
        if (forward != null) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN) stepFocus(forward)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Inject a D-pad left/right press, throttled so a fast spin doesn't skip wildly. */
    @android.annotation.SuppressLint("RestrictedApi") // see dispatchKeyEvent above
    private fun stepFocus(forward: Boolean) {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastStepAt < 110L) return
        lastStepAt = now
        NavInput.lastUserMoveAt = now // wheel steps count as user moves (chime plays)
        val code = if (forward) android.view.KeyEvent.KEYCODE_DPAD_RIGHT else android.view.KeyEvent.KEYCODE_DPAD_LEFT
        super.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
        super.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
    }

    private companion object {
        const val INPUT_TAG = "LumenInput"
        val NAV_KEYS = setOf(
            android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
            android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN,
        )
    }
}

/** Cold-start timing markers (logcat tag LumenStartup), relative to process start. */
internal object StartupTrace {
    private val seen = HashSet<String>()
    fun mark(what: String) {
        val key = what.substringBefore(" (")
        if (!seen.add(key)) return
        val dt = android.os.SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()
        android.util.Log.i("LumenStartup", "+${dt}ms $what")
    }
}

/** When the user last pressed a direction / rolled the wheel — gates the nav chime. */
internal object NavInput { @Volatile var lastUserMoveAt = 0L }

@Composable
private fun Dashboard() {
    val ctx = LocalContext.current

    val lifecycleOwner = LocalLifecycleOwner.current
    var clock by remember { mutableStateOf("") }
    // Network, live: the system tells us the moment the default network changes (no polling
    // gap). onlineEpoch counts each arrival at CONNECTED; the media and weather loops are keyed
    // on it, so they fetch at once instead of waiting out a backoff. The bump waits ~2 s and
    // needs the link still up then: a flapping link (or offline -> limited) would otherwise
    // restart the loads on every step and defeat their backoff. The label updates at once.
    var net by remember { mutableStateOf(netStatus(ctx)) }
    var onlineEpoch by remember { mutableStateOf(0) }
    val netScope = rememberCoroutineScope()
    var epochJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val setNet: (NetStatus) -> Unit = { s ->
        if (s == NetStatus.CONNECTED && net != NetStatus.CONNECTED) {
            epochJob?.cancel()
            epochJob = netScope.launch { delay(2000); if (net == NetStatus.CONNECTED) onlineEpoch++ }
        }
        net = s
    }
    DisposableEffect(ctx) {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: android.net.Network, caps: NetworkCapabilities) = setNet(netStatus(caps))
            override fun onLost(n: android.net.Network) = setNet(NetStatus.DISCONNECTED)
        }
        runCatching { cm?.registerDefaultNetworkCallback(cb, android.os.Handler(android.os.Looper.getMainLooper())) }
        onDispose { runCatching { cm?.unregisterNetworkCallback(cb) } }
    }
    // C1: clock ticking (and a slow network backstop, should a callback ever be missed) only
    // while the launcher is actually in front.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            setNet(withContext(Dispatchers.IO) { netStatus(ctx) }) // back in front / woken up: re-read now
            // respects the system 12/24h setting and locale instead of hardcoding HH:mm
            val fmt = android.text.format.DateFormat.getTimeFormat(ctx)
            launch { while (true) { clock = fmt.format(Date()); delay(1000) } }
            while (true) { delay(15_000); setNet(withContext(Dispatchers.IO) { netStatus(ctx) }) }
        }
    }
    // null until DataStore has been read, so nothing runs twice with default settings
    val uiFlow = remember(ctx) { UiPrefs.uiSettingsFlow(ctx) }
    val uiOrNull by uiFlow.collectAsState(initial = null)
    val ui = uiOrNull ?: UiSettings()

    var weather by remember { mutableStateOf(WeatherState()) }
    val unit = uiOrNull?.tempUnit
    // restarted when the network comes back (onlineEpoch): a stale or missing forecast is
    // fetched right away instead of after the current retry delay
    LaunchedEffect(lifecycleOwner, unit, onlineEpoch) {
        if (unit == null) return@LaunchedEffect // wait for the real setting: no double fetch at startup
        if (DEMO_WEATHER) {
            val demo = listOf(WeatherState(Weather.CLEAR, 21))
            var i = 0
            while (true) { weather = demo[i % demo.size]; i++; delay(6000) }
        }
        // cold start: the last good result from disk (read on IO) shows before the network answers
        if (weather.tempC == null) WeatherClient.cached(ctx)?.let {
            val now = System.currentTimeMillis()
            weather = if (weatherFresh(it, unit, now)) it else it.asStale(now)
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // refresh every 30 min while visible; returning to Home (or waking up) only refetches
            // if stale, and what is on screen stays, marked stale, until a fetch succeeds
            var retryMs = WEATHER_RETRY_MIN_MS
            while (true) {
                val now = System.currentTimeMillis()
                var failed = false
                if (weather.tempC == null || !weatherFresh(weather, unit, now)) {
                    if (weather.tempC != null) weather = weather.asStale(now) // also re-trims past hours on each retry
                    val got = WeatherClient.fetch(ctx, unit == "F")
                    if (got != null) weather = got else failed = true // a failure never clears good data
                }
                // offline / failed fetch: back off 1 -> 2 -> 4 -> ... capped at 10 min
                if (failed) {
                    delay(retryMs)
                    retryMs = (retryMs * 2).coerceAtMost(WEATHER_RETRY_MAX_MS)
                } else {
                    retryMs = WEATHER_RETRY_MIN_MS
                    // coerceIn: a clock that jumped (NTP after boot) must not stretch or zero the wait
                    delay((WEATHER_EVERY_MS - (System.currentTimeMillis() - weather.fetchedAt)).coerceIn(60_000L, WEATHER_EVERY_MS))
                }
            }
        }
    }

    // C3: reload the dock when apps are installed / removed / updated.
    var appsVersion by remember { mutableStateOf(0) }
    DisposableEffect(ctx) {
        val la = ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? android.content.pm.LauncherApps
        val cb = object : android.content.pm.LauncherApps.Callback() {
            override fun onPackageAdded(packageName: String?, user: android.os.UserHandle?) { appsVersion++ }
            override fun onPackageRemoved(packageName: String?, user: android.os.UserHandle?) { appsVersion++ }
            override fun onPackageChanged(packageName: String?, user: android.os.UserHandle?) { appsVersion++ }
            override fun onPackagesAvailable(p: Array<out String>?, user: android.os.UserHandle?, replacing: Boolean) { appsVersion++ }
            override fun onPackagesUnavailable(p: Array<out String>?, user: android.os.UserHandle?, replacing: Boolean) { appsVersion++ }
        }
        runCatching { la?.registerCallback(cb, android.os.Handler(android.os.Looper.getMainLooper())) }
        onDispose { runCatching { la?.unregisterCallback(cb) } }
    }
    val apps by produceState(initialValue = emptyList<AppInfo>(), appsVersion) {
        value = withContext(Dispatchers.IO) { loadApps(ctx) }
        StartupTrace.mark("apps loaded (${value.size})")
    }

    // Continue Watching: (re)load every time Home is resumed (return from an app) and every
    // 5 min while it stays in front (#3); paused while another app is in front (C1).
    // refreshKey forces an immediate reload (after a card action).
    var media by remember { mutableStateOf(emptyList<MediaItem>()) }
    var configured by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableStateOf(0) }
    var restoreAfterRefresh by remember { mutableStateOf(false) }
    var cacheTried by remember { mutableStateOf(false) }
    // counts applied loads: the focus restore keys on it, so it runs even when a refresh
    // returns a list equal to the current one (LaunchedEffect(media) would not rerun then)
    var mediaLoads by remember { mutableStateOf(0) }
    // load generations: the periodic loop, a network return and a refreshKey bump can overlap,
    // and an older load finishing last must not bring back a card that was just removed. A
    // result is applied only if no load that started later has been applied already (so a
    // newer load that gets cancelled doesn't strand the older one's result either).
    // [last started, last applied, newest load a pending focus restore must wait for]; main thread only
    val mediaGen = remember { intArrayOf(0, 0, 0) }
    /** One load; false when a server in use could not be reached. */
    val reloadMedia: suspend () -> Boolean = {
        val gen = ++mediaGen[0]
        val load = MediaRepository.loadHome(ctx)
        if (gen > mediaGen[1]) {
            mediaGen[1] = gen
            configured = MediaRepository.isConfigured(ctx)
            // A failed load is incomplete (offline, server asleep): keep the cards already on
            // screen rather than drop titles; they are replaced by the next complete load.
            if (!load.failed || media.isEmpty()) media = load.items
            else if (gen > mediaGen[2]) restoreAfterRefresh = false // nothing changed: focus is still where it was
            if (!load.failed) MediaCache.write(ctx, load.items)
            mediaLoads++
            StartupTrace.mark("media loaded (${media.size}${if (load.failed) ", a server failed" else ""})")
        }
        !load.failed
    }
    // restarted when the network comes back (onlineEpoch): reload at once
    LaunchedEffect(lifecycleOwner, onlineEpoch) {
        if (!cacheTried) {
            cacheTried = true
            // cold start: the last complete Home from disk shows before the network answers
            configured = MediaRepository.isConfigured(ctx)
            MediaCache.read(ctx)?.let { if (media.isEmpty()) media = it }
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // every 5 min while in front; after a failure retry soon (10 s, 20 s, 40 s ... 5 min)
            var retryMs = MEDIA_RETRY_MIN_MS
            while (true) {
                if (reloadMedia()) { retryMs = MEDIA_RETRY_MIN_MS; delay(MEDIA_EVERY_MS) }
                else { delay(retryMs); retryMs = (retryMs * 2).coerceAtMost(MEDIA_EVERY_MS) }
            }
        }
    }
    LaunchedEffect(refreshKey) { if (refreshKey > 0) reloadMedia() }
    // Easy link: servers configured in LumenPlay but missing here are imported once per
    // start, in the background (IO); the rail reloads only if something was imported.
    LaunchedEffect(Unit) {
        delay(1500) // let the first frame / first media load go first
        if (com.ribin.lumentv.demo.DemoMode.active) return@LaunchedEffect
        if (LumenPlayLink.sync(ctx)) refreshKey++
    }
    val visibleApps = remember(apps, ui.hiddenApps, ui.appOrder) {
        orderApps(apps, ui.appOrder, ui.hiddenApps)
    }

    // written on every focus move: held as a State and read only inside AmbientGlow's draw,
    // so a D-pad step redraws the glow layer instead of recomposing the whole dashboard
    val ambient = remember { mutableStateOf(DEFAULT_AMBIENT) }
    val ambientColor = remember { { ambient.value } }
    val firstPoster = remember { FocusRequester() }
    val navEntry = remember { FocusRequester() } // the dock's first app: Left from the weather / empty page
    val toNav: () -> Unit = { runCatching { navEntry.requestFocus() } }
    val navSound = rememberNavSound(ui.navSound, navSoundVolume(ui.navSoundLevel)) // shared chime for carousel + dock moves
    // Focus the rail's first item when the content kind changes (empty connect-card <-> posters),
    // NOT on every resume — so returning from an app keeps the last focus.
    // Logo intro plays once per fresh open (survives resume, so not on return-from-app).
    var showIntro by remember { mutableStateOf(true) }
    // The dashboard isn't composed until the logo has risen: composing posters/weather/dock
    // during the rise stalled the main thread and stretched a 0.76 s animation to 2-3 s on
    // the stick. Content composes during the brief hold, hidden by the opaque overlay.
    var introRisen by remember { mutableStateOf(false) }
    val contentShown = introRisen || !showIntro
    // Was focus in the rail? (C7: when the rail comes back after a transient fetch error,
    // only pull focus to it if the user was there — never yank them off the dock.)
    var railFocused by remember { mutableStateOf(true) }
    var initialFocusDone by remember { mutableStateOf(false) }
    var updatePrompt by remember { mutableStateOf<String?>(null) } // version on offer, while the prompt is open
    // While the user is in the rail, follow it both ways: posters -> empty page (the last card
    // went: its button holds firstPoster) and empty page -> posters.
    LaunchedEffect(media.isEmpty(), contentShown) {
        if (contentShown && updatePrompt == null && (!initialFocusDone || railFocused)) {
            if (runCatching { firstPoster.requestFocus() }.isSuccess && media.isNotEmpty()) initialFocusDone = true
        }
    }

    // dock edit mode (press-and-hold a dock app to enter)
    var editMode by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val moveApp: (AppInfo, Boolean) -> Unit = { app, up ->
        scope.launch {
            if (UiPrefs.read(ctx).appOrder.isEmpty()) UiPrefs.setAppOrder(ctx, visibleApps.map { it.packageName })
            UiPrefs.moveApp(ctx, app.packageName, up)
        }
    }
    val toggleHide: (AppInfo) -> Unit = { app -> scope.launch { UiPrefs.toggleHidden(ctx, app.packageName) } }
    val openSettings = { runCatching { ctx.startActivity(Intent(ctx, SettingsActivity::class.java)) }; Unit }

    // As a HOME launcher, Back should never exit; in edit mode it just leaves edit mode.
    BackHandler(enabled = true) { if (editMode) editMode = false }

    // In-app updater: a quiet check shortly after each start (and when the network comes back,
    // if it hasn't succeeded yet), then every few hours while Home is in front.
    val update by Updater.state.collectAsState()
    LaunchedEffect(lifecycleOwner, onlineEpoch) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(8_000) // let startup finish first
            while (true) { Updater.autoCheck(ctx); delay(UPDATE_POLL_MS) }
        }
    }

    // long-press a Continue Watching card -> options menu
    var menuItem by remember { mutableStateOf<MediaItem?>(null) }
    val cardFocus = remember { FocusRequester() } // the rail's currently focused card
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) { if (notice != null) { delay(3200); notice = null } }
    // keyed on every applied load, and only once a load started after the card action has
    // landed (an older one in flight still shows the removed card)
    LaunchedEffect(mediaLoads) {
        if (restoreAfterRefresh && mediaGen[1] > mediaGen[2]) {
            restoreAfterRefresh = false
            delay(60) // let the rail lay out the refreshed items
            // the card is gone and the rail with it (last card removed): the empty page's button
            if (runCatching { cardFocus.requestFocus() }.isFailure) runCatching { firstPoster.requestFocus() }
        }
    }
    val closeMenu = {
        menuItem = null
        scope.launch { delay(30); runCatching { cardFocus.requestFocus() } }
        Unit
    }
    val onMenuAction: (MediaItem, CardAction) -> Unit = { item, action ->
        closeMenu() // also puts focus back on the card
        when (action) {
            CardAction.PLAY -> launchMedia(ctx, item)
            CardAction.OPEN_APP -> openOwnerApp(ctx, item)
            CardAction.MARK_WATCHED, CardAction.REMOVE -> scope.launch {
                val ok = if (action == CardAction.MARK_WATCHED) MediaActions.markWatched(ctx, item)
                    else MediaActions.remove(ctx, item)
                notice = when {
                    !ok -> "Couldn't reach ${item.source} — try again"
                    action == CardAction.MARK_WATCHED -> "Marked “${item.title}” as watched"
                    item.isNew -> "Hid “${item.title}” from Home"
                    else -> "Removed “${item.title}” from Continue Watching"
                }
                restoreAfterRefresh = true
                mediaGen[2] = mediaGen[0] // the refresh below starts after this
                refreshKey++
            }
        }
    }
    // registered after the HOME handler, so it wins while the menu is open
    BackHandler(enabled = menuItem != null) { closeMenu() }

    // long-press a dock app -> its menu (Open / Move / Hide / App info / Uninstall), see AppMenu.kt
    val appMenu = rememberAppMenu(
        visibleApps, onMove = { editMode = true }, onReload = { appsVersion++ }, onNotice = { notice = it },
        onFocusLost = { if (runCatching { cardFocus.requestFocus() }.isFailure) runCatching { firstPoster.requestFocus() } },
    )
    // Home pressed while Home is already in front: overlays close, and focusing the first card
    // also scrolls the page back to its very top (MasonryGrid's bring-into-view rule)
    HomeResetEffect {
        editMode = false; menuItem = null; appMenu.dismiss(); updatePrompt = null
        HomeStatusUi.panelOpen = false // the notifications panel too (focus goes to the first card below)
        delay(30)
        runCatching { firstPoster.requestFocus() }
    }
    // New version found -> offer it once in the corner. It takes focus, so it waits until nothing
    // else is open and the remote has been still for a moment. "Later" is remembered per version;
    // the chip under the clock stays as the way back.
    val offered = (update as? Updater.State.Available)?.release?.versionName
    var promptedFor by remember { mutableStateOf<String?>(null) } // shown since start, however it was closed
    val promptBlocked = showIntro || editMode || menuItem != null || appMenu.app != null ||
        HomeStatusUi.panelOpen || restoreAfterRefresh
    LaunchedEffect(offered, promptBlocked) {
        if (offered == null || promptBlocked || offered == promptedFor) return@LaunchedEffect
        if (UiPrefs.snoozedUpdate(ctx) == offered) return@LaunchedEffect
        while (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
            android.os.SystemClock.uptimeMillis() - NavInput.lastUserMoveAt < PROMPT_IDLE_MS
        ) delay(500)
        promptedFor = offered
        updatePrompt = offered
    }
    val closePrompt = {
        updatePrompt = null
        scope.launch {
            delay(30)
            if (runCatching { cardFocus.requestFocus() }.isFailure) runCatching { firstPoster.requestFocus() }
        }
        Unit
    }
    BootLaunchEffect() // optional "open at startup" app, once per boot
    ShimmerClockDriver() // one clock for every poster loading shimmer (AmbientClock.kt)

    // Design on a fixed 960x540 dp canvas, then scale it to fit any TV
    // (720p..8K, any density). Keeps proportions identical everywhere.
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color(0xFF05070D)),
        contentAlignment = Alignment.Center,
    ) {
      val scale = minOf(maxWidth / DESIGN_W, maxHeight / DESIGN_H)
      if (contentShown) Box(
        Modifier
            .size(DESIGN_W, DESIGN_H)
            .graphicsLayer { scaleX = scale; scaleY = scale },
      ) {
        // Each animated background gets its OWN layer: their ~25 fps redraws then re-record only
        // themselves, not the whole dashboard (cards, text) that shares the parent layer.
        AmbientGlow(ambientColor, Modifier.fillMaxSize().graphicsLayer())
        if (ui.weatherEffects) WeatherBackground(weather.weather, weather.isDay, Modifier.fillMaxSize().graphicsLayer())

        // Everything in front of the animated background lives in ONE cached GPU layer. The
        // background repaints ~25×/s; without this each of those frames re-issued every card,
        // text and icon. Now the foreground is re-rendered only when it actually changes
        // (focus moves, images arriving), and background frames just composite the texture.
        Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }) {

        // header: just the time (weather lives in the strip below)
        val statusText = if (ui.showClock) clock else ""
        Row(
            Modifier.align(Alignment.TopEnd).padding(end = 36.dp, top = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HeaderBell() // notification count; nothing when there are none (NotificationsPanel.kt)
            HeaderSleep() // sleep timer; only while Power controls are on (SleepChip.kt)
            if (statusText.isNotEmpty()) {
                // soft drop shadow keeps the clock/weather legible over a bright
                // background (e.g. the night moon) — no boxed scrim behind it.
                Txt(statusText, Color(0xFFEEF1F6), 15.sp, FontWeight.Medium,
                    shadow = Shadow(Color.Black.copy(alpha = 0.85f), Offset(0f, 1f), 10f))
            }
            NetLabel(net)
            WifiIcon(net, Modifier.size(15.dp))
        }
        // subtle "update available" chip under the clock (reachable with D-pad Up)
        val showUpdate = update is Updater.State.Available || update is Updater.State.Downloading ||
            update is Updater.State.Installing || update is Updater.State.NeedsPermission ||
            (update is Updater.State.Failed && (update as Updater.State.Failed).release != null)
        if (showUpdate) {
            UpdateChip(
                Updater.describe(update),
                onClick = { scope.launch { Updater.primaryAction(ctx) } },
                onFocus = { railFocused = false; navSound() },
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 36.dp, top = 50.dp),
            )
        }

        // Masonry grid of big cards (max 3 per row). The layer spans the whole screen so a
        // focused card's glow is never clipped; the weather strip heads the same scrolling page.
        if (media.isNotEmpty()) {
            MasonryGrid(
                media, firstPoster, cardFocus,
                Modifier.align(Alignment.TopStart).fillMaxSize(),
                onLongPress = { menuItem = it },
                onFocusItem = { railFocused = true },
                onAmbient = { ambient.value = it },
                onMove = navSound,
                header = { WeatherHeader(ui.showWeather, weather, ctx, { railFocused = false; navSound() }, cardFocus, firstPoster, toNav) },
            )
        } else {
            // the page's focus target is its button (firstPoster), so focus always lands somewhere
            // and Left reaches the dock even with nothing loaded
            EmptyState(
                configured, net, firstPoster,
                onAction = { if (configured) refreshKey++ else openSettings() },
                onFocused = { railFocused = true; navSound() },
                onLeft = toNav,
                modifier = Modifier.align(Alignment.TopStart).padding(start = 70.dp, top = 150.dp),
            )
            Box(Modifier.align(Alignment.TopStart).fillMaxWidth().height(GRID_TOP)) {
                WeatherHeader(ui.showWeather, weather, ctx, { railFocused = false; navSound() }, cardFocus, firstPoster, toNav)
            }
        }

        notice?.let {
            Txt(
                it, Color(0xFFBFD0EA), 12.sp, FontWeight.Medium,
                Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp),
            )
        }
        if (editMode) {
            Txt(
                "Editing apps   ·   ▲ ▼ reorder    OK hide    Back done",
                Color(0xFFBFD0EA), 12.sp, FontWeight.Medium,
                Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp),
            )
        }
        // Left navigation: Dock-style icon stack; the focused icon magnifies with its neighbours.
        SideNav(
            apps = visibleApps,
            editMode = editMode,
            onFocusColor = { ambient.value = it; railFocused = false },
            onLaunch = { app -> runCatching { ctx.startActivity(app.launch) } },
            appMenu = appMenu,
            onMove = moveApp,
            onToggleHide = toggleHide,
            onExitEdit = { editMode = false },
            onOpenSettings = openSettings,
            entry = navEntry,
            onNav = { railFocused = false; navSound() },
            // Right / Back leave the panel to the card the user came from (or the first one)
            onLeave = {
                if (runCatching { cardFocus.requestFocus() }.isFailure) runCatching { firstPoster.requestFocus() }
            },
        )
        // now-playing pill under the clock + the notifications panel (overlays; NowPlaying.kt)
        HomeStatus(ui, belowChip = showUpdate, cardFocus, firstPoster, onFocused = { railFocused = false; navSound() })
        menuItem?.let { CardMenu(it, onAction = onMenuAction, onDismiss = closeMenu) }
        AppMenu(appMenu)
        updatePrompt?.let { version ->
            UpdatePrompt(
                version,
                onFocused = { railFocused = false; navSound() },
                onInstall = {
                    closePrompt() // progress and errors show in the chip under the clock
                    scope.launch {
                        Updater.primaryAction(ctx)
                        // not allowed to install yet: go straight to the system switch
                        if (Updater.state.value is Updater.State.NeedsPermission) Updater.primaryAction(ctx)
                    }
                },
                onLater = {
                    closePrompt()
                    scope.launch { UiPrefs.setSnoozedUpdate(ctx, version) }
                },
            )
        }
        } // cached foreground layer
      }
      if (showIntro) LogoIntro(
          onRisen = { introRisen = true },
          onDone = { showIntro = false; StartupTrace.mark("intro done") },
      )
      BootLaunchHint()
      LaunchedEffect(Unit) { StartupTrace.mark("first composition") }
    }
}

/** Brand intro: logo rises up + fades in with a soft glow (echoes ribinroy.com's GSAP reveal), then dissolves. */
@Composable
private fun BoxScope.LogoIntro(onRisen: () -> Unit, onDone: () -> Unit) {
    // power3.out-style strong ease-out, matching the site's hero reveal
    val power3Out = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
    val rise = remember { Animatable(0f) }
    var fadeOut by remember { mutableStateOf(false) }
    val overlayAlpha by animateFloatAsState(
        targetValue = if (fadeOut) 0f else 1f,
        animationSpec = tween(420, easing = LinearEasing),
        finishedListener = { if (fadeOut) onDone() },
        label = "introOut",
    )
    val tr = rememberInfiniteTransition(label = "introGlow")
    val pulse by tr.animateFloat(
        1f, 1.14f, infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Reverse), label = "glow",
    )
    LaunchedEffect(Unit) {
        StartupTrace.mark("intro rise start")
        // one clock for the whole build-up; each tile eases on its own slice of it
        rise.animateTo(1f, tween(INTRO_MS, easing = LinearEasing))
        StartupTrace.mark("intro rise end")
        onRisen()
        delay(360)
        fadeOut = true
    }
    Box(
        Modifier.matchParentSize().graphicsLayer { alpha = overlayAlpha }.background(Color(0xFF05070D)),
        contentAlignment = Alignment.Center,
    ) {
        // soft breathing glow behind the mark
        Box(
            Modifier.size(240.dp).graphicsLayer {
                alpha = power3Out.transform(rise.value.coerceIn(0f, 1f)) * 0.9f; scaleX = pulse; scaleY = pulse
            }.background(
                Brush.radialGradient(listOf(Color(0x335C8DE0), Color(0x120A1830), Color.Transparent)),
                CircleShape,
            ),
        )
        // the Masonry mark builds itself: tiles drop in as the grid fills, then the hero card
        // lands, its glow blooms and one streak of light crosses it (all read in draw only)
        androidx.compose.foundation.Canvas(Modifier.size(96.dp, 89.dp)) { drawIntroMark(rise.value, power3Out) }
    }
}

private const val INTRO_MS = 1000
private const val UPDATE_POLL_MS = 30 * 60 * 1000L // Updater.autoCheck decides if one is due
private val PLACEHOLDER_GREY = androidx.compose.ui.graphics.ColorFilter.colorMatrix(
    androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0f) },
)
/** Dark base every card's colour fill is blended onto (keeps cards opaque). */
private val CARD_BASE = Color(0xFF0B0E16)

/** Tiles of the Masonry mark in its 108-unit grid, in the order they appear: (x, y, w, h, alpha). */
private val INTRO_TILES = listOf(
    floatArrayOf(66f, 27f, 18f, 32f, 0.88f),
    floatArrayOf(24f, 55f, 18f, 27f, 0.52f),
    floatArrayOf(45f, 55f, 18f, 18f, 0.70f),
    floatArrayOf(66f, 62f, 18f, 20f, 0.38f),
)
private val INTRO_SPECTRUM = listOf(Color(0xFFFFB35C), Color(0xFF9B7BFF), Color(0xFF38D0E6))

/** Local 0..1 progress of a slice [start, start + len] of the intro clock, eased. */
private fun slice(t: Float, start: Float, len: Float, ease: androidx.compose.animation.core.Easing) =
    ease.transform(((t - start) / len).coerceIn(0f, 1f))

/**
 * The animated Masonry mark (same geometry as drawable/lumentv_mark: the 108-unit grid,
 * cropped to x 21..87, y 24..85). [t] runs 0..1 over [INTRO_MS].
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawIntroMark(
    t: Float, ease: androidx.compose.animation.core.Easing,
) {
    val u = size.width / 66f
    fun x(v: Float) = (v - 21f) * u
    fun y(v: Float) = (v - 24f) * u
    val drop = 9f * u
    // 1) the four tiles, staggered 80 ms apart, each easing in over 420 ms
    INTRO_TILES.forEachIndexed { i, (tx, ty, tw, th, a) ->
        val p = slice(t, 0.08f * i, 0.42f, ease)
        if (p <= 0f) return@forEachIndexed
        val sc = 0.86f + 0.14f * p
        val cx = x(tx + tw / 2); val cy = y(ty + th / 2) - (1f - p) * drop
        val w = tw * u * sc; val h = th * u * sc
        drawRoundRect(
            Color.White.copy(alpha = a * p),
            topLeft = Offset(cx - w / 2, cy - h / 2), size = Size(w, h),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.5f * u * sc),
        )
    }
    // 2) the hero card lands last, with its glow and rim
    val hp = slice(t, 0.30f, 0.50f, ease)
    if (hp > 0f) {
        val sc = 0.9f + 0.1f * hp
        val cx = x(24f + 39f / 2); val cy = y(27f + 25f / 2) - (1f - hp) * drop
        val w = 39f * u * sc; val h = 25f * u * sc
        val tl = Offset(cx - w / 2, cy - h / 2)
        val brush = Brush.linearGradient(INTRO_SPECTRUM, start = tl, end = Offset(tl.x + w, tl.y + h))
        val r = androidx.compose.ui.geometry.CornerRadius(5f * u * sc)
        val bloom = slice(t, 0.55f, 0.45f, ease)
        val g = 3f * u * (1f + 0.6f * bloom)
        drawRoundRect(brush, Offset(tl.x - g, tl.y - g), Size(w + 2 * g, h + 2 * g), androidx.compose.ui.geometry.CornerRadius(r.x + g), alpha = 0.28f * bloom)
        drawRoundRect(brush, tl, Size(w, h), r, alpha = hp)
        drawRoundRect(Color.White.copy(alpha = 0.95f * hp), tl, Size(w, h), r, style = androidx.compose.ui.graphics.drawscope.Stroke(1.6f * u))
        // 3) one streak of light across the hero card
        val sweep = slice(t, 0.62f, 0.34f, androidx.compose.animation.core.LinearEasing)
        if (sweep in 0.001f..0.999f) {
            val path = androidx.compose.ui.graphics.Path().apply {
                addRoundRect(androidx.compose.ui.geometry.RoundRect(tl.x, tl.y, tl.x + w, tl.y + h, r))
            }
            clipPath(path) {
                val bx = tl.x - w * 0.4f + (w * 1.8f) * sweep
                drawRect(
                    Brush.linearGradient(
                        0f to Color.Transparent, 0.5f to Color.White.copy(alpha = 0.55f), 1f to Color.Transparent,
                        start = Offset(bx - w * 0.22f, tl.y), end = Offset(bx + w * 0.22f, tl.y + h * 0.4f),
                    ),
                    topLeft = tl, size = Size(w, h),
                )
            }
        }
    }
}

@Composable
private fun EmptyState(
    configured: Boolean, net: NetStatus, focus: FocusRequester,
    onAction: () -> Unit, onFocused: () -> Unit, onLeft: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // re-evaluate on each :00 / :30 so the greeting flips without a restart
    var greet by remember { mutableStateOf(greeting()) }
    LaunchedEffect(Unit) {
        while (true) {
            greet = greeting()
            delay(msUntilNextHalfHour())
        }
    }
    Column(modifier) {
        Txt(greet, Color.White, 40.sp, FontWeight.ExtraBold)
        Spacer(Modifier.height(10.dp))
        // configured but nothing came back -> offline, or the server is asleep (#9)
        val hint = when {
            !configured -> "Connect Plex or Jellyfin in Settings"
            net == NetStatus.DISCONNECTED -> "No network — your library loads as soon as Wi-Fi is back"
            else -> "Can't reach your library — retrying…"
        }
        Txt(hint, Color(0xFFAEB6C4), 14.sp, FontWeight.Medium)
        Spacer(Modifier.height(18.dp))
        PageButton(
            if (configured) "Try again" else "Open Settings", focus,
            onClick = onAction, onFocused = onFocused, onLeft = onLeft,
        )
    }
}

/** A pill button on the page (empty state): OK acts, Left goes on to the dock. */
@Composable
private fun PageButton(text: String, focus: FocusRequester, onClick: () -> Unit, onFocused: () -> Unit, onLeft: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    var downAt by remember { mutableStateOf(-1L) }
    val shape = RoundedCornerShape(50)
    Box(
        Modifier
            .focusRequester(focus)
            .onFocusChanged { if (it.isFocused && !focused) onFocused(); focused = it.isFocused }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                when {
                    isSelectKey(ev.keyCode) -> handleSelectKey(ev, downAt, { downAt = it }, onClick, onClick)
                    ev.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { if (ev.action == android.view.KeyEvent.ACTION_DOWN) onLeft(); true }
                    else -> false
                }
            }
            .focusable()
            .background(if (focused) Color.White.copy(0.92f) else Color.White.copy(0.08f), shape)
            .border(1.dp, Color.White.copy(if (focused) 0f else 0.16f), shape)
            .padding(horizontal = 16.dp, vertical = 7.dp),
    ) {
        Txt(text, if (focused) Color(0xFF0A0E16) else Color(0xFFCFE0FF), 12.sp, FontWeight.SemiBold, maxLines = 1)
    }
}

/**
 * Next to the Wi-Fi icon while there is no (working) connection. A network that is up but
 * not yet validated reads "Connecting…" for its first seconds (normal right after waking),
 * then "No internet" if it stays that way.
 */
@Composable
private fun NetLabel(net: NetStatus) {
    var limitedLong by remember { mutableStateOf(false) }
    LaunchedEffect(net) {
        limitedLong = false
        if (net == NetStatus.ATTENTION) { delay(10_000); limitedLong = true }
    }
    val (text, color) = when (net) {
        NetStatus.CONNECTED -> return
        NetStatus.DISCONNECTED -> "Wi-Fi not connected" to Color(0xFFFFB0A8)
        NetStatus.ATTENTION -> (if (limitedLong) "No internet" else "Connecting…") to Color(0xFFE7C27A)
    }
    Txt(text, color, 11.sp, FontWeight.SemiBold, maxLines = 1, shadow = Shadow(Color.Black.copy(alpha = 0.85f), Offset(0f, 1f), 10f))
}

@Composable
/** Shared navigation chime (calm bell, long smooth fade). Returns a play() callback. */
private fun rememberNavSound(enabled: Boolean, volume: Float): () -> Unit {
    val ctx = LocalContext.current
    // read live inside the stable callback, so Settings changes apply without re-creating it
    val enabledNow by androidx.compose.runtime.rememberUpdatedState(enabled)
    val volumeNow by androidx.compose.runtime.rememberUpdatedState(volume)
    val pool = remember {
        // 4 streams so quick moves let the long tails overlap instead of cutting off
        SoundPool.Builder().setMaxStreams(4).setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
        ).build()
    }
    val id = remember { pool.load(ctx, R.raw.nav_move, 1) }
    DisposableEffect(Unit) { onDispose { pool.release() } }
    // Only chime when focus moved because the USER pressed a direction just now — never for
    // programmatic focus (logo intro / launch, list loading, returning from an app).
    return remember {
        {
            if (enabledNow && android.os.SystemClock.uptimeMillis() - NavInput.lastUserMoveAt < 400L) {
                runCatching { pool.play(id, volumeNow, volumeNow, 1, 0, 1f) }
            }
            Unit
        }
    }
}

// ---- Masonry grid geometry (dp on the 960x540 canvas) ----
// The grid layer covers the whole screen (so a focused card's glow is never clipped);
// the cards sit inside it via padding and fade out under the header and at the bottom edge.
private val GRID_LEFT = 70.dp         // clear of the closed side nav
private val GRID_RIGHT = 40.dp
private val GRID_GAP = 16.dp          // between columns and between cards
private val GRID_TOP = 104.dp         // the grid layer starts under the weather strip (clips there)
private val GRID_PAD_TOP = 46.dp      // first row at 150 dp; room for the focused card's glow above it
private val GRID_FADE_START = 378.dp  // cards begin to fade here...
private val GRID_FADE_END = 428.dp    // ...and are gone at the bottom edge
private val CARD_HERO = 300.dp // the first title, two columns wide
private val CARD_TALL = 250.dp
private val CARD_MID = 200.dp
private val CARD_SMALL = 150.dp
private const val GRID_COLS = 3

/**
 * Card heights per column, repeating every two rows, so neighbouring columns are staggered
 * (tall/small, small/tall, mid/mid) while every column totals the same height per two rows.
 */
private fun cardHeight(col: Int, row: Int) = when (col) {
    0 -> if (row % 2 == 0) CARD_TALL else CARD_SMALL
    1 -> if (row % 2 == 0) CARD_SMALL else CARD_TALL
    else -> CARD_MID
}

/**
 * Masonry placement for items 1 until [count] (item 0 is the two-column hero): each card goes
 * to the column whose bottom is currently highest (leftmost on a tie), taking that column's
 * next height from [cardHeight]. Returns per column the (item index, card height) list.
 */
internal fun masonryColumns(count: Int): List<List<Pair<Int, androidx.compose.ui.unit.Dp>>> {
    val gap = GRID_GAP.value
    // columns 0 and 1 begin under the hero; column 2 beside it
    val bottom = floatArrayOf(CARD_HERO.value + gap, CARD_HERO.value + gap, 0f)
    val cols = List(GRID_COLS) { mutableListOf<Pair<Int, androidx.compose.ui.unit.Dp>>() }
    for (i in 1 until count) {
        var c = 0
        for (k in 1 until GRID_COLS) if (bottom[k] < bottom[c] - 0.5f) c = k
        val h = cardHeight(c, cols[c].size)
        cols[c] += i to h
        bottom[c] += h.value + gap
    }
    return cols
}

/** The weather strip at the head of the page (scrolls with the cards). */
@Composable
private fun WeatherHeader(
    show: Boolean, weather: WeatherState, ctx: android.content.Context,
    onFocused: () -> Unit, cardFocus: FocusRequester, firstPoster: FocusRequester, onLeft: () -> Unit,
) {
    if (!show || weather.tempC == null) return
    WeatherBand(
        weather,
        is24h = android.text.format.DateFormat.is24HourFormat(ctx),
        onFocused = onFocused,
        onLeave = { if (runCatching { cardFocus.requestFocus() }.isFailure) runCatching { firstPoster.requestFocus() } },
        // Up from the strip goes on to the status tray (now playing / sleep timer / bell), when it has anything
        modifier = Modifier.upToStatusTray().padding(start = GRID_LEFT, top = 28.dp).width(DESIGN_W - GRID_LEFT - 165.dp),
        onLeft = onLeft,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MasonryGrid(
    items: List<MediaItem>, firstFocus: FocusRequester, currentFocus: FocusRequester, modifier: Modifier = Modifier,
    onLongPress: (MediaItem) -> Unit, onFocusItem: (Int) -> Unit, onAmbient: (Color) -> Unit, onMove: () -> Unit,
    header: @Composable () -> Unit = {},
) {
    var focusedIndex by remember { mutableStateOf(0) }
    val scroll = androidx.compose.foundation.rememberScrollState()
    val armed = remember { booleanArrayOf(false) } // no chime on the very first focus
    val density = LocalDensity.current
    // Focus scrolling: keep the focused card fully clear of both fades, moving no more than needed.
    val spec = remember(density) {
        val top = with(density) { GRID_GAP.toPx() }
        val clearBottom = with(density) { (GRID_TOP + GRID_FADE_START - 6.dp).toPx() }
        val firstRow = with(density) { (GRID_TOP + GRID_PAD_TOP).toPx() }
        object : androidx.compose.foundation.gestures.BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val bottom = minOf(containerSize, clearBottom)
                return when {
                    // the weather strip or a top-row card: show the page from its very top
                    offset + scroll.value <= firstRow + 1f -> -scroll.value.toFloat()
                    offset < top -> offset - top
                    offset + size > bottom -> minOf(offset + size - bottom, offset - top)
                    else -> 0f
                }
            }
        }
    }
    val fadeStart = with(density) { (GRID_TOP + GRID_FADE_START).toPx() }
    val fadeEnd = with(density) { (GRID_TOP + GRID_FADE_END).toPx() }
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides spec,
    ) {
        // one page: the weather strip scrolls away with the cards (no top fade). Only the bottom
        // edge fades, as a cheap gradient overlay in the background colour.
        Column(
            modifier
                .drawWithContent {
                    drawContent()
                    drawRect(
                        Brush.verticalGradient(
                            0f to SCREEN_BG.copy(alpha = 0f), 1f to SCREEN_BG,
                            startY = fadeStart, endY = fadeEnd,
                        ),
                        topLeft = Offset(0f, fadeStart),
                        size = Size(size.width, size.height - fadeStart),
                    )
                }
                .verticalScroll(scroll),
        ) {
        Box(Modifier.fillMaxWidth().height(GRID_TOP)) { header() }
        // Hero layout: the first title spans two columns; the third column runs beside it and
        // the other two continue the masonry underneath. Items after the hero go round-robin
        // over the three columns, so focus order still reads left → right, top → bottom.
        androidx.compose.foundation.layout.BoxWithConstraints(
            Modifier.padding(start = GRID_LEFT, end = GRID_RIGHT, top = GRID_PAD_TOP, bottom = 70.dp),
        ) {
            val colW = (maxWidth - GRID_GAP * (GRID_COLS - 1)) / GRID_COLS
            @Composable
            fun Cell(index: Int, height: androidx.compose.ui.unit.Dp, width: androidx.compose.ui.unit.Dp) {
                val item = items[index]
                val isCurrent by remember(index, items.size) {
                    derivedStateOf { index == focusedIndex.coerceAtMost(items.lastIndex) }
                }
                androidx.compose.runtime.key(item.id) {
                    GridCard(
                        item, height,
                        Modifier.width(width)
                            .then(if (index == 0) Modifier.focusRequester(firstFocus) else Modifier)
                            .then(if (isCurrent) Modifier.focusRequester(currentFocus) else Modifier),
                        onFocus = {
                            if (focusedIndex != index) { if (armed[0]) onMove() }
                            armed[0] = true
                            focusedIndex = index; onFocusItem(index)
                        },
                        onAmbient = onAmbient,
                        onLongPress = { onLongPress(item) },
                    )
                }
            }
            // Real masonry: every card after the hero goes into the column that currently ends
            // highest (leftmost on a tie), so the grid fills row by row with no holes. The two
            // columns under the hero start at its bottom; the third fills beside it first.
            val placed = remember(items.size) { masonryColumns(items.size) }
            fun column(col: Int) = placed[col]

            Row(horizontalArrangement = Arrangement.spacedBy(GRID_GAP)) {
                Column(Modifier.width(colW * 2 + GRID_GAP), verticalArrangement = Arrangement.spacedBy(GRID_GAP)) {
                    Cell(0, CARD_HERO, colW * 2 + GRID_GAP)
                    Row(horizontalArrangement = Arrangement.spacedBy(GRID_GAP)) {
                        for (col in 0..1) Column(Modifier.width(colW), verticalArrangement = Arrangement.spacedBy(GRID_GAP)) {
                            column(col).forEach { (i, h) -> Cell(i, h, colW) }
                        }
                    }
                }
                Column(Modifier.width(colW), verticalArrangement = Arrangement.spacedBy(GRID_GAP)) {
                    column(2).forEach { (i, h) -> Cell(i, h, colW) }
                }
            }
        }
        }
    }
}

@Composable
private fun GridCard(
    item: MediaItem, height: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier,
    onFocus: () -> Unit, onAmbient: (Color) -> Unit, onLongPress: () -> Unit,
) {
    val ctx = LocalContext.current
    var focused by remember { mutableStateOf(false) }
    // ambient colour: the item's hint, upgraded to the artwork's dominant colour once loaded
    var cardColor by remember(item.id) { mutableStateOf(item.color) }
    val paletteScope = rememberCoroutineScope()
    var downAt by remember { mutableStateOf(-1L) }
    LaunchedEffect(focused, cardColor) { if (focused) onAmbient(cardColor) }
    val shape = RoundedCornerShape(14.dp)
    val scale by animateFloatAsState(if (focused) 1.04f else 1f, spring(dampingRatio = 0.75f, stiffness = 900f), label = "scale")
    val fa by animateFloatAsState(if (focused) 1f else 0f, tween(140), label = "rim")
    Box(
        modifier
            .fillMaxWidth().height(height)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .onFocusChanged { if (it.isFocused) { focused = true; onFocus() } else focused = false }
            // Short OK = play; hold OK >= 450 ms = options menu (timed by hand, see handleSelectKey)
            .onKeyEvent { e -> handleSelectKey(e.nativeKeyEvent, downAt, { downAt = it }, onClick = { launchMedia(ctx, item) }, onLongPress = onLongPress) }
            .focusable()
            // focused: a soft glow in the artwork's colour spreading around the card
            .then(if (focused) Modifier.shadow(26.dp, shape, clip = false, spotColor = cardColor, ambientColor = cardColor) else Modifier)
            .clip(shape)
            // OPAQUE fill (the colours pre-blended onto the dark base): a see-through card let
            // the focus shadow underneath show as a hard-edged box, and the sky's stars
            .background(Brush.linearGradient(listOf(
                cardColor.compositeOver(CARD_BASE),
                cardColor.copy(alpha = 0.45f).compositeOver(CARD_BASE),
                CARD_BASE,
            ))),
    ) {
        // wide art fills the card; the poster stands in when there's no backdrop (or it 404s)
        var url by remember(item.id) { mutableStateOf(item.backdropUrl ?: item.posterUrl) }
        var noArt by remember(item.id) { mutableStateOf(false) }
        if (url != null) {
            val request = remember(url) {
                ImageRequest.Builder(ctx).data(url).allowHardware(false) // Palette reads pixels
                    .apply { item.posterHeaders.forEach { (k, v) -> addHeader(k, v) } }
                    .build()
            }
            var loaded by remember(url) { mutableStateOf(false) }
            val reveal by animateFloatAsState(if (loaded) 1f else 0f, tween(460), label = "reveal")
            if (reveal < 1f) Shimmer(Modifier.fillMaxSize())
            AsyncImage(
                model = request,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    alpha = reveal
                    val s = 1.06f - 0.06f * reveal
                    scaleX = s; scaleY = s
                },
                onSuccess = { state ->
                    (state.result.drawable as? BitmapDrawable)?.bitmap?.let { bmp ->
                        paletteScope.launch { cardColor = withContext(Dispatchers.Default) { dominantColor(bmp, item.color) } }
                    }
                    loaded = true
                },
                onError = {
                    if (url != item.posterUrl && item.posterUrl != null) url = item.posterUrl
                    else { loaded = true; noArt = true }
                },
            )
        }
        // no artwork at all: a quiet placeholder (the faint Masonry mark) instead of an empty fill
        if (url == null || noArt) Image(
            painterResource(R.drawable.lumentv_mark), null,
            Modifier.align(Alignment.Center).size(if (height >= CARD_HERO) 64.dp else 40.dp).graphicsLayer { alpha = 0.16f },
            // black and white here: the colour belongs to the real icon, not a stand-in
            colorFilter = PLACEHOLDER_GREY,
        )
        // light bottom scrim so the name reads over any artwork
        Box(Modifier.matchParentSize().background(
            Brush.verticalGradient(
                0.0f to Color.Transparent, 0.5f to Color.Transparent,
                0.75f to Color.Black.copy(0.45f), 1.0f to Color.Black.copy(0.85f),
            ),
        ))
        // which app(s) this opens in: a tiny mark, top-right, only while highlighted
        if (fa > 0.001f) {
            val pkgs = remember(item) { item.allCopies.mapNotNull { it.launchPackage }.distinct() }
            if (pkgs.isNotEmpty()) Row(
                Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 9.dp).graphicsLayer { alpha = fa },
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) { pkgs.forEach { SourceBadge(it, size = 11.dp) } }
        }
        // recently added on a server: a small "New" tag, top-left
        if (item.isNew) Box(
            Modifier.align(Alignment.TopStart).padding(top = 9.dp, start = 9.dp)
                .background(Color(0xE6FFFFFF), RoundedCornerShape(5.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) { Txt("NEW", Color(0xFF0A0E16), 8.5.sp, FontWeight.ExtraBold, maxLines = 1) }
        // just the name and a hairline progress (none for a new, unstarted title)
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 13.dp, end = 13.dp, bottom = 11.dp)) {
            Txt(item.title, Color.White, if (height >= CARD_HERO) 20.sp else if (height >= CARD_MID) 15.sp else 13.sp, FontWeight.Bold, maxLines = 1)
            if (!item.isNew) {
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(0.16f))) {
                    Box(Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).height(1.dp).background(Color.White))
                }
            }
        }
        // focus rim: clean bright border (zoom + rim + the room's ambient glow mark focus)
        if (fa > 0.001f) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = fa }.border(1.5.dp, Color.White.copy(0.95f), shape))
        }
    }
}


internal fun isSelectKey(code: Int) = code == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
    code == android.view.KeyEvent.KEYCODE_ENTER || code == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER

/**
 * Manual OK handling: short press -> [onClick], held >= 450 ms -> [onLongPress] (fired
 * while still held, on the key-repeat / FLAG_LONG_PRESS event, or on release). Consumes
 * select keys (so the system can't grab the long press). [downAt] < 0 means the DOWN
 * didn't land on this element (e.g. the press that opened/closed a menu), so its UP is
 * ignored instead of triggering a stray click.
 */
internal fun handleSelectKey(
    ev: android.view.KeyEvent, downAt: Long, setDownAt: (Long) -> Unit,
    onClick: () -> Unit, onLongPress: () -> Unit,
): Boolean {
    if (!isSelectKey(ev.keyCode)) return false
    when (ev.action) {
        android.view.KeyEvent.ACTION_DOWN -> when {
            ev.repeatCount == 0 -> setDownAt(android.os.SystemClock.uptimeMillis())
            // still held: open the long-press action right away (no need to let go), and
            // disarm so the eventual UP doesn't also click
            downAt >= 0 && (ev.isLongPress || android.os.SystemClock.uptimeMillis() - downAt >= 450L) -> {
                setDownAt(-1L)
                onLongPress()
            }
        }
        android.view.KeyEvent.ACTION_UP -> {
            if (downAt >= 0) {
                val held = android.os.SystemClock.uptimeMillis() - downAt
                setDownAt(-1L)
                if (held >= 450L) onLongPress() else onClick()
            }
        }
    }
    return true
}

/** Open the app that owns [item] (its normal launcher entry). */
private fun openOwnerApp(ctx: Context, item: MediaItem) {
    val pkg = item.launchPackage ?: return
    val pm = ctx.packageManager
    val intent = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: return
    runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

enum class CardAction { PLAY, OPEN_APP, MARK_WATCHED, REMOVE }

/** Long-press options for a Continue Watching card: dark glass sheet, D-pad navigable. */
@Composable
private fun BoxScope.CardMenu(item: MediaItem, onAction: (MediaItem, CardAction) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val canOpenApp = remember(item.launchPackage) {
        item.launchPackage?.let { p ->
            ctx.packageManager.getLeanbackLaunchIntentForPackage(p) ?: ctx.packageManager.getLaunchIntentForPackage(p)
        } != null
    }
    val options = buildList {
        add(CardAction.PLAY to if (item.progress > 0.01f) "Resume" else "Play")
        if (canOpenApp) add(CardAction.OPEN_APP to "Open in ${item.source}")
        if (MediaActions.canMarkWatched(item)) add(CardAction.MARK_WATCHED to "Mark as watched")
        add(CardAction.REMOVE to if (item.isNew) "Hide from Home" else "Remove from Continue Watching")
    }
    // one requester per row: Up/Down are moved by hand so focus can never fall through to
    // the rail cards behind the sheet (2-D focus search would happily pick them).
    val rows = remember(options.size) { List(options.size) { FocusRequester() } }
    LaunchedEffect(Unit) { runCatching { rows[0].requestFocus() } }
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(180)) }
    // dim scrim over the dashboard
    Box(Modifier.matchParentSize().graphicsLayer { alpha = appear.value }.background(Color(0xB805070D)))
    Column(
        Modifier
            .align(Alignment.Center)
            .width(300.dp)
            .graphicsLayer {
                alpha = appear.value
                val s = 0.96f + 0.04f * appear.value
                scaleX = s; scaleY = s
            }
            .background(
                Brush.verticalGradient(listOf(Color(0xFF1A2130), Color(0xFF11161F))),
                RoundedCornerShape(18.dp),
            )
            .border(1.dp, Color.White.copy(0.14f), RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 16.dp),
    ) {
        Row(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            item.launchPackage?.let { SourceBadge(it, size = 18.dp); Spacer(Modifier.width(9.dp)) }
            Column {
                Txt(item.title, Color.White, 15.sp, FontWeight.ExtraBold, maxLines = 1)
                Txt(item.detailsLine, Color(0xFF9AA3B2), 11.sp, FontWeight.Medium, maxLines = 1)
            }
        }
        options.forEachIndexed { i, (action, label) ->
            MenuRow(
                label,
                onUp = { if (i > 0) runCatching { rows[i - 1].requestFocus() } },
                onDown = { if (i < rows.lastIndex) runCatching { rows[i + 1].requestFocus() } },
                modifier = Modifier.focusRequester(rows[i]),
                destructive = action == CardAction.REMOVE,
                onClick = { onAction(item, action) },
                onBack = onDismiss,
            )
        }
    }
}

@Composable
private fun MenuRow(
    label: String, onUp: () -> Unit, onDown: () -> Unit, modifier: Modifier, destructive: Boolean,
    onClick: () -> Unit, onBack: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var downAt by remember { mutableStateOf(-1L) }
    val shape = RoundedCornerShape(11.dp)
    val bg by animateFloatAsState(if (focused) 1f else 0f, tween(110), label = "menuRow")
    Box(
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                when {
                    isSelectKey(ev.keyCode) -> handleSelectKey(ev, downAt, { downAt = it }, onClick = onClick, onLongPress = onClick)
                    ev.action != android.view.KeyEvent.ACTION_DOWN -> false
                    ev.keyCode == android.view.KeyEvent.KEYCODE_BACK -> { onBack(); true }
                    // focus stays trapped inside the menu: every direction is handled here
                    ev.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP -> { onUp(); true }
                    ev.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN -> { onDown(); true }
                    ev.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT ||
                        ev.keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> true
                    else -> false
                }
            }
            .focusable()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.92f * bg), shape)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val fg = when {
            focused -> Color(0xFF0A0E16)
            destructive -> Color(0xFFFF9C9C)
            else -> Color(0xFFE6EAF2)
        }
        Txt(label, fg, 13.sp, FontWeight.SemiBold, maxLines = 1)
    }
}

/** Small rounded app-icon badge; renders nothing until/unless the icon is available. */
@Composable
private fun SourceBadge(pkg: String, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 13.dp) {
    val ctx = LocalContext.current
    val icon by produceState(AppIcons.peek(pkg), pkg) { value = AppIcons.badge(ctx, pkg) }
    val bmp = icon ?: return
    val shape = RoundedCornerShape(size * 0.28f)
    Box(
        modifier
            .size(size)
            .clip(shape),
    ) {
        Image(bmp, contentDescription = null, modifier = Modifier.fillMaxSize())
    }
}

/** Animated shimmer placeholder shown while poster artwork loads. */
@Composable
private fun Shimmer(modifier: Modifier = Modifier) {
    // all shimmers share one ~25 fps clock (ShimmerClock), read only in draw, and each sits in
    // its own layer: a sweep frame re-records this box, not the cached foreground layer
    DisposableEffect(Unit) {
        ShimmerClock.users.intValue++
        onDispose { ShimmerClock.users.intValue-- }
    }
    Box(
        modifier.graphicsLayer().background(Color(0xFF151A24)).drawWithCache {
            val w = size.width
            // one brush per size; the sweep just slides it along x (clamped ends stay clear)
            val brush = Brush.linearGradient(
                colors = listOf(Color.Transparent, Color.White.copy(0.1f), Color.Transparent),
                start = Offset.Zero,
                end = Offset(0.6f * w, size.height),
            )
            onDrawBehind {
                val dx = ShimmerClock.x.floatValue * w
                translate(left = dx) { drawRect(brush, topLeft = Offset(-dx, 0f), size = size) }
            }
        },
    )
}

private val NAV_ICON = 18.dp        // resting icon size
private val NAV_GAP = 7.dp
private val NAV_START = 18.dp      // nav column: left edge...
private val NAV_COL_W = 28.dp      // ...and width
/** Vertical axis of the nav icons; the top-left logo is centred on it too. */
private val NAV_AXIS = NAV_START + NAV_COL_W / 2
private val NAV_ICON_LEFT = NAV_AXIS - NAV_ICON / 2 // icons grow to the right from this edge

/** Magnification by distance from the focused icon (macOS-Dock style falloff). */
private fun navMagnify(distance: Int): Float = when (distance) {
    0 -> 2.2f
    1 -> 1.5f
    2 -> 1.15f
    else -> 1f
}

/**
 * Left navigation, like the macOS Dock turned on its side: a tight stack of small app icons
 * on the left edge. The focused icon magnifies (growing out to the right), its neighbours a
 * little less, and its name appears beside it; a slim glass shelf shows only while the nav has
 * focus. Up/Down move, OK launches, Right/Back return to the grid; holding OK opens the app's
 * menu, whose Move enters edit mode (Up/Down reorder, OK hide, Back done).
 */
@Composable
private fun BoxScope.SideNav(
    apps: List<AppInfo>,
    editMode: Boolean,
    onFocusColor: (Color) -> Unit,
    onLaunch: (AppInfo) -> Unit,
    appMenu: AppMenuState,
    onMove: (AppInfo, Boolean) -> Unit,
    onToggleHide: (AppInfo) -> Unit,
    onExitEdit: () -> Unit,
    onOpenSettings: () -> Unit,
    /** Focus target for entering the dock from elsewhere: its first row. */
    entry: FocusRequester,
    onNav: () -> Unit,
    onLeave: () -> Unit,
) {
    // index of the focused row (apps..., then Settings), -1 = focus is elsewhere
    var focusedIndex by remember { mutableStateOf(-1) }
    val active = focusedIndex >= 0 || editMode
    val shelf by animateFloatAsState(if (active) 1f else 0f, tween(220), label = "shelf")
    // one requester per row: Up/Down are moved by hand so focus never escapes into the grid
    val count = apps.size + 1
    val rows = remember(count) { List(count) { FocusRequester() } }
    val onRowFocus: (Int, Boolean) -> Unit = { i, f ->
        if (f) focusedIndex = i else if (focusedIndex == i) focusedIndex = -1
    }
    fun magnify(i: Int) = if (focusedIndex < 0) 1f else navMagnify(kotlin.math.abs(i - focusedIndex))

    Box(
        Modifier.align(Alignment.CenterStart).padding(start = NAV_ICON_LEFT - 5.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        // slim glass shelf behind the resting icons; magnified icons pop out of it
        if (shelf > 0.001f) Box(
            Modifier.matchParentSize().padding(end = 0.dp)
                .graphicsLayer { alpha = shelf },
        ) {
            val shape = RoundedCornerShape(9.dp)
            Box(
                Modifier.fillMaxHeight().width(NAV_ICON + 10.dp)
                    .clip(shape)
                    .background(Brush.verticalGradient(listOf(Color(0x40FFFFFF), Color(0x1AFFFFFF))))
                    .background(Color(0x660A0C12))
                    .border(0.5.dp, Color.White.copy(0.18f), shape),
            )
        }
        Column(
            Modifier.padding(start = 5.dp, top = 6.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(NAV_GAP),
        ) {
            apps.forEachIndexed { i, app ->
                // keyed by package: a reordered app keeps its composable, so focus moves with it
                androidx.compose.runtime.key(app.packageName) {
                    NavIcon(
                        label = app.label, magnify = magnify(i), editMode = editMode, active = active,
                        icon = { filter -> Image(app.icon, app.label, Modifier.fillMaxSize(), colorFilter = filter) },
                        modifier = Modifier.focusRequester(rows[i])
                            .then(if (i == 0) Modifier.focusRequester(entry) else Modifier)
                            // where focus returns when this app's menu closes
                            .then(if (app.packageName == appMenu.anchorPkg) Modifier.focusRequester(appMenu.anchor) else Modifier),
                        onFocus = { f -> onRowFocus(i, f); if (f) { onFocusColor(app.color); onNav() } },
                        onClick = {
                            if (editMode) {
                                // hiding drops this icon: same hand-off as the menu's Hide, focus
                                // goes to the neighbour once it is gone (AppMenu.kt)
                                appMenu.expectGone(app.packageName, apps)
                                onToggleHide(app)
                            } else onLaunch(app)
                        },
                        onLongPress = { if (!editMode) appMenu.open(app) },
                        onUp = { if (editMode) onMove(app, true) else if (i > 0) runCatching { rows[i - 1].requestFocus() } },
                        onDown = { if (editMode) onMove(app, false) else runCatching { rows[i + 1].requestFocus() } },
                        onLeave = { if (editMode) onExitEdit() else onLeave() },
                    )
                }
            }
            Box(Modifier.padding(start = 4.5.dp).width(9.dp).height(1.dp).background(Color.White.copy(0.18f)))
            NavIcon(
                label = "Launcher settings", magnify = magnify(count - 1), editMode = false, active = active,
                icon = { _ ->
                    Box(Modifier.fillMaxSize().background(Color(0xFF2A2F3A)), contentAlignment = Alignment.Center) {
                        Txt("⚙", Color.White.copy(0.85f), 9.sp * magnify(count - 1), FontWeight.Normal)
                    }
                },
                modifier = Modifier.focusRequester(rows[count - 1])
                    .then(if (count == 1) Modifier.focusRequester(entry) else Modifier), // no apps: Settings is first
                onFocus = { f -> onRowFocus(count - 1, f); if (f) onNav() },
                onClick = { if (!editMode) onOpenSettings() },
                onLongPress = {},
                onUp = { if (count > 1) runCatching { rows[count - 2].requestFocus() } },
                onDown = {},
                onLeave = { if (editMode) onExitEdit() else onLeave() },
            )
        }
    }
}

/** One dock icon: size springs with its magnification; the focused one shows its name beside it. */
@Composable
private fun NavIcon(
    label: String, magnify: Float, editMode: Boolean, active: Boolean,
    icon: @Composable (androidx.compose.ui.graphics.ColorFilter?) -> Unit,
    modifier: Modifier,
    onFocus: (Boolean) -> Unit, onClick: () -> Unit, onLongPress: () -> Unit,
    onUp: () -> Unit, onDown: () -> Unit, onLeave: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var downAt by remember { mutableStateOf(-1L) }
    val size by animateDpAsState(NAV_ICON * magnify, spring(dampingRatio = 0.72f, stiffness = 620f), label = "navSize")
    val la by animateFloatAsState(if (focused) 1f else 0f, tween(160), label = "navLabel")
    val iconShape = RoundedCornerShape(size * 0.24f)
    // at rest the dock stays quiet: greyscale and dim; colour comes back while it has focus
    val colour by animateFloatAsState(if (active) 1f else 0f, tween(260), label = "navColour")
    Row(
        modifier
            .onFocusChanged { if (it.isFocused != focused) { focused = it.isFocused; onFocus(it.isFocused) } }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                when {
                    isSelectKey(ev.keyCode) -> handleSelectKey(ev, downAt, { downAt = it }, onClick = onClick, onLongPress = onLongPress)
                    ev.action != android.view.KeyEvent.ACTION_DOWN -> false
                    ev.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP -> { onUp(); true }
                    ev.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN -> { onDown(); true }
                    ev.keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT ||
                        ev.keyCode == android.view.KeyEvent.KEYCODE_BACK -> { onLeave(); true }
                    ev.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT -> true
                    else -> false
                }
            }
            .focusable(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(size)
                // alpha per draw op (ModulateAlpha): no offscreen layer per icon
                .graphicsLayer {
                    alpha = if (magnify > 1f) 1f else 0.5f + 0.28f * colour
                    compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                }
                .clip(iconShape)
                .then(if (editMode && focused) Modifier.border(1.5.dp, Color(0xFF8FB9FF), iconShape) else Modifier),
        ) {
            // greyscale at rest as a colour filter on the bitmap itself (no saveLayer); the
            // filter is rebuilt only while the colour fades, not on every background frame
            val sat = (colour * 20f).toInt() / 20f
            val filter = remember(sat) {
                if (sat >= 1f) null
                else androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(sat) })
            }
            icon(filter)
        }
        // name tag to the right of the focused icon (like the Dock's tooltip)
        if (la > 0.001f) Row(
            Modifier.padding(start = 10.dp)
                .graphicsLayer { alpha = la; translationX = (1f - la) * -6.dp.toPx() }
                .background(Color(0xE6161A23), RoundedCornerShape(7.dp))
                .border(0.5.dp, Color.White.copy(0.16f), RoundedCornerShape(7.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(label, Color.White, 12.sp, FontWeight.SemiBold, maxLines = 1)
            if (editMode) Txt("  ▲▼", Color(0xFF8FB9FF), 9.sp, FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun UpdateChip(text: String, onClick: () -> Unit, onFocus: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    var downAt by remember { mutableStateOf(-1L) }
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .onFocusChanged { if (it.isFocused && !focused) onFocus(); focused = it.isFocused }
            .onKeyEvent { e -> handleSelectKey(e.nativeKeyEvent, downAt, { downAt = it }, onClick, onClick) }
            .focusable()
            .background(if (focused) Color.White.copy(0.92f) else Color.White.copy(0.08f), shape)
            .border(1.dp, Color.White.copy(if (focused) 0f else 0.16f), shape)
            .padding(horizontal = 12.dp, vertical = 5.dp),
    ) {
        Txt("⬆  $text", if (focused) Color(0xFF0A0E16) else Color(0xFFCFE0FF), 10.5.sp, FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun WifiIcon(status: NetStatus, modifier: Modifier = Modifier) {
    val color = when (status) {
        NetStatus.CONNECTED -> Color(0xFFEAF1FF)
        NetStatus.ATTENTION -> Color(0xFFE7B24A)
        NetStatus.DISCONNECTED -> Color(0xFF8A94A6)
    }
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val faded = status == NetStatus.DISCONNECTED
        val c = if (faded) color.copy(alpha = 0.6f) else color
        // solid signal fan, apex at bottom centre
        val apex = Offset(w * 0.5f, h * 0.80f)
        val r = w * 0.52f
        drawArc(
            color = c, startAngle = 231f, sweepAngle = 78f, useCenter = true,
            topLeft = Offset(apex.x - r, apex.y - r), size = Size(2 * r, 2 * r),
        )
        if (status == NetStatus.DISCONNECTED) {
            drawLine(
                Color(0xFFFF6B6B), Offset(w * 0.16f, h * 0.14f), Offset(w * 0.84f, h * 0.86f),
                strokeWidth = w * 0.11f, cap = StrokeCap.Round,
            )
        }
    }
}

private fun greeting(): String {
    val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    return when (h) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        else -> "Good evening"
    }
}

/** Milliseconds until the next local :00 / :30 boundary (+1s so we land just past it). */
private fun msUntilNextHalfHour(): Long {
    val now = System.currentTimeMillis()
    val local = now + java.util.TimeZone.getDefault().getOffset(now)
    val half = 30 * 60 * 1000L
    return half - (local % half) + 1_000L
}

@Composable
internal fun Txt(text: String, color: Color, size: TextUnit, weight: FontWeight, modifier: Modifier = Modifier, shadow: Shadow? = null, maxLines: Int = 2) {
    androidx.compose.foundation.text.BasicText(
        text = text,
        modifier = modifier,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(color = color, fontSize = size, fontWeight = weight, fontFamily = Manrope, shadow = shadow),
    )
}
