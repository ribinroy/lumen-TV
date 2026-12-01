package com.ribin.lumentv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.withContext

/** Display-settings screen for LumenTV. Launch via Intent(context, SettingsActivity::class.java). */
class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SettingsScreen() }
    }
}


private val Accent = Color(0xFF8FB9FF)
private val OnColor = Color(0xFF63D6A0)
private val Muted = Color(0xFF8A93A6)
private val CardBg = Color(0x0AFFFFFF)
private val CardFocusedBg = Color(0x1FFFFFFF)
private val BorderC = Color(0x12FFFFFF)

private data class AppEntry(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?,
)

/** Settings sections (left nav), same model as LumenPlay's settings. */
private enum class Section(val title: String, val subtitle: String) {
    DISPLAY("Display", "What the home screen shows."),
    SOUND("Sound", "The soft chime when you move around."),
    MEDIA("Media", "Plex and Jellyfin for Continue Watching."),
    WIFI("Wi-Fi", "This connection and the networks nearby."),
    QUICK("Quick controls", "Bluetooth, sound, sleep timer and power."),
    DEVICE("Device", "Screensaver and standby timers of this device."),
    APPS("Apps", "Hide apps or reorder them in the side bar."),
    ABOUT("About", "Version, updates and who made LumenTV."),
}

private val NAV_TOP = 153.dp
private val NAV_PITCH = 38.dp

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun SettingsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by rememberUiSettings()

    val apps by produceState<List<AppEntry>?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { loadLauncherApps(context) }
    }
    val orderedApps = remember(apps, settings.appOrder) {
        val list = apps ?: emptyList()
        val byPkg = list.associateBy { it.packageName }
        val ordered = settings.appOrder.mapNotNull { byPkg[it] }
        val remainder = list.filter { it.packageName !in settings.appOrder }.sortedBy { it.label.lowercase() }
        ordered + remainder
    }

    val sections = remember { Section.entries.toList() }
    var selected by remember { mutableStateOf(Section.DISPLAY) }
    var contentFocused by remember { mutableStateOf(false) }
    val navReq = remember { sections.associateWith { FocusRequester() } }
    val firstRow = remember { FocusRequester() } // entering a section always starts at its top row
    androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { navReq.getValue(selected).requestFocus() } }
    val activity = context as? android.app.Activity
    androidx.activity.compose.BackHandler(enabled = contentFocused) { runCatching { navReq.getValue(selected).requestFocus() } }
    androidx.activity.compose.BackHandler(enabled = !contentFocused) { activity?.finish() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(0f to Color(0xFF0B0F18), 0.55f to Color(0xFF070A11), 1f to Color(0xFF04060B)))
            .drawBehind {
                drawRect(
                    Brush.radialGradient(
                        0f to Color(0x472F6FB0), 0.35f to Color(0x2E2F6FB0), 0.65f to Color(0x122F6FB0), 1f to Color.Transparent,
                        center = Offset(160.dp.toPx(), 60.dp.toPx()), radius = 380.dp.toPx(),
                    ),
                )
            },
    ) {
        // ---- left: logo, title, section nav, version
        val density = androidx.compose.ui.platform.LocalDensity.current
        val idx = sections.indexOf(selected)
        val barY by animateFloatAsState(
            with(density) { (NAV_TOP + NAV_PITCH * idx + 9.dp).toPx() },
            spring(dampingRatio = 0.8f, stiffness = 500f), label = "bar",
        )
        Box(Modifier.fillMaxHeight().width(232.dp)) {
            Image(painterResource(R.drawable.lumentv_mark), null, Modifier.offset(36.dp, 26.dp).size(24.dp))
            T("Settings", 26.sp, FontWeight.ExtraBold, Color.White, Modifier.offset(36.dp, 74.dp))
            T("LumenTV preferences", 11.5.sp, FontWeight.Medium, Muted, Modifier.offset(36.dp, 112.dp))
            Box(
                Modifier.offset(24.dp, 0.dp).size(3.dp, 16.dp)
                    .graphicsLayer { translationY = barY }
                    .background(Accent, RoundedCornerShape(2.dp)),
            )
            Column(
                Modifier.offset(36.dp, NAV_TOP).width(184.dp)
                    .focusProperties { enter = { navReq.getValue(selected) } }
                    .focusGroup(),
            ) {
                sections.forEach { s ->
                    NavItem(s, s == selected, navReq.getValue(s)) { selected = s }
                }
            }
            T("LumenTV ${Updater.currentVersion}", 10.sp, FontWeight.SemiBold, Color(0x998A93A6), Modifier.offset(36.dp, 503.dp))
        }

        // ---- right: the selected section
        Column(
            Modifier
                .padding(start = 252.dp, end = 40.dp, top = 72.dp)
                .fillMaxSize()
                .onFocusChanged { contentFocused = it.hasFocus }
                .focusProperties {
                    enter = { firstRow }
                    exit = { dir ->
                        when (dir) {
                            androidx.compose.ui.focus.FocusDirection.Left -> navReq.getValue(selected)
                            androidx.compose.ui.focus.FocusDirection.Right,
                            androidx.compose.ui.focus.FocusDirection.Up,
                            androidx.compose.ui.focus.FocusDirection.Down -> FocusRequester.Cancel
                            else -> FocusRequester.Default
                        }
                    }
                }
                .focusGroup(),
        ) {
            T(selected.title, 20.sp, FontWeight.ExtraBold)
            T(selected.subtitle, 11.5.sp, FontWeight.Medium, Muted, Modifier.padding(top = 3.dp))
            androidx.compose.runtime.key(selected) {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f).padding(top = 12.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 4.dp, bottom = 40.dp, start = 4.dp, end = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (selected) {
                        Section.DISPLAY -> {
                            item { Box(Modifier.focusRequester(firstRow)) {
                                ToggleRow("Show clock", "Time in the top-right corner", settings.showClock) {
                                    scope.launch { UiPrefs.setShowClock(context, it) }
                                }
                            } }
                            item {
                                ToggleRow("New on your servers", "Recently added titles first on Home, marked New", settings.showNew) {
                                    scope.launch { UiPrefs.setShowNew(context, it) }
                                }
                            }
                            item {
                                ToggleRow("Show weather", "Weather and the hourly forecast at the top of Home", settings.showWeather) {
                                    scope.launch { UiPrefs.setShowWeather(context, it) }
                                }
                            }
                            item {
                                ToggleRow("Weather animations", "Animated background effects", settings.weatherEffects) {
                                    scope.launch { UiPrefs.setWeatherEffects(context, it) }
                                }
                            }
                            item {
                                ToggleRow("Fahrenheit", "Show temperature in °F instead of °C", settings.tempUnit == "F") {
                                    scope.launch { UiPrefs.setTempUnit(context, if (it) "F" else "C") }
                                }
                            }
                            // now playing + notifications (both fed by LumenNotificationListener)
                            item {
                                ToggleRow("Now playing", "What's playing in another app, under the clock, with play / pause", settings.showNowPlaying) {
                                    scope.launch { UiPrefs.setShowNowPlaying(context, it) }
                                }
                            }
                            item {
                                ToggleRow("Notifications", "A bell by the clock when the system or an app has something to say", settings.showNotifications) {
                                    scope.launch { UiPrefs.setShowNotifications(context, it) }
                                }
                            }
                            item {
                                val access = rememberNotificationAccess()
                                NavRow("Notification access", access.subtitle, access.onClick)
                            }
                        }
                        Section.SOUND -> {
                            item { Box(Modifier.focusRequester(firstRow)) {
                                ToggleRow("Navigation sound", "Soft chime when moving between items", settings.navSound) {
                                    scope.launch { UiPrefs.setNavSound(context, it) }
                                }
                            } }
                            item { SoundVolumeRow(enabled = settings.navSound, level = settings.navSoundLevel) }
                        }
                        Section.MEDIA -> item { Box(Modifier.focusRequester(firstRow)) { MediaServerRows() } }
                        Section.WIFI -> item { Box(Modifier.focusRequester(firstRow)) { WifiSection() } }
                        Section.QUICK -> item { QuickControlsSection(firstRow) }
                        Section.DEVICE -> {
                            item { Box(Modifier.focusRequester(firstRow)) { ScreensaverRow() } }
                            item { SleepTimeoutRow() }
                            item { StartupAppRow(orderedApps, settings.startupApp) }
                        }
                        Section.APPS -> when {
                            apps == null -> item { T("Loading apps…", 11.5.sp, FontWeight.Medium, Muted) }
                            orderedApps.isEmpty() -> item { T("No launchable apps found.", 11.5.sp, FontWeight.Medium, Muted) }
                            else -> items(orderedApps, key = { it.packageName }) { app ->
                                val hidden = app.packageName in settings.hiddenApps
                                Box(if (app.packageName == orderedApps.first().packageName) Modifier.focusRequester(firstRow) else Modifier) { AppRow(
                                    app = app,
                                    hidden = hidden,
                                    onToggleHidden = { scope.launch { UiPrefs.toggleHidden(context, app.packageName) } },
                                    onMove = { up -> moveWithSeed(scope, context, orderedApps, app.packageName, up) },
                                ) }
                            }
                        }
                        Section.ABOUT -> {
                            item { Box(Modifier.focusRequester(firstRow)) { UpdateRow() } }
                            item { CreditRow() }
                        }
                    }
                }
            }
        }
    }
}

/** One section in the left nav: moving onto it shows that section; Right / OK enters it. */
@Composable
private fun NavItem(section: Section, selected: Boolean, req: FocusRequester, onFocus: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val ring by animateFloatAsState(if (focused) 1f else 0f, androidx.compose.animation.core.tween(120), label = "ring")
    val sel by animateFloatAsState(if (selected) 1f else 0f, androidx.compose.animation.core.tween(120), label = "sel")
    val fg = if (selected || focused) Color.White else Color(0x8CEEF1F6)
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    Row(
        Modifier
            .padding(bottom = 4.dp)
            .focusRequester(req)
            .onFocusChanged { val f = it.isFocused; if (f && !focused) onFocus(); focused = f }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                val ok = ev.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || ev.keyCode == KeyEvent.KEYCODE_ENTER
                when {
                    !ok -> false
                    // move on key-UP: moving on key-down would hand the matching key-up to the
                    // row that just took focus, and that row would treat it as a click
                    ev.action == KeyEvent.ACTION_UP -> { focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Right); true }
                    else -> true
                }
            }
            .focusable()
            .fillMaxWidth()
            .height(34.dp)
            .drawBehind {
                if (sel + ring <= 0.001f) return@drawBehind
                val cr = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx())
                drawRoundRect(Color.White.copy(alpha = 0.07f * sel + 0.05f * ring), cornerRadius = cr)
                val w = (1f + ring).dp.toPx()
                drawRoundRect(
                    androidx.compose.ui.graphics.lerp(Color.White.copy(alpha = 0.06f * sel), Accent, ring),
                    topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(cr.x - w / 2),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(w),
                )
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.Canvas(Modifier.size(15.dp)) { drawSectionIcon(section, fg.copy(alpha = fg.alpha * 0.85f)) }
        T(section.title, 13.sp, FontWeight.SemiBold, fg, Modifier.padding(start = 10.dp))
    }
}

/** Minimal stroke icons for the nav (drawn, no assets) — LumenPlay's set. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSectionIcon(s: Section, c: Color) {
    val u = size.width / 16f
    val st = androidx.compose.ui.graphics.drawscope.Stroke(1.4f * u, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    fun rr(x: Float, y: Float, w: Float, h: Float, r: Float = 2f) =
        drawRoundRect(c, Offset(x * u, y * u), Size(w * u, h * u), androidx.compose.ui.geometry.CornerRadius(r * u), style = st)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
        drawLine(c, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), 1.4f * u, androidx.compose.ui.graphics.StrokeCap.Round)
    when (s) {
        Section.DISPLAY -> { rr(1.5f, 2f, 13f, 9f); line(5f, 14f, 11f, 14f) }
        Section.SOUND -> {
            drawPath(
                androidx.compose.ui.graphics.Path().apply {
                    moveTo(1.5f * u, 6f * u); lineTo(4.5f * u, 6f * u); lineTo(8f * u, 3f * u); lineTo(8f * u, 13f * u)
                    lineTo(4.5f * u, 10f * u); lineTo(1.5f * u, 10f * u); close()
                },
                c, style = st,
            )
            drawArc(c, -50f, 100f, false, Offset(7f * u, 5f * u), Size(6f * u, 6f * u), style = st)
            drawArc(c, -50f, 100f, false, Offset(6.5f * u, 2.5f * u), Size(9f * u, 11f * u), style = st)
        }
        Section.MEDIA -> {
            rr(2f, 2.5f, 12f, 4.5f); rr(2f, 9f, 12f, 4.5f)
            drawCircle(c, 0.8f * u, Offset(4.5f * u, 4.75f * u)); drawCircle(c, 0.8f * u, Offset(4.5f * u, 11.25f * u))
        }
        Section.WIFI -> {
            drawArc(c, -135f, 90f, false, Offset(1f * u, 3.5f * u), Size(14f * u, 14f * u), style = st)
            drawArc(c, -135f, 90f, false, Offset(4.25f * u, 6.75f * u), Size(7.5f * u, 7.5f * u), style = st)
            drawCircle(c, 1f * u, Offset(8f * u, 11.5f * u))
        }
        Section.QUICK -> { line(2f, 5f, 14f, 5f); line(2f, 11f, 14f, 11f); drawCircle(c, 1.9f * u, Offset(10.5f * u, 5f * u)); drawCircle(c, 1.9f * u, Offset(5.5f * u, 11f * u)) }
        Section.DEVICE -> {
            drawArc(c, -60f, 300f, false, Offset(2.5f * u, 3f * u), Size(11f * u, 11f * u), style = st)
            line(8f, 1.8f, 8f, 7.5f)
        }
        Section.APPS -> { rr(2f, 2f, 5f, 5f, 1.5f); rr(9f, 2f, 5f, 5f, 1.5f); rr(2f, 9f, 5f, 5f, 1.5f); rr(9f, 9f, 5f, 5f, 1.5f) }
        Section.ABOUT -> {
            drawCircle(c, 6.5f * u, Offset(8f * u, 8f * u), style = st)
            line(8f, 7.3f, 8f, 11.5f)
            drawCircle(c, 0.9f * u, Offset(8f * u, 4.9f * u))
        }
    }
}

private fun moveWithSeed(
    scope: CoroutineScope,
    context: android.content.Context,
    currentOrder: List<AppEntry>,
    pkg: String,
    up: Boolean,
) {
    scope.launch {
        if (UiPrefs.read(context).appOrder.isEmpty()) {
            UiPrefs.setAppOrder(context, currentOrder.map { it.packageName })
        }
        UiPrefs.moveApp(context, pkg, up)
    }
}

/** A glassy card row that is focusable and fires onClick on DPAD-center / Enter. */
@Composable
private fun CardRow(
    onClick: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.012f else 1f, spring(dampingRatio = 0.75f, stiffness = 900f), label = "s")
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .scale(scale)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .onKeyEvent { e ->
                if (e.nativeKeyEvent.action == KeyEvent.ACTION_UP &&
                    (e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                        e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ENTER ||
                        e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                ) { onClick(); true } else false
            }
            .background(if (focused) CardFocusedBg else CardBg, shape)
            .border(if (focused) 2.dp else 1.dp, if (focused) Accent else BorderC, shape)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun ToggleRow(title: String, subtitle: String, value: Boolean, onChange: (Boolean) -> Unit) {
    CardRow(onClick = { onChange(!value) }) {
        Column(Modifier.weight(1f)) {
            T(title, 13.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            T(subtitle, 10.5.sp, FontWeight.Medium, Muted)
        }
        Spacer(Modifier.width(12.dp))
        TogglePill(value)
    }
}

@Composable
private fun NavRow(title: String, subtitle: String, onClick: () -> Unit) {
    CardRow(onClick = onClick) {
        Column(Modifier.weight(1f)) {
            T(title, 13.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            T(subtitle, 10.5.sp, FontWeight.Medium, Muted)
        }
        T("›", 16.sp, FontWeight.Medium, Muted)
    }
}

// Device power-off (standby) presets: label -> milliseconds. -1 = "Never" (Android TV's own value).
// This is Android TV's "Put device to sleep": the stick goes to standby and, with HDMI-CEC
// auto-device-off on, sends the TV to standby too. (The screensaver start is a separate setting.)
private const val NEVER = -1
private val SLEEP_PRESETS: List<Pair<String, Int>> = listOf(
    "5 min" to 300_000,
    "15 min" to 900_000,
    "30 min" to 1_800_000,
    "1 hour" to 3_600_000,
    "2 hours" to 7_200_000,
    "4 hours" to 14_400_000,
    "Never" to NEVER,
)

/** Current device-off timeout (ms) from Settings.Secure "sleep_timeout"; -1 = never. */
private fun readSleepTimeout(context: Context): Int =
    runCatching { Settings.Secure.getInt(context.contentResolver, "sleep_timeout") }
        .getOrNull()?.takeIf { it != 0 } ?: 1_800_000

private enum class SleepWrite { OK, DENIED, SCREENSAVER_NOT_ADJUSTED }

/**
 * Set when the DEVICE goes to standby (Settings.Secure "sleep_timeout", needs
 * WRITE_SECURE_SETTINGS). The screensaver start ("screen_off_timeout") is left alone,
 * except it's pulled in if it would otherwise start after the device is already off —
 * if that second write fails it's reported instead of silently ignored.
 */
private fun applySleepTimeout(context: Context, ms: Int): SleepWrite {
    val resolver = context.contentResolver
    try {
        Settings.Secure.putInt(resolver, "sleep_timeout", ms)
    } catch (e: SecurityException) {
        Log.w("SettingsActivity", "sleep_timeout write denied", e)
        return SleepWrite.DENIED
    }
    if (ms > 0) {
        val ok = runCatching {
            val screensaverAt = Settings.System.getInt(resolver, "screen_off_timeout")
            if (screensaverAt > ms) Settings.System.putInt(resolver, "screen_off_timeout", ms) else true
        }.onFailure { Log.w("SettingsActivity", "screen_off_timeout write failed", it) }.getOrDefault(false)
        if (!ok) return SleepWrite.SCREENSAVER_NOT_ADJUSTED
    }
    return SleepWrite.OK
}

/** Preset label for a value: exact "Never", else nearest duration. */
private fun sleepLabelFor(ms: Int): String =
    if (ms < 0) "Never"
    else SLEEP_PRESETS.filter { it.second > 0 }
        .minByOrNull { kotlin.math.abs(it.second.toLong() - ms.toLong()) }?.first ?: "30 min"

/** A tappable row that cycles through sleep-timeout presets and writes them to the system. */
@Composable
private fun SleepTimeoutRow() {
    val context = LocalContext.current

    // Source of truth is the live system value (Settings.Secure "sleep_timeout").
    var ms by remember { mutableStateOf(readSleepTimeout(context)) }
    var denied by remember {
        mutableStateOf(
            context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") !=
                PackageManager.PERMISSION_GRANTED,
        )
    }

    var screensaverWarn by remember { mutableStateOf(false) }
    val label = sleepLabelFor(ms)
    val subtitle = when {
        denied -> "Can't change it — grant permission via adb"
        screensaverWarn -> "Set — but the screensaver delay couldn't be shortened to match"
        ms < 0 -> "Device stays on"
        else -> "Device and TV power off after $label idle"
    }

    CardRow(onClick = {
        val curIdx = SLEEP_PRESETS.indexOfFirst { it.first == label }.coerceAtLeast(0)
        val next = SLEEP_PRESETS[(curIdx + 1) % SLEEP_PRESETS.size]
        val result = applySleepTimeout(context, next.second)
        denied = result == SleepWrite.DENIED
        screensaverWarn = result == SleepWrite.SCREENSAVER_NOT_ADJUSTED
        if (!denied) ms = next.second
    }) {
        Column(Modifier.weight(1f)) {
            T("Turn off device after", 13.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            T(subtitle, 10.5.sp, FontWeight.Medium, Muted)
        }
        Spacer(Modifier.width(16.dp))
        ValuePill(label)
    }
}

// Screensaver start presets (Settings.System "screen_off_timeout"): label -> ms.
private val SCREENSAVER_PRESETS: List<Pair<String, Int>> = listOf(
    "2 min" to 120_000,
    "5 min" to 300_000,
    "10 min" to 600_000,
    "15 min" to 900_000,
    "30 min" to 1_800_000,
    "1 hour" to 3_600_000,
)

private fun readScreensaverTimeout(context: Context): Int =
    runCatching { Settings.System.getInt(context.contentResolver, "screen_off_timeout") }.getOrDefault(300_000)

/** "Start screensaver after": cycles presets and writes the system idle delay. */
@Composable
private fun ScreensaverRow() {
    val context = LocalContext.current
    var ms by remember { mutableStateOf(readScreensaverTimeout(context)) }
    var denied by remember { mutableStateOf(false) }
    val label = SCREENSAVER_PRESETS.minByOrNull { kotlin.math.abs(it.second.toLong() - ms) }!!.first
    CardRow(onClick = {
        val i = SCREENSAVER_PRESETS.indexOfFirst { it.first == label }
        val next = SCREENSAVER_PRESETS[(i + 1) % SCREENSAVER_PRESETS.size]
        val ok = runCatching { Settings.System.putInt(context.contentResolver, "screen_off_timeout", next.second) }
            .onFailure { Log.w("SettingsActivity", "screen_off_timeout write failed", it) }
            .getOrDefault(false)
        denied = !ok
        if (ok) ms = next.second
    }) {
        Column(Modifier.weight(1f)) {
            T("Start screensaver after", 13.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            T(
                if (denied) "Can't change it — grant permission via adb" else "Screensaver starts after $label without a key press",
                10.5.sp, FontWeight.Medium, Muted,
            )
        }
        Spacer(Modifier.width(16.dp))
        ValuePill(label)
    }
}

/** One line per kind: "Plex · via LumenPlay", or the setup hint when nothing is connected. */
internal fun serversSummary(c: LumenConfig?): String {
    if (c == null) return "…"
    if (com.ribin.lumentv.demo.DemoMode.active) return com.ribin.lumentv.demo.DemoMode.SERVERS_SUMMARY
    val parts = listOfNotNull(
        if (c.plexReady()) "Plex" + (if (c.plexState() == LocalServer.LINKED) " (via LumenPlay)" else "") + (if (c.plexPaused) " (off)" else "") else null,
        if (c.jellyfinReady()) "Jellyfin" + (if (c.jellyfinState() == LocalServer.LINKED) " (via LumenPlay)" else "") + (if (c.jellyfinPaused) " (off)" else "") else null,
        if (c.embyReady()) "Emby (via LumenPlay)" + (if (c.embyPaused) " (off)" else "") else null,
    )
    return if (parts.isEmpty()) "Connect Plex and Jellyfin for Continue Watching" else "Connected: " + parts.joinToString(" · ")
}

/** Media servers (Setup) + the LumenPlay easy link status / re-sync. */
@Composable
private fun MediaServerRows() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var config by remember { mutableStateOf<LumenConfig?>(null) }
    var linkMsg by remember { mutableStateOf<String?>(null) }
    val demo = com.ribin.lumentv.demo.DemoMode.active // debug demo mode: fake servers, no reads / syncs
    var linkAvailable by remember { mutableStateOf(demo || LumenPlayLink.isAvailable(context)) }
    var playInstalled by remember { mutableStateOf(demo || LumenPlayInstaller.isInstalled(context)) }
    // re-read on every resume (back from Setup, or from installing LumenPlay)
    androidx.compose.runtime.LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            config = if (demo) com.ribin.lumentv.demo.DemoMode.config else SettingsStore.read(context)
            if (!demo) {
                val nowLinked = LumenPlayLink.isAvailable(context)
                playInstalled = LumenPlayInstaller.isInstalled(context)
                // just installed: pick its servers up right away
                if (nowLinked && !linkAvailable && LumenPlayLink.sync(context, refreshLinked = true)) config = SettingsStore.read(context)
                linkAvailable = nowLinked
            }
        }
    }
    // the installer finishes AFTER its prompt closes (our resume): re-check once it reports success
    val installState by LumenPlayInstaller.state.collectAsState()
    androidx.compose.runtime.LaunchedEffect(installState) {
        if (!demo && installState == LumenPlayInstaller.State.Done) {
            playInstalled = LumenPlayInstaller.isInstalled(context)
            val nowLinked = LumenPlayLink.isAvailable(context)
            if (nowLinked && LumenPlayLink.sync(context, refreshLinked = true)) config = SettingsStore.read(context)
            linkAvailable = nowLinked
        }
    }
    // opening Settings refreshes copies that came from LumenPlay and fills missing kinds
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (!demo && linkAvailable && LumenPlayLink.sync(context, refreshLinked = true)) config = SettingsStore.read(context)
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        NavRow("Media servers", serversSummary(config)) {
            context.startActivity(Intent(context, SetupActivity::class.java))
        }
        if (linkAvailable) {
            val c = config
            val linked = c != null && (c.plexState() == LocalServer.LINKED || c.jellyfinState() == LocalServer.LINKED)
            CardRow(onClick = {
                if (!demo) scope.launch {
                    linkMsg = "Checking LumenPlay…"
                    SettingsStore.clearRemoved(context) // an explicit Sync brings removed servers back
                    val changed = LumenPlayLink.sync(context, refreshLinked = true)
                    config = SettingsStore.read(context)
                    linkMsg = if (changed) "Imported servers from LumenPlay" else "Up to date"
                }
            }) {
                Column(Modifier.weight(1f)) {
                    T(if (linked) "Connected via LumenPlay" else "LumenPlay", 13.sp, FontWeight.SemiBold)
                    Spacer(Modifier.height(3.dp))
                    T(
                        linkMsg ?: if (linked) "Servers signed in to LumenPlay are used here too" else "Use the servers signed in to LumenPlay",
                        10.5.sp, FontWeight.Medium, Muted,
                    )
                }
                Spacer(Modifier.width(16.dp))
                ValuePill(if (linked) "Linked" else "Sync")
            }
            OpenInRow()
        }
        if (!playInstalled) GetLumenPlayRow()
    }
}

/** Shown while LumenPlay isn't installed: download + install it from its GitHub releases. */
@Composable
private fun GetLumenPlayRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by LumenPlayInstaller.state.collectAsState()
    val busy = state is LumenPlayInstaller.State.Checking || state is LumenPlayInstaller.State.Downloading ||
        state is LumenPlayInstaller.State.Installing
    CardRow(onClick = { if (!busy) scope.launch { LumenPlayInstaller.start(context) } }) {
        // LumenPlay's own "Spectrum" icon (bundled: there's no installed app to read it from yet)
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(7.dp))) {
            Image(painterResource(R.drawable.lumenplay_icon_bg), null, Modifier.fillMaxSize())
            Image(painterResource(R.drawable.lumenplay_icon_fg), null, Modifier.fillMaxSize().scale(1.45f))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            T("Get LumenPlay", 13.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            T(LumenPlayInstaller.describe(state), 10.5.sp, FontWeight.Medium, Muted)
        }
        Spacer(Modifier.width(16.dp))
        ValuePill(
            when (state) {
                is LumenPlayInstaller.State.Downloading -> "${((state as LumenPlayInstaller.State.Downloading).progress * 100).toInt()}%"
                LumenPlayInstaller.State.Checking, LumenPlayInstaller.State.Installing -> "…"
                is LumenPlayInstaller.State.Failed -> "Retry"
                else -> "Install"
            },
        )
    }
}

/**
 * "Open at startup": None, or one app that LumenTV opens once after the device boots (see
 * BootLaunch). OK unfolds the choices right under the row; picking one (or Back) folds them.
 */
@Composable
private fun StartupAppRow(apps: List<AppEntry>, current: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    val head = remember { FocusRequester() }
    val firstOption = remember { FocusRequester() }
    // focus goes back to the row BEFORE the options leave composition, so it is never lost
    val fold = { runCatching { head.requestFocus() }; open = false }
    androidx.activity.compose.BackHandler(enabled = open) { fold() }
    androidx.compose.runtime.LaunchedEffect(open) { if (open) runCatching { firstOption.requestFocus() } }
    val label = apps.firstOrNull { it.packageName == current }?.label
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.focusRequester(head)) {
            CardRow(onClick = { if (open) fold() else open = true }) {
                Column(Modifier.weight(1f)) {
                    T("Open at startup", 13.sp, FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    T(
                        when {
                            current.isBlank() -> "Stay on Home after the device boots"
                            label == null -> "The chosen app isn't installed any more, so Home stays"
                            else -> "Opens once after the device boots · any key cancels"
                        },
                        10.5.sp, FontWeight.Medium, Muted,
                    )
                }
                Spacer(Modifier.width(16.dp))
                ValuePill(label ?: "None")
            }
        }
        if (open) {
            val pick: (String) -> Unit = { pkg -> scope.launch { UiPrefs.setStartupApp(context, pkg) }; fold() }
            Box(Modifier.focusRequester(firstOption)) { StartupOption("None", null, current.isBlank()) { pick("") } }
            apps.forEach { app -> StartupOption(app.label, app.icon, app.packageName == current) { pick(app.packageName) } }
        }
    }
}

@Composable
private fun StartupOption(label: String, icon: ImageBitmap?, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.padding(start = 22.dp)) {
        CardRow(onClick = onClick) {
            Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))) {
                if (icon != null) Image(bitmap = icon, contentDescription = null, modifier = Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(12.dp))
            T(label, 12.5.sp, FontWeight.SemiBold, Color.White, Modifier.weight(1f))
            if (selected) T("✓", 13.sp, FontWeight.Bold, Accent)
        }
    }
}

/** "Open titles in: LumenPlay / Server app" — where Continue Watching cards open. */
@Composable
private fun OpenInRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by rememberUiSettings()
    val inPlay = settings.openIn == OPEN_IN_LUMENPLAY
    CardRow(onClick = {
        scope.launch { UiPrefs.setOpenIn(context, if (inPlay) OPEN_IN_SERVER_APP else OPEN_IN_LUMENPLAY) }
    }) {
        Column(Modifier.weight(1f)) {
            T("Open titles in", 13.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            T(
                if (inPlay) "Continue Watching resumes in LumenPlay" else "Continue Watching opens the Plex / Jellyfin app",
                10.5.sp, FontWeight.Medium, Muted,
            )
        }
        Spacer(Modifier.width(16.dp))
        ValuePill(if (inPlay) "LumenPlay" else "Server app")
    }
}

/** "LumenTV x.y.z" + check / download / install updates from GitHub Releases. */
@Composable
private fun UpdateRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Updater.state.collectAsState()
    val busy = state is Updater.State.Checking || state is Updater.State.Downloading || state is Updater.State.Installing
    CardRow(onClick = { if (!busy) scope.launch { Updater.primaryAction(context) } }) {
        Column(Modifier.weight(1f)) {
            T("Check for updates", 13.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            T(Updater.describe(state), 10.5.sp, FontWeight.Medium, Muted)
        }
        Spacer(Modifier.width(16.dp))
        ValuePill("v${Updater.currentVersion}")
    }
}

/** Cycles Low → Medium → High and plays the chime at the new level as a preview. */
@Composable
private fun SoundVolumeRow(enabled: Boolean, level: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pool = remember {
        android.media.SoundPool.Builder().setMaxStreams(2).setAudioAttributes(
            android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
        ).build()
    }
    val soundId = remember { pool.load(context, R.raw.nav_move, 1) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { pool.release() } }
    val label = level.replaceFirstChar { it.uppercase() }
    CardRow(onClick = {
        val next = NAV_SOUND_LEVELS[(NAV_SOUND_LEVELS.indexOf(level) + 1) % NAV_SOUND_LEVELS.size]
        val v = navSoundVolume(next)
        runCatching { pool.play(soundId, v, v, 1, 0, 1f) }
        scope.launch { UiPrefs.setNavSoundLevel(context, next) }
    }) {
        Column(Modifier.weight(1f).alpha(if (enabled) 1f else 0.5f)) {
            T("Sound volume", 13.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            T(if (enabled) "Loudness of the navigation chime" else "Navigation sound is off", 10.5.sp, FontWeight.Medium, Muted)
        }
        Spacer(Modifier.width(16.dp))
        ValuePill(label)
    }
}

@Composable
private fun ValuePill(label: String) {
    Box(
        Modifier
            .height(26.dp)
            .background(Color(0x14FFFFFF), RoundedCornerShape(9.dp))
            .border(1.dp, Color(0x1AFFFFFF), RoundedCornerShape(9.dp))
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(label, 11.5.sp, FontWeight.Bold, Accent)
            T("›", 14.sp, FontWeight.Bold, Muted, Modifier.padding(start = 6.dp))
        }
    }
}

@Composable
private fun AppRow(app: AppEntry, hidden: Boolean, onToggleHidden: () -> Unit, onMove: (up: Boolean) -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(CardBg, shape)
            .border(1.dp, BorderC, shape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(28.dp).clip(RoundedCornerShape(7.dp)).alpha(if (hidden) 0.35f else 1f),
            contentAlignment = Alignment.Center,
        ) {
            val icon = app.icon
            if (icon != null) {
                Image(bitmap = icon, contentDescription = app.label, modifier = Modifier.fillMaxSize())
            } else {
                Box(Modifier.fillMaxSize().background(BorderC, RoundedCornerShape(10.dp)))
            }
        }
        Spacer(Modifier.width(16.dp))
        T(
            app.label, 12.5.sp, FontWeight.SemiBold,
            if (hidden) Muted else Color.White,
            Modifier.weight(1f).alpha(if (hidden) 0.7f else 1f),
        )
        Spacer(Modifier.width(12.dp))
        PillButton("↑") { onMove(true) }
        Spacer(Modifier.width(8.dp))
        PillButton("↓") { onMove(false) }
        Spacer(Modifier.width(10.dp))
        PillButton(if (hidden) "Show" else "Hide", minWidth = 52.dp, onClick = onToggleHidden)
    }
}

@Composable
private fun TogglePill(on: Boolean) {
    val track = if (on) OnColor else Color(0xFF3A4150)
    val scale by animateFloatAsState(if (on) 1f else 1f, label = "t")
    Box(
        Modifier
            .scale(scale)
            .width(44.dp)
            .height(22.dp)
            .background(track.copy(alpha = if (on) 0.16f else 0f), CircleShape)
            .border(1.5.dp, track, CircleShape)
            .padding(4.5.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(13.dp).background(track, CircleShape))
    }
}

@Composable
private fun PillButton(label: String, minWidth: androidx.compose.ui.unit.Dp = 30.dp, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, spring(dampingRatio = 0.6f, stiffness = 1100f), label = "s")
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .scale(scale)
            .widthIn(min = minWidth)
            .height(26.dp)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .onKeyEvent { e ->
                if (e.nativeKeyEvent.action == KeyEvent.ACTION_UP &&
                    (e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                        e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ENTER ||
                        e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                ) { onClick(); true } else false
            }
            .background(if (focused) Accent else Color(0x14FFFFFF), shape)
            .border(1.dp, if (focused) Accent else BorderC, shape)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        T(label, 11.sp, FontWeight.Bold, if (focused) Color(0xFF0A0E16) else Color.White)
    }
}

@Composable
private fun T(
    text: String,
    size: androidx.compose.ui.unit.TextUnit = 16.sp,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Color.White,
    modifier: Modifier = Modifier,
) {
    androidx.compose.foundation.text.BasicText(
        text = text,
        modifier = modifier,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(color = color, fontSize = size, fontWeight = weight, fontFamily = Manrope),
    )
}

/** Launchable apps (shared query with the dock) with sized icons (not full-res bitmaps). */
private fun loadLauncherApps(context: Context): List<AppEntry> {
    val pm = context.packageManager
    return queryLauncherActivities(context).map { (ri, _) ->
        val pkg = ri.activityInfo.packageName
        val label = ri.loadLabel(pm)?.toString()?.ifBlank { pkg } ?: pkg
        val icon: ImageBitmap? = runCatching {
            ri.loadIcon(pm)?.toBitmap(APP_ICON_PX, APP_ICON_PX)?.asImageBitmap()
        }.getOrNull()
        AppEntry(packageName = pkg, label = label, icon = icon)
    }
}
