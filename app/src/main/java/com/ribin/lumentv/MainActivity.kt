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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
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
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.floor
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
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
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val DEFAULT_AMBIENT = Color(0xFF2F6FB0)
private val DESIGN_W = 960.dp
private val DESIGN_H = 540.dp
private const val DEMO_WEATHER = false // real weather from Open-Meteo
// Open-Meteo's current data updates ~every 15 min; 30 min is a calm buffer
private const val WEATHER_EVERY_MS = 30 * 60 * 1000L
private const val WEATHER_RETRY_MIN_MS = 60_000L
private const val WEATHER_RETRY_MAX_MS = 10 * 60 * 1000L


enum class NetStatus { CONNECTED, ATTENTION, DISCONNECTED }

private fun netStatus(ctx: Context): NetStatus {
    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return NetStatus.DISCONNECTED
    val net = cm.activeNetwork ?: return NetStatus.DISCONNECTED
    val caps = cm.getNetworkCapabilities(net) ?: return NetStatus.DISCONNECTED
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
    // Plex / Jellyfin cards open in LumenPlay when it's installed, has the server and the
    // user hasn't chosen "Server app" (Settings); otherwise the owning app as before.
    if ((item.origin == Origin.PLEX || item.origin == Origin.JELLYFIN) && LumenPlayLink.isAvailable(ctx)) {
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
        StartupTrace.mark("onCreate")
        // debug builds only (README screenshots): fictional Continue Watching, see DemoMode
        com.ribin.lumentv.demo.DemoMode.startIfRequested(intent)
        setContent { Dashboard() }
    }

    /** As Home this activity is usually running already: a demo launch rebuilds it in demo mode. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val was = com.ribin.lumentv.demo.DemoMode.active
        com.ribin.lumentv.demo.DemoMode.startIfRequested(intent)
        if (!was && com.ribin.lumentv.demo.DemoMode.active) recreate()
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
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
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
private object NavInput { @Volatile var lastUserMoveAt = 0L }

@Composable
private fun Dashboard() {
    val ctx = LocalContext.current

    val lifecycleOwner = LocalLifecycleOwner.current
    var clock by remember { mutableStateOf("") }
    var net by remember { mutableStateOf(NetStatus.CONNECTED) }
    // C1: clock / network polling only while the launcher is actually in front.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // respects the system 12/24h setting and locale instead of hardcoding HH:mm
            val fmt = android.text.format.DateFormat.getTimeFormat(ctx)
            launch { while (true) { clock = fmt.format(Date()); delay(1000) } }
            while (true) { net = withContext(Dispatchers.IO) { netStatus(ctx) }; delay(5000) }
        }
    }
    // null until DataStore has been read, so nothing runs twice with default settings
    val uiFlow = remember(ctx) { UiPrefs.uiSettingsFlow(ctx) }
    val uiOrNull by uiFlow.collectAsState(initial = null)
    val ui = uiOrNull ?: UiSettings()

    var weather by remember { mutableStateOf(WeatherState()) }
    val weatherFetchedAt = remember { longArrayOf(0L) }
    val unit = uiOrNull?.tempUnit
    LaunchedEffect(lifecycleOwner, unit) {
        if (unit == null) return@LaunchedEffect // wait for the real setting: no double fetch at startup
        if (DEMO_WEATHER) {
            val demo = listOf(WeatherState(Weather.CLEAR, 21))
            var i = 0
            while (true) { weather = demo[i % demo.size]; i++; delay(6000) }
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // refresh every 30 min while visible; returning to Home only refetches if stale
            var retryMs = WEATHER_RETRY_MIN_MS
            while (true) {
                val age = System.currentTimeMillis() - weatherFetchedAt[0]
                if (age >= WEATHER_EVERY_MS || weather.unit != unit || weather.tempC == null) {
                    weather = WeatherClient.fetch(ctx, unit == "F")
                    weatherFetchedAt[0] = System.currentTimeMillis()
                }
                // offline / failed fetch: back off 1 -> 2 -> 4 -> ... capped at 10 min
                if (weather.tempC == null) {
                    delay(retryMs)
                    retryMs = (retryMs * 2).coerceAtMost(WEATHER_RETRY_MAX_MS)
                } else {
                    retryMs = WEATHER_RETRY_MIN_MS
                    delay((WEATHER_EVERY_MS - (System.currentTimeMillis() - weatherFetchedAt[0])).coerceAtLeast(60_000L))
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
    val reloadMedia: suspend () -> Unit = {
        media = MediaRepository.loadContinueWatching(ctx)
        configured = MediaRepository.isConfigured(ctx)
        StartupTrace.mark("media loaded (${media.size})")
    }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { reloadMedia(); delay(5 * 60 * 1000L) }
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

    var ambient by remember { mutableStateOf(DEFAULT_AMBIENT) }
    val firstPoster = remember { FocusRequester() }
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
    LaunchedEffect(media.isEmpty(), contentShown) {
        if (contentShown && (!initialFocusDone || (railFocused && media.isNotEmpty()))) {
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

    // In-app updater: one quiet check a day, well after startup; never blocks anything.
    val update by Updater.state.collectAsState()
    LaunchedEffect(Unit) { delay(20_000); Updater.autoCheck(ctx) }

    // long-press a Continue Watching card -> options menu
    var menuItem by remember { mutableStateOf<MediaItem?>(null) }
    val cardFocus = remember { FocusRequester() } // the rail's currently focused card
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) { if (notice != null) { delay(3200); notice = null } }
    var restoreAfterRefresh by remember { mutableStateOf(false) }
    LaunchedEffect(media) {
        if (restoreAfterRefresh) {
            restoreAfterRefresh = false
            delay(60) // let the rail lay out the refreshed items
            runCatching { cardFocus.requestFocus() }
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
                    else -> "Removed “${item.title}” from Continue Watching"
                }
                restoreAfterRefresh = true
                refreshKey++
            }
        }
    }
    // registered after the HOME handler, so it wins while the menu is open
    BackHandler(enabled = menuItem != null) { closeMenu() }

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
        AmbientGlow(ambient, Modifier.fillMaxSize())
        if (ui.weatherEffects) WeatherBackground(weather.weather, weather.isDay, Modifier.fillMaxSize())

        Image(
            painter = painterResource(R.drawable.lumen_logo),
            contentDescription = "LumenTV",
            modifier = Modifier.align(Alignment.TopStart).padding(start = NAV_AXIS - 13.dp, top = 22.dp).size(26.dp),
        )
        val statusText = buildString {
            if (ui.showClock) append(clock)
            if (ui.showWeather) weather.tempC?.let {
                if (isNotEmpty()) append(" · ")
                append("${it}°${weather.unit}")
            }
        }
        Row(
            Modifier.align(Alignment.TopEnd).padding(end = 36.dp, top = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (statusText.isNotEmpty()) {
                // soft drop shadow keeps the clock/weather legible over a bright
                // background (e.g. the night moon) — no boxed scrim behind it.
                Txt(statusText, Color(0xFFEEF1F6), 15.sp, FontWeight.Medium,
                    shadow = Shadow(Color.Black.copy(alpha = 0.85f), Offset(0f, 1f), 10f))
            }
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
        // focused card's glow is never clipped; cards fade out at the top and bottom edges.
        if (media.isNotEmpty()) {
            MasonryGrid(
                media, firstPoster, cardFocus,
                Modifier.align(Alignment.TopStart).fillMaxSize(),
                onLongPress = { menuItem = it },
                onFocusItem = { railFocused = true },
                onAmbient = { ambient = it },
                onMove = navSound,
            )
        } else {
            EmptyState(configured, Modifier.align(Alignment.TopStart).padding(start = 70.dp, top = 150.dp))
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
        // Left navigation: small bare icons; focusing one opens the glass panel over the grid.
        SideNav(
            apps = visibleApps,
            editMode = editMode,
            onFocusColor = { ambient = it; railFocused = false },
            onLaunch = { app -> runCatching { ctx.startActivity(app.launch) } },
            onEnterEdit = { editMode = true },
            onMove = moveApp,
            onToggleHide = toggleHide,
            onExitEdit = { editMode = false },
            onOpenSettings = openSettings,
            onNav = { railFocused = false; navSound() },
            // Right / Back leave the panel to the card the user came from (or the first one)
            onLeave = {
                if (runCatching { cardFocus.requestFocus() }.isFailure) runCatching { firstPoster.requestFocus() }
            },
        )
        menuItem?.let { CardMenu(it, onAction = onMenuAction, onDismiss = closeMenu) }
      }
      if (showIntro) LogoIntro(
          onRisen = { introRisen = true },
          onDone = { showIntro = false; StartupTrace.mark("intro done") },
      )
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
        rise.animateTo(1f, tween(760, easing = power3Out))
        StartupTrace.mark("intro rise end")
        onRisen()
        delay(360)
        fadeOut = true
    }
    Box(
        Modifier.matchParentSize().graphicsLayer { alpha = overlayAlpha }.background(Color(0xFF05070D)),
        contentAlignment = Alignment.Center,
    ) {
        val p = rise.value
        // soft breathing glow behind the mark
        Box(
            Modifier.size(240.dp).graphicsLayer {
                alpha = p * 0.9f; scaleX = pulse; scaleY = pulse
            }.background(
                Brush.radialGradient(listOf(Color(0x335C8DE0), Color(0x120A1830), Color.Transparent)),
                CircleShape,
            ),
        )
        Image(
            painter = painterResource(R.drawable.lumen_logo),
            contentDescription = null,
            modifier = Modifier.size(88.dp).graphicsLayer {
                alpha = p
                translationY = (1f - p) * 42.dp.toPx()
                val s = 0.82f + 0.18f * p
                scaleX = s; scaleY = s
            },
        )
    }
}

@Composable
private fun EmptyState(configured: Boolean, modifier: Modifier = Modifier) {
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
        // configured but nothing came back -> likely offline / server asleep (#9)
        val hint = if (configured) "Can't reach your library — retrying…"
            else "Connect Plex or Jellyfin in Settings"
        Txt(hint, Color(0xFFAEB6C4), 14.sp, FontWeight.Medium)
    }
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
private val GRID_PAD_TOP = 64.dp      // first row starts under the logo / clock
private val GRID_TOP_FADE_FROM = 30.dp
private val GRID_TOP_FADE_TO = 54.dp
private val GRID_FADE_START = 482.dp  // cards begin to fade here...
private val GRID_FADE_END = 532.dp    // ...and are gone at the bottom edge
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MasonryGrid(
    items: List<MediaItem>, firstFocus: FocusRequester, currentFocus: FocusRequester, modifier: Modifier = Modifier,
    onLongPress: (MediaItem) -> Unit, onFocusItem: (Int) -> Unit, onAmbient: (Color) -> Unit, onMove: () -> Unit,
) {
    var focusedIndex by remember { mutableStateOf(0) }
    var armed by remember { mutableStateOf(false) } // no chime on the very first focus
    LaunchedEffect(focusedIndex) { if (armed) onMove() else armed = true }
    val density = LocalDensity.current
    // Focus scrolling: keep the focused card fully clear of both fades, moving no more than needed.
    val spec = remember(density) {
        val top = with(density) { (GRID_TOP_FADE_TO + 4.dp).toPx() }
        val clearBottom = with(density) { (GRID_FADE_START - 6.dp).toPx() }
        object : androidx.compose.foundation.gestures.BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val bottom = minOf(containerSize, clearBottom)
                return when {
                    offset < top -> offset - top
                    offset + size > bottom -> minOf(offset + size - bottom, offset - top)
                    else -> 0f
                }
            }
        }
    }
    val fadeStart = with(density) { GRID_FADE_START.toPx() }
    val fadeEnd = with(density) { GRID_FADE_END.toPx() }
    val topFadeFrom = with(density) { GRID_TOP_FADE_FROM.toPx() }
    val topFadeTo = with(density) { GRID_TOP_FADE_TO.toPx() }
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides spec,
    ) {
        Row(
            modifier
                // fade cards out under the header and at the bottom edge
                .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        Brush.verticalGradient(
                            0f to Color.Transparent, topFadeFrom / size.height to Color.Transparent,
                            topFadeTo / size.height to Color.Black,
                            fadeStart / size.height to Color.Black, fadeEnd / size.height to Color.Transparent,
                        ),
                        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                    )
                }
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(start = GRID_LEFT, end = GRID_RIGHT, top = GRID_PAD_TOP, bottom = 70.dp),
            horizontalArrangement = Arrangement.spacedBy(GRID_GAP),
        ) {
            for (col in 0 until GRID_COLS) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(GRID_GAP)) {
                    var row = 0
                    var i = col
                    while (i < items.size) {
                        val index = i
                        val item = items[index]
                        val isCurrent = index == focusedIndex.coerceAtMost(items.lastIndex)
                        androidx.compose.runtime.key(item.id) {
                            GridCard(
                                item, cardHeight(col, row),
                                Modifier
                                    .then(if (index == 0) Modifier.focusRequester(firstFocus) else Modifier)
                                    .then(if (isCurrent) Modifier.focusRequester(currentFocus) else Modifier),
                                onFocus = { focusedIndex = index; onFocusItem(index) },
                                onAmbient = onAmbient,
                                onLongPress = { onLongPress(item) },
                            )
                        }
                        row++
                        i += GRID_COLS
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
            .shadow(
                if (focused) 26.dp else 8.dp, shape, clip = false,
                spotColor = if (focused) cardColor else Color.Black,
                ambientColor = if (focused) cardColor else Color.Black,
            )
            .clip(shape)
            .background(Brush.linearGradient(listOf(cardColor, cardColor.copy(alpha = 0.45f), Color(0xFF0B0E16)))),
    ) {
        // wide art fills the card; the poster stands in when there's no backdrop (or it 404s)
        var url by remember(item.id) { mutableStateOf(item.backdropUrl ?: item.posterUrl) }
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
                    if (url != item.posterUrl && item.posterUrl != null) url = item.posterUrl else loaded = true
                },
            )
        }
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
        // just the name and a hairline progress
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 13.dp, end = 13.dp, bottom = 11.dp)) {
            Txt(item.title, Color.White, if (height >= CARD_MID) 15.sp else 13.sp, FontWeight.Bold, maxLines = 1)
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(0.16f))) {
                Box(Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).height(1.dp).background(Color.White))
            }
        }
        // focus rim: clean bright border (zoom + rim + the room's ambient glow mark focus)
        if (fa > 0.001f) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = fa }.border(1.5.dp, Color.White.copy(0.95f), shape))
        }
    }
}


private fun isSelectKey(code: Int) = code == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
    code == android.view.KeyEvent.KEYCODE_ENTER || code == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER

/**
 * Manual OK handling: short press -> [onClick], held >= 450 ms -> [onLongPress] (fired
 * while still held, on the key-repeat / FLAG_LONG_PRESS event, or on release). Consumes
 * select keys (so the system can't grab the long press). [downAt] < 0 means the DOWN
 * didn't land on this element (e.g. the press that opened/closed a menu), so its UP is
 * ignored instead of triggering a stray click.
 */
private fun handleSelectKey(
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
        add(CardAction.REMOVE to "Remove from Continue Watching")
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
            .shadow(3.dp, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
            .background(Color.Black.copy(alpha = 0.45f), shape)
            .border(0.5.dp, Color.White.copy(alpha = 0.18f), shape)
            .clip(shape),
    ) {
        Image(bmp, contentDescription = null, modifier = Modifier.fillMaxSize())
    }
}

/** Animated shimmer placeholder shown while poster artwork loads. */
@Composable
private fun Shimmer(modifier: Modifier = Modifier) {
    val tr = rememberInfiniteTransition(label = "shimmer")
    val x by tr.animateFloat(-1f, 2f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "x")
    Box(
        modifier.background(Color(0xFF151A24)).drawBehind {
            val w = size.width
            drawRect(
                Brush.linearGradient(
                    colors = listOf(Color.Transparent, Color.White.copy(0.1f), Color.Transparent),
                    start = Offset(x * w, 0f),
                    end = Offset((x + 0.6f) * w, size.height),
                ),
            )
        },
    )
}

private val NAV_ICON = 18.dp        // collapsed icon
private val NAV_ICON_OPEN = 33.dp   // icon inside an open panel card
private val NAV_PANEL_W = 320.dp
private val NAV_START = 18.dp      // closed nav column: left edge...
private val NAV_COL_W = 28.dp      // ...and width
/** Vertical axis of the closed nav icons; the top-left logo is centred on it too. */
private val NAV_AXIS = NAV_START + NAV_COL_W / 2

/**
 * Left navigation. Closed: the app icons as a small, tight stack on the left edge, no
 * background. When focus enters it, it opens into a dark liquid-glass panel of app cards
 * overlaying the grid (dimmed behind). Up/Down move, OK launches, Right/Back return to the grid;
 * holding OK enters edit mode (Up/Down reorder, OK hide, Back done).
 */
@Composable
private fun BoxScope.SideNav(
    apps: List<AppInfo>,
    editMode: Boolean,
    onFocusColor: (Color) -> Unit,
    onLaunch: (AppInfo) -> Unit,
    onEnterEdit: () -> Unit,
    onMove: (AppInfo, Boolean) -> Unit,
    onToggleHide: (AppInfo) -> Unit,
    onExitEdit: () -> Unit,
    onOpenSettings: () -> Unit,
    onNav: () -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focusedCount by remember { mutableStateOf(0) }
    val open = focusedCount > 0 || editMode
    val t by animateFloatAsState(if (open) 1f else 0f, spring(dampingRatio = 0.9f, stiffness = 520f), label = "nav")
    // one requester per row (apps + Settings): Up/Down are moved by hand so focus never
    // escapes into the grid behind the panel
    val count = apps.size + 1
    val rows = remember(count) { List(count) { FocusRequester() } }
    val onRowFocus: (Boolean) -> Unit = { f -> focusedCount = (focusedCount + if (f) 1 else -1).coerceAtLeast(0) }

    // dim the grid behind the open panel (darker on the left, where the panel sits)
    if (t > 0.001f) Box(
        Modifier.matchParentSize().graphicsLayer { alpha = t }.background(
            Brush.horizontalGradient(listOf(Color(0xC005070D), Color(0x7305070D), Color(0x4005070D))),
        ),
    )
    val panelShape = RoundedCornerShape(24.dp)
    Box(
        modifier
            .align(Alignment.TopStart)
            .fillMaxHeight()
            .padding(start = lerpDp(NAV_START, 14.dp, t), top = 14.dp, bottom = 14.dp)
            .width(lerpDp(NAV_COL_W, NAV_PANEL_W, t)),
    ) {
        // the glass panel itself — only drawn while open
        if (t > 0.001f) Box(
            Modifier.matchParentSize().graphicsLayer { alpha = t }
                .shadow(40.dp, panelShape, clip = false, spotColor = Color.Black, ambientColor = Color.Black)
                .clip(panelShape)
                .background(Brush.linearGradient(
                    0f to Color(0xD9161B28), 0.4f to Color(0xE00E121C), 1f to Color(0xEB080A12),
                ))
                .drawBehind {
                    // inner sheen from the top-left and a faint cool glow bottom-right
                    drawRect(Brush.radialGradient(
                        listOf(Color.White.copy(0.10f), Color.Transparent),
                        center = Offset(size.width * 0.2f, 0f), radius = size.width * 0.9f,
                    ))
                    drawRect(Brush.radialGradient(
                        listOf(Color(0x147896FF), Color.Transparent),
                        center = Offset(size.width * 0.9f, size.height), radius = size.width * 0.8f,
                    ))
                    // specular top edge
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(0.32f), Color.Transparent)),
                        size = Size(size.width, 1.dp.toPx()),
                    )
                }
                .border(1.dp, Color.White.copy(0.14f), panelShape),
        )
        Column(
            Modifier.fillMaxHeight().fillMaxWidth()
                .padding(horizontal = lerpDp(0.dp, 13.dp, t), vertical = lerpDp(0.dp, 17.dp, t)),
            verticalArrangement = if (open) Arrangement.Top else Arrangement.Center,
            horizontalAlignment = if (open) Alignment.Start else Alignment.CenterHorizontally,
        ) {
            if (t > 0.5f) Row(
                Modifier.padding(start = 5.dp, bottom = 8.dp).graphicsLayer { alpha = (t - 0.5f) * 2f },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(painterResource(R.drawable.lumen_logo), null, Modifier.size(22.dp))
                Spacer(Modifier.width(9.dp))
                Txt("LumenTV", Color.White, 15.sp, FontWeight.ExtraBold, maxLines = 1)
            }
            Column(
                Modifier.weight(1f, fill = open).then(
                    if (open) Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()) else Modifier,
                ),
                verticalArrangement = Arrangement.spacedBy(lerpDp(7.dp, 6.dp, t)),
            ) {
                apps.forEachIndexed { i, app ->
                  // keyed by package: a reordered app keeps its composable, so focus moves with it
                  androidx.compose.runtime.key(app.packageName) {
                    NavItem(
                        label = app.label, t = t, editMode = editMode,
                        icon = { Image(app.icon, app.label, Modifier.fillMaxSize()) },
                        modifier = Modifier.focusRequester(rows[i]),
                        onFocus = { f -> onRowFocus(f); if (f) { onFocusColor(app.color); onNav() } },
                        onClick = { if (editMode) onToggleHide(app) else onLaunch(app) },
                        onLongPress = { if (!editMode) onEnterEdit() },
                        onUp = { if (editMode) onMove(app, true) else if (i > 0) runCatching { rows[i - 1].requestFocus() } },
                        onDown = { if (editMode) onMove(app, false) else runCatching { rows[i + 1].requestFocus() } },
                        onLeave = { if (editMode) onExitEdit() else onLeave() },
                    )
                  }
                }
            }
            if (!open) Box(Modifier.padding(vertical = 5.dp).width(9.dp).height(1.dp).background(Color.White.copy(0.16f)))
            NavItem(
                label = "Launcher settings", t = t, editMode = false,
                icon = {
                    Box(Modifier.fillMaxSize().background(Color.White.copy(0.14f)), contentAlignment = Alignment.Center) {
                        Txt("⚙", Color.White.copy(0.85f), lerpSp(9f, 15f, t), FontWeight.Normal)
                    }
                },
                modifier = Modifier.focusRequester(rows[count - 1]).then(if (open) Modifier.padding(top = 8.dp) else Modifier),
                onFocus = { f -> onRowFocus(f); if (f) onNav() },
                onClick = { if (!editMode) onOpenSettings() },
                onLongPress = {},
                onUp = { if (count > 1) runCatching { rows[count - 2].requestFocus() } },
                onDown = {},
                onLeave = { if (editMode) onExitEdit() else onLeave() },
            )
        }
    }
}

/** One nav entry: a bare small icon when closed, a glass card (icon + name) when open. */
@Composable
private fun NavItem(
    label: String, t: Float, editMode: Boolean,
    icon: @Composable () -> Unit,
    modifier: Modifier,
    onFocus: (Boolean) -> Unit, onClick: () -> Unit, onLongPress: () -> Unit,
    onUp: () -> Unit, onDown: () -> Unit, onLeave: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var downAt by remember { mutableStateOf(-1L) }
    val fa by animateFloatAsState(if (focused) 1f else 0f, tween(140), label = "navFocus")
    val shape = RoundedCornerShape(lerpDp(5.dp, 14.dp, t))
    val iconShape = RoundedCornerShape(lerpDp(5.dp, 9.dp, t))
    val iconSize = lerpDp(NAV_ICON, NAV_ICON_OPEN, t)
    val open = t > 0.5f
    Row(
        modifier
            .then(if (open) Modifier.fillMaxWidth() else Modifier)
            .height(lerpDp(NAV_ICON, 50.dp, t))
            .graphicsLayer { val s = 1f + 0.04f * fa * t; scaleX = s; scaleY = s }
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
            .focusable()
            .then(
                if (t > 0.001f) Modifier
                    .clip(shape)
                    // glass chip; the focused one is a brighter lens with a light rim + sheen
                    .background(Brush.verticalGradient(listOf(
                        Color.White.copy((0.045f + 0.155f * fa) * t),
                        Color.White.copy((0.012f + 0.058f * fa) * t),
                        Color.White.copy((0.012f + 0.088f * fa) * t),
                    )))
                    .drawBehind {
                        if (fa > 0f) drawRect(
                            Brush.linearGradient(
                                listOf(Color.White.copy(0.16f * fa * t), Color.Transparent),
                                start = Offset.Zero, end = Offset(size.width * 0.32f, size.height),
                            ),
                        )
                        drawRect(Color.White.copy((0.07f + 0.48f * fa) * t), size = Size(size.width, 1.dp.toPx()))
                    }
                    .border(1.dp, Color.White.copy((0.05f + 0.29f * fa) * t), shape)
                    .padding(horizontal = 11.dp)
                else Modifier,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(iconSize)
                .graphicsLayer { alpha = 0.72f + 0.28f * maxOf(t, fa) }
                .shadow(3.dp, iconShape, clip = false, spotColor = Color.Black, ambientColor = Color.Black)
                .clip(iconShape)
                .then(if (!open && focused) Modifier.border(1.dp, Color.White.copy(0.9f), iconShape) else Modifier),
        ) { icon() }
        if (open) {
            Spacer(Modifier.width(12.dp))
            Txt(label, if (focused) Color.White else Color(0xB8E6EAF2), 15.sp,
                if (focused) FontWeight.Bold else FontWeight.SemiBold, Modifier.weight(1f), maxLines = 1)
            if (editMode && focused) Txt("▲▼", Color(0xFF8FB9FF), 10.sp, FontWeight.Bold)
        }
    }
}

private fun lerpDp(a: androidx.compose.ui.unit.Dp, b: androidx.compose.ui.unit.Dp, t: Float) = a + (b - a) * t
private fun lerpSp(a: Float, b: Float, t: Float) = (a + (b - a) * t).sp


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
private fun Txt(text: String, color: Color, size: TextUnit, weight: FontWeight, modifier: Modifier = Modifier, shadow: Shadow? = null, maxLines: Int = 2) {
    androidx.compose.foundation.text.BasicText(
        text = text,
        modifier = modifier,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(color = color, fontSize = size, fontWeight = weight, fontFamily = Manrope, shadow = shadow),
    )
}
