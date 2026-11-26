package com.ribin.lumentv

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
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
import coil.compose.SubcomposeAsyncImage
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Dashboard() }
    }
}

@Composable
private fun Dashboard() {
    val ctx = LocalContext.current

    var clock by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        // respects the system 12/24h setting and locale instead of hardcoding HH:mm
        val fmt = android.text.format.DateFormat.getTimeFormat(ctx)
        while (true) { clock = fmt.format(Date()); delay(1000) }
    }
    var weather by remember { mutableStateOf(WeatherState()) }
    LaunchedEffect(Unit) {
        if (DEMO_WEATHER) {
            val demo = listOf(
                WeatherState(Weather.CLEAR, 21),
            )
            var i = 0
            while (true) { weather = demo[i % demo.size]; i++; delay(6000) }
        } else {
            while (true) { weather = WeatherClient.fetch(); delay(15 * 60 * 1000L) }
        }
    }
    var net by remember { mutableStateOf(NetStatus.CONNECTED) }
    LaunchedEffect(Unit) {
        while (true) { net = withContext(Dispatchers.IO) { netStatus(ctx) }; delay(5000) }
    }
    val apps by produceState(initialValue = emptyList<AppInfo>()) {
        value = withContext(Dispatchers.IO) { loadApps(ctx) }
    }
    val ui by rememberUiSettings()
    val media by produceState(initialValue = emptyList<MediaItem>()) {
        value = MediaRepository.loadContinueWatching(ctx)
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
        if (ui.weatherEffects) WeatherBackground(weather.weather, Modifier.fillMaxSize())

        Image(
            painter = painterResource(R.drawable.lumen_logo),
            contentDescription = "LumenTV",
            modifier = Modifier.align(Alignment.TopStart).padding(start = 36.dp, top = 22.dp).size(26.dp),
        )
        val statusText = buildString {
            if (ui.showClock) append(clock)
            if (ui.showWeather) weather.tempC?.let {
                if (isNotEmpty()) append(" · ")
                append("${it}°C")
            }
        }
        Row(
            Modifier.align(Alignment.TopEnd).padding(end = 36.dp, top = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (statusText.isNotEmpty()) {
                Txt(statusText, Color(0xFFEEF1F6), 15.sp, FontWeight.Medium)
            }
            WifiIcon(net, Modifier.size(15.dp))
        }

        // content band, vertically centered
        Row(
            Modifier.align(Alignment.CenterStart).fillMaxWidth().padding(start = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Feature(hero, slideDir, Modifier.weight(0.30f).height(150.dp))
            Spacer(Modifier.width(20.dp))
            Rail(media, firstPoster, Modifier.weight(0.70f)) { index, item ->
                slideDir = if (index >= heroIndex) 1 else -1
                heroIndex = index
                ambient = item.color
                heroItem = item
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
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 34.dp),
        )
      }
    }
}

@Composable
private fun Feature(item: MediaItem?, direction: Int, modifier: Modifier = Modifier) {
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
                Txt(state.title, Color.White, 32.sp, FontWeight.ExtraBold)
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
                Txt("Connect Plex or Jellyfin in Settings", Color(0xFFAEB6C4), 14.sp, FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun Rail(items: List<MediaItem>, firstFocus: FocusRequester, modifier: Modifier = Modifier, onFocusItem: (Int, MediaItem) -> Unit) {
    Column(modifier) {
        Txt("Continue watching", Color(0xFFD6DBE4), 13.sp, FontWeight.SemiBold, Modifier.padding(start = 14.dp, bottom = 6.dp))
        if (items.isEmpty()) {
            ConnectCard(Modifier.focusRequester(firstFocus))
        } else {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(start = 24.dp, end = 0.dp, top = 24.dp, bottom = 24.dp),
            ) {
                itemsIndexed(items) { i, item ->
                    PosterCard(item, if (i == 0) Modifier.focusRequester(firstFocus) else Modifier) { focused ->
                        onFocusItem(i, focused)
                    }
                }
            }
        }
    }
}

@Composable
private fun PosterCard(item: MediaItem, modifier: Modifier = Modifier, onFocus: (MediaItem) -> Unit) {
    val ctx = LocalContext.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    // snappy spring for the zoom; short tweens for glow + glass fade
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, spring(dampingRatio = 0.7f, stiffness = 1100f), label = "scale")
    val fa by animateFloatAsState(if (focused) 1f else 0f, tween(120), label = "glass")
    Box(
        modifier
            .width(100.dp).height(150.dp)
            .scale(scale)
            .onFocusChanged { if (it.isFocused) { focused = true; onFocus(item) } else focused = false }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                item.launchPackage?.let { pkg ->
                    val pm = ctx.packageManager
                    val intent = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
                    if (intent != null) runCatching { ctx.startActivity(intent) }
                }
            }
            // centered colored glow behind the card (not an offset drop-shadow)
            .drawBehind {
                if (fa > 0.001f) {
                    val r = size.maxDimension * 0.62f
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(item.color.copy(alpha = 0.5f * fa), Color.Transparent),
                            center = center, radius = r,
                        ),
                        radius = r, center = center,
                    )
                }
            }
            .clip(shape)
            .background(Brush.linearGradient(listOf(item.color, item.color.copy(alpha = 0.5f)))),
    ) {
        if (item.posterUrl != null) {
            SubcomposeAsyncImage(
                model = item.posterUrl,
                contentDescription = item.title,
                modifier = Modifier.fillMaxSize().clip(shape),
                loading = { Shimmer(Modifier.fillMaxSize()) },
            )
        }
        // title scrim + title
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(62.dp)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(0.9f)))))
        Txt(item.title, Color.White, 12.sp, FontWeight.Bold,
            Modifier.align(Alignment.BottomStart).padding(start = 9.dp, end = 7.dp, bottom = 9.dp))
        // progress
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(0.22f))) {
            Box(Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).height(3.dp).background(Color.White))
        }
        // ---- LIQUID GLASS (animated fade) ----
        if (fa > 0.001f) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = fa }) {
                // uniform frosted-glass base — continuous across the whole card (no cut-off)
                Box(Modifier.fillMaxSize().background(Color.White.copy(0.09f)))
                // specular highlight: bright top-left fading SMOOTHLY all the way to the bottom
                Box(Modifier.fillMaxSize().background(
                    Brush.linearGradient(
                        colorStops = arrayOf(
                            0.00f to Color.White.copy(0.48f),
                            0.30f to Color.White.copy(0.15f),
                            0.65f to Color.White.copy(0.05f),
                            1.00f to Color.White.copy(0.01f),
                        ),
                    ),
                ))
                // luminous rim
                Box(Modifier.fillMaxSize().border(1.5.dp, Color.White.copy(0.9f), shape))
            }
        }
    }
}

/** Shown in the rail when no server is configured — deep-links to Setup. */
@Composable
private fun ConnectCard(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, spring(dampingRatio = 0.7f, stiffness = 1100f), label = "scale")
    Column(
        Modifier
            .width(100.dp).height(150.dp)
            .scale(scale)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                runCatching { ctx.startActivity(Intent(ctx, SetupActivity::class.java)) }
            }
            .clip(shape)
            .background(Color.White.copy(0.06f))
            .border(if (focused) 1.5.dp else 1.dp, Color.White.copy(if (focused) 0.9f else 0.14f), shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Txt("＋", Color(0xFF8FB9FF), 30.sp, FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Txt("Connect a server", Color.White, 13.sp, FontWeight.SemiBold)
        Spacer(Modifier.height(3.dp))
        Txt("Plex · Jellyfin", Color(0xFF8A94A6), 11.sp, FontWeight.Normal)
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
    modifier: Modifier = Modifier,
) {
    val firstTile = remember { FocusRequester() }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassGroup {
            apps.forEachIndexed { i, app ->
                AppTile(
                    app = app,
                    editMode = editMode,
                    onFocus = { onFocusColor(app.color) },
                    onLaunch = { onLaunch(app) },
                    onEnterEdit = onEnterEdit,
                    onMoveLeft = { onMove(app, true) },
                    onMoveRight = { onMove(app, false) },
                    onToggleHide = { onToggleHide(app) },
                    onExitEdit = onExitEdit,
                    modifier = if (i == 0) Modifier.focusRequester(firstTile) else Modifier,
                )
            }
        }
        GlassGroup {
            DockButton("▦") { onOpenSettings() }
            DockButton("⚙") { onOpenSettings() }
        }
    }
}

@Composable
private fun GlassGroup(content: @Composable () -> Unit) {
    Row(
        Modifier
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
    Box(
        modifier
            .size(44.dp)
            .scale(scale)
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
private fun DockButton(glyph: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(11.dp)
    val scale by animateFloatAsState(if (focused) 1.14f else 1f, spring(dampingRatio = 0.62f, stiffness = 1100f), label = "scale")
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(44.dp)
            .scale(scale)
            .onFocusChanged { focused = it.isFocused }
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
        in 12..17 -> "Good afternoon"
        in 18..22 -> "Good evening"
        else -> "Good night"
    }
}

@Composable
private fun Txt(text: String, color: Color, size: TextUnit, weight: FontWeight, modifier: Modifier = Modifier) {
    androidx.compose.foundation.text.BasicText(
        text = text,
        modifier = modifier,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(color = color, fontSize = size, fontWeight = weight, fontFamily = Manrope),
    )
}
