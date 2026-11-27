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
    var heroItem by remember { mutableStateOf<MediaItem?>(null) }
    var heroIndex by remember { mutableStateOf(0) }
    var slideDir by remember { mutableStateOf(1) } // 1 = moved right, -1 = moved left
    val hero = heroItem ?: media.firstOrNull()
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
            modifier = Modifier.align(Alignment.TopStart).padding(start = 36.dp, top = 22.dp).size(26.dp),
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

        // details row on top, full-width carousel below it — the block sits just above
        // the dock and grows upward, so the carousel spans the full width from the left.
        // Anchored from the TOP at a fixed offset below the header (logo / clock), so the
        // title can never ride up into it regardless of title length or content height.
        Column(
            Modifier.align(Alignment.TopStart).fillMaxWidth().padding(top = 100.dp),
        ) {
            Feature(hero, slideDir, configured,
                Modifier.fillMaxWidth().height(110.dp).padding(start = 52.dp, end = 44.dp))
            if (media.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Rail(
                    media, firstPoster, cardFocus, Modifier.fillMaxWidth(),
                    onLongPress = { menuItem = it },
                    onFocusItem = { index, item ->
                        railFocused = true
                        slideDir = if (index >= heroIndex) 1 else -1
                        heroIndex = index
                        heroItem = item
                    },
                    onAmbient = { ambient = it },
                    onMove = navSound,
                )
            }
        }

        notice?.let {
            Txt(
                it, Color(0xFFBFD0EA), 12.sp, FontWeight.Medium,
                Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp),
            )
        }
        if (editMode) {
            Txt(
                "Editing dock   ·   ◀ ▶ reorder    OK hide    Back done",
                Color(0xFFBFD0EA), 12.sp, FontWeight.Medium,
                Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp),
            )
        }
        Dock(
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
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 34.dp),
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
private fun Feature(item: MediaItem?, direction: Int, configured: Boolean, modifier: Modifier = Modifier) {
    // re-evaluate on each :00 / :30 so the greeting flips without a restart
    var greet by remember { mutableStateOf(greeting()) }
    LaunchedEffect(Unit) {
        while (true) {
            greet = greeting()
            delay(msUntilNextHalfHour())
        }
    }
    AnimatedContent(
        targetState = item,
        modifier = modifier,
        contentAlignment = Alignment.CenterStart,
        contentKey = { it?.id },
        transitionSpec = {
            // direction >= 0 (moved right): new rises from below, old lifts to top.
            // direction < 0 (moved left): flipped — new drops from above, old sinks down.
            val d = if (direction >= 0) 1 else -1
            (slideInVertically(tween(230)) { h -> d * h / 2 } + fadeIn(tween(190))) togetherWith
                (slideOutVertically(tween(170)) { h -> -d * h / 2 } + fadeOut(tween(130))) using
                SizeTransform(clip = false)
        },
        label = "hero",
    ) { state ->
        Column {
            if (state != null) {
                Txt(state.source.uppercase(), Color(0xFF8FB9FF), 10.sp, FontWeight.Bold)
                Spacer(Modifier.height(5.dp))
                Txt(state.title, Color.White, 32.sp, FontWeight.ExtraBold, maxLines = 1)
                Spacer(Modifier.height(8.dp))
                Txt(state.detailsLine, Color(0xFFAEB6C4), 13.sp, FontWeight.Medium)
                Spacer(Modifier.height(14.dp))
                Box(Modifier.width(150.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(0.18f))) {
                    Box(
                        Modifier.fillMaxWidth(state.progress.coerceIn(0f, 1f)).height(4.dp).clip(RoundedCornerShape(2.dp))
                            .background(Brush.horizontalGradient(listOf(Color(0xFFCFE0FF), Color(0xFF7FA6FF)))),
                    )
                }
            } else {
                Txt(greet, Color.White, 40.sp, FontWeight.ExtraBold)
                Spacer(Modifier.height(10.dp))
                // configured but nothing came back -> likely offline / server asleep (#9)
                val hint = if (configured) "Can't reach your library — retrying…"
                    else "Connect Plex or Jellyfin in Settings"
                Txt(hint, Color(0xFFAEB6C4), 14.sp, FontWeight.Medium)
            }
        }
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

@Composable
private fun Rail(items: List<MediaItem>, firstFocus: FocusRequester, currentFocus: FocusRequester, modifier: Modifier = Modifier, onLongPress: (MediaItem) -> Unit, onFocusItem: (Int, MediaItem) -> Unit, onAmbient: (Color) -> Unit, onMove: () -> Unit) {
    val listState = rememberLazyListState()
    var focusedIndex by remember { mutableStateOf(0) }
    var armed by remember { mutableStateOf(false) } // no chime on the very first focus
    // Anchor the focused card to the LEFT edge: scrolling it to the start slides cards
    // on its left off (they dissolve under the left fade, toward the title side). Because
    // LazyRow clamps at the end, the highlight only drifts right once fully scrolled.
    LaunchedEffect(focusedIndex) {
        // chime FIRST (instantly, in sync with the key press), then run the scroll animation —
        // playing after the scroll made it late and fall outside the user-move window.
        if (armed) onMove() else armed = true
        runCatching { listState.animateScrollToItem(focusedIndex) }
    }
    Box(modifier.fillMaxWidth()) {
        LazyRow(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            // focused card rests at 40dp (clear of the fade); the card to its left ends
            // well inside the 40dp fade so it dissolves rather than showing a hard sliver.
            contentPadding = PaddingValues(start = 52.dp, end = 48.dp, top = 24.dp, bottom = 24.dp),
        ) {
            itemsIndexed(items) { i, item ->
                // currentFocus tracks the focused card (clamped if the list shrank) so focus
                // can be restored there after the options menu / a refresh.
                val isCurrent = i == focusedIndex.coerceAtMost(items.lastIndex)
                PosterCard(
                    item,
                    Modifier
                        .then(if (i == 0) Modifier.focusRequester(firstFocus) else Modifier)
                        .then(if (isCurrent) Modifier.focusRequester(currentFocus) else Modifier),
                    onFocus = { focused -> focusedIndex = i; onFocusItem(i, focused) },
                    onAmbient = onAmbient,
                    onLongPress = { onLongPress(item) },
                )
            }
        }
        // left-edge gradient: cards scrolling off the left fade out. matchParentSize so it
        // never inflates the rail's height; the gradient is confined to the first 40dp.
        // opaque over the strip where the previous card's edge sits (<~36dp), clearing
        // just before the zoomed focused card's edge (~40dp).
        val fadePx = with(LocalDensity.current) { 42.dp.toPx() }
        Box(Modifier.matchParentSize().background(
            Brush.horizontalGradient(
                0f to Color(0xFF05070D), 0.72f to Color(0xF205070D), 1f to Color(0x0005070D),
                startX = 0f, endX = fadePx,
            ),
        ))
    }
}

@Composable
private fun PosterCard(item: MediaItem, modifier: Modifier = Modifier, onFocus: (MediaItem) -> Unit, onAmbient: (Color) -> Unit, onLongPress: () -> Unit) {
    val ctx = LocalContext.current
    var focused by remember { mutableStateOf(false) }
    // per-poster ambient colour: starts from the item's hint, upgraded to the
    // poster's dominant colour once artwork loads (#2).
    var cardColor by remember(item.id) { mutableStateOf(item.color) }
    val paletteScope = rememberCoroutineScope()
    var downAt by remember { mutableStateOf(-1L) }
    // drive the dashboard ambient from this card while it's focused (on focus, and
    // again once the dominant colour has been extracted from the poster).
    LaunchedEffect(focused, cardColor) { if (focused) onAmbient(cardColor) }
    val shape = RoundedCornerShape(12.dp)
    // Fixed height so the rail aligns; WIDTH follows the artwork aspect ratio, so
    // landscape art (Watch Next 16:9 thumbs) gets a landscape card and posters stay
    // portrait. Animated so it settles smoothly if the loaded image differs from the hint.
    var cardAspect by remember(item.id) { mutableStateOf(item.aspectRatio) }
    val cardW by animateDpAsState(
        (150.dp * cardAspect).coerceIn(84.dp, 238.dp),
        spring(dampingRatio = 0.85f, stiffness = 500f), label = "cardW",
    )
    // snappy spring for the zoom; short tween for the focus rim fade
    val scale by animateFloatAsState(if (focused) 1.1f else 1f, spring(dampingRatio = 0.7f, stiffness = 1100f), label = "scale")
    val fa by animateFloatAsState(if (focused) 1f else 0f, tween(120), label = "rim")
    Box(
        modifier
            .width(cardW).height(150.dp)
            .scale(scale)
            .onFocusChanged { if (it.isFocused) { focused = true; onFocus(item) } else focused = false }
            // Short OK = play; hold OK >= 450 ms = options menu. Timed by hand (like the dock's
            // AppTile) because combinedClickable's long-press gets hijacked by the system here.
            .onKeyEvent { e -> handleSelectKey(e.nativeKeyEvent, downAt, { downAt = it }, onClick = { launchMedia(ctx, item) }, onLongPress = onLongPress) }
            .focusable()
            .clip(shape)
            .background(Brush.linearGradient(listOf(cardColor, cardColor.copy(alpha = 0.5f)))),
    ) {
        if (item.posterUrl != null) {
            // allowHardware(false) so Palette can read pixels for the dominant colour (#2)
            val request = remember(item.posterUrl) {
                ImageRequest.Builder(ctx).data(item.posterUrl).allowHardware(false)
                    .apply { item.posterHeaders.forEach { (k, v) -> addHeader(k, v) } }
                    .build()
            }
            // once the poster loads, fade + gently zoom it in (settles 1.08x -> 1x)
            // instead of popping in hard. Plain AsyncImage (no per-card subcomposition —
            // much cheaper to compose on the low-end stick); the shimmer sits underneath.
            var loaded by remember(item.posterUrl) { mutableStateOf(false) }
            val reveal by animateFloatAsState(if (loaded) 1f else 0f, tween(460), label = "reveal")
            if (reveal < 1f) Shimmer(Modifier.fillMaxSize())
            AsyncImage(
                model = request,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(shape).graphicsLayer {
                    alpha = reveal
                    val s = 1.08f - 0.08f * reveal
                    scaleX = s; scaleY = s
                },
                onSuccess = { state ->
                    (state.result.drawable as? BitmapDrawable)?.bitmap?.let { bmp ->
                        // adopt the actual image ratio so the card matches what loaded
                        if (bmp.height > 0) cardAspect = (bmp.width.toFloat() / bmp.height).coerceIn(0.5f, 1.85f)
                        // Palette is CPU-heavy (100-200 ms per poster on the stick) — never on main.
                        paletteScope.launch {
                            cardColor = withContext(Dispatchers.Default) { dominantColor(bmp, item.color) }
                        }
                    }
                    loaded = true
                },
                onError = { loaded = true }, // drop the shimmer; the card's colour gradient shows
            )
        }
        // title scrim: full-height gradient (transparent top -> dark bottom) so the
        // darkening eases in with no hard band edge that reads as a "cut-off" line.
        Box(Modifier.matchParentSize().background(
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to Color.Transparent,
                    0.55f to Color.Transparent,
                    1.0f to Color.Black.copy(0.92f),
                ),
            ),
        ))
        Txt(item.title, Color.White, 10.5.sp, FontWeight.Bold,
            Modifier.align(Alignment.BottomStart).padding(start = 9.dp, end = 7.dp, bottom = 9.dp))
        // which app this opens in (Plex, Jellyfin, YouTube…): tiny icon, top-right. Hidden on
        // the highlighted card — fades out with the focus rim (fa) and back in on blur.
        // A title on both servers (merged) stacks the other server's mark under it.
        if (fa < 0.999f) {
            val pkgs = remember(item) { item.allCopies.mapNotNull { it.launchPackage }.distinct() }
            if (pkgs.isNotEmpty()) Column(
                Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp).graphicsLayer { alpha = 1f - fa },
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) { pkgs.forEach { SourceBadge(it) } }
        }
        // progress
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(0.22f))) {
            Box(Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).height(3.dp).background(Color.White))
        }
        // ---- FOCUS RIM: a clean bright border only — no frosted overlay that would
        // wash out / dim the poster. Scale + this rim + the room's ambient glow mark focus.
        if (fa > 0.001f) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = fa }
                .border(1.5.dp, Color.White.copy(0.95f), shape))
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

@Composable
private fun Dock(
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
    modifier: Modifier = Modifier,
) {
    val firstTile = remember { FocusRequester() }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassGroup {
            apps.forEachIndexed { i, app ->
                AppTile(
                    app = app,
                    editMode = editMode,
                    onFocus = { onFocusColor(app.color); onNav() },
                    onLaunch = { onLaunch(app) },
                    onEnterEdit = onEnterEdit,
                    onMoveLeft = { onMove(app, true) },
                    onMoveRight = { onMove(app, false) },
                    onToggleHide = { onToggleHide(app) },
                    onExitEdit = onExitEdit,
                    modifier = if (i == 0) Modifier.focusRequester(firstTile) else Modifier,
                )
            }
            // Settings lives as the last icon in the SAME pill (no separate dock box).
            DockButton("⚙", onFocus = onNav) { onOpenSettings() }
        }
    }
}

@Composable
private fun GlassGroup(content: @Composable () -> Unit) {
    Row(
        Modifier
            // dock pill smoothly grows/shrinks as apps load or are hidden/shown
            .animateContentSize(animationSpec = spring(dampingRatio = 0.8f, stiffness = 420f))
            .background(
                Brush.verticalGradient(listOf(Color.White.copy(0.17f), Color.White.copy(0.06f), Color.White.copy(0.03f))),
                RoundedCornerShape(16.dp),
            )
            .border(1.dp, Color.White.copy(0.16f), RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = { content() },
    )
}

@Composable
private fun AppTile(
    app: AppInfo,
    editMode: Boolean,
    onFocus: () -> Unit,
    onLaunch: () -> Unit,
    onEnterEdit: () -> Unit,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onToggleHide: () -> Unit,
    onExitEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(11.dp)
    // clean TV focus: magnify + soft lift shadow only (no rim/gloss — icons vary in shape)
    val scale by animateFloatAsState(if (focused) 1.2f else 1f, spring(dampingRatio = 0.6f, stiffness = 1000f), label = "scale")
    val elev by animateDpAsState(if (focused) 13.dp else 0.dp, tween(130), label = "elev")
    var downAt by remember { mutableStateOf(0L) }
    // entrance: fade + scale in when the icon first appears (e.g. apps finish loading)
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 520f)) }
    Box(
        modifier
            .size(44.dp)
            .graphicsLayer {
                alpha = enter.value
                val s = scale * (0.8f + 0.2f * enter.value)
                scaleX = s; scaleY = s
            }
            .onFocusChanged { if (it.isFocused) { focused = true; onFocus() } else focused = false }
            // Handle select + edit keys ourselves: short-press = launch/hide, long-press = enter edit.
            // Consuming the key stops the system settings panel hijacking a long press.
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                val isSelect = ev.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                    ev.keyCode == android.view.KeyEvent.KEYCODE_ENTER ||
                    ev.keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
                when {
                    isSelect && ev.action == android.view.KeyEvent.ACTION_DOWN -> {
                        if (ev.repeatCount == 0) downAt = android.os.SystemClock.uptimeMillis()
                        true
                    }
                    isSelect && ev.action == android.view.KeyEvent.ACTION_UP -> {
                        val held = android.os.SystemClock.uptimeMillis() - downAt
                        when {
                            editMode -> onToggleHide()
                            held >= 450L -> onEnterEdit()
                            else -> onLaunch()
                        }
                        true
                    }
                    editMode && ev.action == android.view.KeyEvent.ACTION_DOWN -> when (ev.keyCode) {
                        android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { onMoveLeft(); true }
                        android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { onMoveRight(); true }
                        android.view.KeyEvent.KEYCODE_BACK -> { onExitEdit(); true }
                        else -> false
                    }
                    else -> false
                }
            }
            .focusable()
            .shadow(elev, shape, clip = false, spotColor = Color.Black.copy(0.6f), ambientColor = Color.Black.copy(0.5f))
            .clip(shape),
    ) {
        Image(app.icon, app.label, Modifier.fillMaxSize())
        if (editMode) {
            Box(Modifier.fillMaxSize().border(2.dp, Color(0xFF8FB9FF), shape))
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
private fun DockButton(glyph: String, onFocus: () -> Unit = {}, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(11.dp)
    val scale by animateFloatAsState(if (focused) 1.14f else 1f, spring(dampingRatio = 0.62f, stiffness = 1100f), label = "scale")
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(44.dp)
            .scale(scale)
            .onFocusChanged { if (it.isFocused && !focused) onFocus(); focused = it.isFocused }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .clip(shape)
            .background(Color.White.copy(0.1f))
            .then(if (focused) Modifier.border(1.5.dp, Color.White.copy(0.92f), shape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Txt(glyph, Color.White.copy(if (focused) 1f else 0.7f), 18.sp, FontWeight.Normal)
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
