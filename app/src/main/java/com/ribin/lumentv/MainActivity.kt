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
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.graphics.drawable.BitmapDrawable
import coil.compose.SubcomposeAsyncImage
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

private val Manrope = FontFamily(
    Font(R.font.manrope_regular, FontWeight.Normal),
    Font(R.font.manrope_medium, FontWeight.Medium),
    Font(R.font.manrope_semibold, FontWeight.SemiBold),
    Font(R.font.manrope_bold, FontWeight.Bold),
    Font(R.font.manrope_extrabold, FontWeight.ExtraBold),
)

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
    // Watch Next items carry a raw intent: URI (not a plain https link) — parse it
    // with URI_INTENT_SCHEME and launch as a new task. Tried first.
    val wnOpened = item.launchIntentUri?.let { uri ->
        runCatching {
            val intent = Intent.parseUri(uri, Intent.URI_INTENT_SCHEME).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            true
        }.getOrDefault(false)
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
    val seen = LinkedHashMap<String, AppInfo>()
    for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(cat)
        for (ri in pm.queryIntentActivities(intent, 0)) {
            val ai = ri.activityInfo
            val pkg = ai.packageName
            if (pkg == ctx.packageName || seen.containsKey(pkg)) continue
            val launch = Intent(Intent.ACTION_MAIN).apply {
                addCategory(cat)
                setClassName(pkg, ai.name)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            }
            val bmp = runCatching { ai.loadIcon(pm).toBitmap(96, 96) }.getOrNull() ?: continue
            seen[pkg] = AppInfo(
                label = ri.loadLabel(pm).toString(),
                packageName = pkg,
                launch = launch,
                icon = bmp.asImageBitmap(),
                color = dominantColor(bmp),
            )
        }
    }
    return seen.values.sortedBy { it.label.lowercase(Locale.getDefault()) }
}

class MainActivity : ComponentActivity() {
    private var lastStepAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Dashboard() }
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
            android.util.Log.d(INPUT_TAG, "scroll v=$v h=$h source=${ev.source}")
            val d = if (kotlin.math.abs(h) > kotlin.math.abs(v)) h else -v
            if (d != 0f) { stepFocus(forward = d > 0f); return true }
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    /** Page up/down (what some remotes send for the wheel) also step the carousel. */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN) {
            android.util.Log.d(INPUT_TAG, "key ${android.view.KeyEvent.keyCodeToString(event.keyCode)} source=${event.source}")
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

/** When the user last pressed a direction / rolled the wheel — gates the nav chime. */
private object NavInput { @Volatile var lastUserMoveAt = 0L }

@Composable
private fun Dashboard() {
    val ctx = LocalContext.current

    var clock by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        // respects the system 12/24h setting and locale instead of hardcoding HH:mm
        val fmt = android.text.format.DateFormat.getTimeFormat(ctx)
        while (true) { clock = fmt.format(Date()); delay(1000) }
    }
    val ui by rememberUiSettings()

    var weather by remember { mutableStateOf(WeatherState()) }
    LaunchedEffect(ui.tempUnit) {
        if (DEMO_WEATHER) {
            val demo = listOf(
                WeatherState(Weather.CLEAR, 21),
            )
            var i = 0
            while (true) { weather = demo[i % demo.size]; i++; delay(6000) }
        } else {
            while (true) { weather = WeatherClient.fetch(ui.tempUnit == "F"); delay(15 * 60 * 1000L) }
        }
    }
    var net by remember { mutableStateOf(NetStatus.CONNECTED) }
    LaunchedEffect(Unit) {
        while (true) { net = withContext(Dispatchers.IO) { netStatus(ctx) }; delay(5000) }
    }
    val apps by produceState(initialValue = emptyList<AppInfo>()) {
        value = withContext(Dispatchers.IO) { loadApps(ctx) }
    }

    // Continue Watching: reload on resume (return from an app) and every 5 min (#3).
    var refreshKey by remember { mutableStateOf(0) }
    val media by produceState(initialValue = emptyList<MediaItem>(), refreshKey) {
        value = MediaRepository.loadContinueWatching(ctx)
    }
    var configured by remember { mutableStateOf(false) }
    LaunchedEffect(refreshKey) { configured = MediaRepository.isConfigured(ctx) }
    LaunchedEffect(Unit) { while (true) { delay(5 * 60 * 1000L); refreshKey++ } }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) refreshKey++ }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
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
    val navSound = rememberNavSound() // shared chime for carousel + dock moves
    // Focus the rail's first item when the content kind changes (empty connect-card <-> posters),
    // NOT on every resume — so returning from an app keeps the last focus.
    LaunchedEffect(media.isEmpty()) { runCatching { firstPoster.requestFocus() } }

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

    // Logo intro plays once per fresh open (survives resume, so not on return-from-app).
    var showIntro by remember { mutableStateOf(true) }

    // Design on a fixed 960x540 dp canvas, then scale it to fit any TV
    // (720p..8K, any density). Keeps proportions identical everywhere.
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color(0xFF05070D)),
        contentAlignment = Alignment.Center,
    ) {
      val scale = minOf(maxWidth / DESIGN_W, maxHeight / DESIGN_H)
      Box(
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
                    media, firstPoster, Modifier.fillMaxWidth(),
                    onFocusItem = { index, item ->
                        slideDir = if (index >= heroIndex) 1 else -1
                        heroIndex = index
                        heroItem = item
                    },
                    onAmbient = { ambient = it },
                    onMove = navSound,
                )
            }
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
            onFocusColor = { ambient = it },
            onLaunch = { app -> runCatching { ctx.startActivity(app.launch) } },
            onEnterEdit = { editMode = true },
            onMove = moveApp,
            onToggleHide = toggleHide,
            onExitEdit = { editMode = false },
            onOpenSettings = openSettings,
            onNav = navSound,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 34.dp),
        )
      }
      if (showIntro) LogoIntro(onDone = { showIntro = false })
    }
}

/** Brand intro: logo rises up + fades in with a soft glow (echoes ribinroy.com's GSAP reveal), then dissolves. */
@Composable
private fun BoxScope.LogoIntro(onDone: () -> Unit) {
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
        rise.animateTo(1f, tween(760, easing = power3Out))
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
                Txt(listOfNotNull(state.year, state.subtitle).joinToString(" · "), Color(0xFFAEB6C4), 13.sp, FontWeight.Medium)
                Spacer(Modifier.height(14.dp))
                Box(Modifier.width(150.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(0.18f))) {
                    Box(
                        Modifier.fillMaxWidth(state.progress.coerceIn(0f, 1f)).height(4.dp).clip(RoundedCornerShape(2.dp))
                            .background(Brush.horizontalGradient(listOf(Color(0xFFCFE0FF), Color(0xFF7FA6FF)))),
                    )
                }
            } else {
                Txt(greeting(), Color.White, 40.sp, FontWeight.ExtraBold)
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
private fun rememberNavSound(): () -> Unit {
    val ctx = LocalContext.current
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
            if (android.os.SystemClock.uptimeMillis() - NavInput.lastUserMoveAt < 400L) {
                runCatching { pool.play(id, 0.55f, 0.55f, 1, 0, 1f) }
            }
            Unit
        }
    }
}

@Composable
private fun Rail(items: List<MediaItem>, firstFocus: FocusRequester, modifier: Modifier = Modifier, onFocusItem: (Int, MediaItem) -> Unit, onAmbient: (Color) -> Unit, onMove: () -> Unit) {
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
                PosterCard(
                    item,
                    if (i == 0) Modifier.focusRequester(firstFocus) else Modifier,
                    onFocus = { focused -> focusedIndex = i; onFocusItem(i, focused) },
                    onAmbient = onAmbient,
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
private fun PosterCard(item: MediaItem, modifier: Modifier = Modifier, onFocus: (MediaItem) -> Unit, onAmbient: (Color) -> Unit) {
    val ctx = LocalContext.current
    var focused by remember { mutableStateOf(false) }
    // per-poster ambient colour: starts from the item's hint, upgraded to the
    // poster's dominant colour once artwork loads (#2).
    var cardColor by remember(item.id) { mutableStateOf(item.color) }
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
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                launchMedia(ctx, item)
            }
            .clip(shape)
            .background(Brush.linearGradient(listOf(cardColor, cardColor.copy(alpha = 0.5f)))),
    ) {
        if (item.posterUrl != null) {
            // allowHardware(false) so Palette can read pixels for the dominant colour (#2)
            val request = remember(item.posterUrl) {
                ImageRequest.Builder(ctx).data(item.posterUrl).allowHardware(false).build()
            }
            // once the poster loads, fade + gently zoom it in (settles 1.08x -> 1x)
            // instead of popping in hard.
            var loaded by remember(item.posterUrl) { mutableStateOf(false) }
            val reveal by animateFloatAsState(if (loaded) 1f else 0f, tween(460), label = "reveal")
            SubcomposeAsyncImage(
                model = request,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(shape).graphicsLayer {
                    alpha = reveal
                    val s = 1.08f - 0.08f * reveal
                    scaleX = s; scaleY = s
                },
                loading = { Shimmer(Modifier.fillMaxSize()) },
                onSuccess = { state ->
                    (state.result.drawable as? BitmapDrawable)?.bitmap?.let { bmp ->
                        cardColor = dominantColor(bmp, item.color)
                        // adopt the actual image ratio so the card matches what loaded
                        if (bmp.height > 0) cardAspect = (bmp.width.toFloat() / bmp.height).coerceIn(0.5f, 1.85f)
                    }
                    loaded = true
                },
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
        // progress
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(0.22f))) {
            Box(Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).height(3.dp).background(Color.White))
        }
        // ---- FOCUS RIM: a clean bright border only — no frosted overlay that would
        // wash out / dim the poster. Scale + this rim + the room's ambient glow mark focus.
        if (fa > 0.001f) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = fa }
                .border(2.5.dp, Color.White.copy(0.95f), shape))
        }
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
