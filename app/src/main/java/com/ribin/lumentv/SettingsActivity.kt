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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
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
private val CardBg = Color(0x0FFFFFFF)
private val CardFocusedBg = Color(0x1FFFFFFF)
private val BorderC = Color(0x1AFFFFFF)

private data class AppEntry(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?,
)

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

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0B0F18), Color(0xFF070A11), Color(0xFF04060B)),
                ),
            ),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 64.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 48.dp, bottom = 56.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(R.drawable.lumen_logo),
                        contentDescription = null,
                        modifier = Modifier.size(30.dp),
                    )
                    Spacer(Modifier.width(16.dp))
                    T("Settings", 32.sp, FontWeight.ExtraBold)
                }
                T("LumenTV preferences", 14.sp, FontWeight.Medium, Muted, Modifier.padding(start = 46.dp, top = 2.dp))
                Spacer(Modifier.height(26.dp))
                SectionLabel("Display")
            }

            item {
                ToggleRow("Show clock", "Time in the top-right corner", settings.showClock) {
                    scope.launch { UiPrefs.setShowClock(context, it) }
                }
            }
            item {
                ToggleRow("Show weather", "Temperature on the dashboard", settings.showWeather) {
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

            item {
                Spacer(Modifier.height(22.dp))
                SectionLabel("Sound")
            }
            item {
                ToggleRow("Navigation sound", "Soft chime when moving between items", settings.navSound) {
                    scope.launch { UiPrefs.setNavSound(context, it) }
                }
            }
            item { SoundVolumeRow(enabled = settings.navSound, level = settings.navSoundLevel) }

            item {
                Spacer(Modifier.height(22.dp))
                SectionLabel("Connections")
            }
            item { MediaServerRows() }

            item {
                Spacer(Modifier.height(22.dp))
                SectionLabel("Device")
            }
            item { SleepTimeoutRow() }

            item {
                Spacer(Modifier.height(22.dp))
                SectionLabel("Apps")
                T("Hide apps or reorder them in the dock", 13.sp, FontWeight.Normal, Muted, Modifier.padding(start = 2.dp, top = 2.dp, bottom = 8.dp))
            }

            when {
                apps == null -> item { T("Loading apps…", 14.sp, FontWeight.Normal, Muted) }
                orderedApps.isEmpty() -> item { T("No launchable apps found.", 14.sp, FontWeight.Normal, Muted) }
                else -> items(orderedApps, key = { it.packageName }) { app ->
                    val hidden = app.packageName in settings.hiddenApps
                    AppRow(
                        app = app,
                        hidden = hidden,
                        onToggleHidden = { scope.launch { UiPrefs.toggleHidden(context, app.packageName) } },
                        onMove = { up -> moveWithSeed(scope, context, orderedApps, app.packageName, up) },
                    )
                }
            }

            // About stays last, below the (long) Apps list
            item {
                Spacer(Modifier.height(22.dp))
                SectionLabel("About")
            }
            item { UpdateRow() }
            item { CreditRow() }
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

@Composable
private fun SectionLabel(text: String) {
    T(text.uppercase(), 12.sp, FontWeight.Bold, Accent, Modifier.padding(start = 2.dp, bottom = 10.dp))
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
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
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
            .padding(horizontal = 22.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun ToggleRow(title: String, subtitle: String, value: Boolean, onChange: (Boolean) -> Unit) {
    CardRow(onClick = { onChange(!value) }) {
        Column(Modifier.weight(1f)) {
            T(title, 17.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(3.dp))
            T(subtitle, 13.sp, FontWeight.Normal, Muted)
        }
        Spacer(Modifier.width(16.dp))
        TogglePill(value)
    }
}

@Composable
private fun NavRow(title: String, subtitle: String, onClick: () -> Unit) {
    CardRow(onClick = onClick) {
        Column(Modifier.weight(1f)) {
            T(title, 17.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(3.dp))
            T(subtitle, 13.sp, FontWeight.Normal, Muted)
        }
        T("›", 26.sp, FontWeight.Normal, Muted)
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
            T("Turn off device after", 17.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(3.dp))
            T(subtitle, 13.sp, FontWeight.Normal, Muted)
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
        if (c.plexReady()) "Plex" + (if (c.plexState() == LocalServer.LINKED) " (via LumenPlay)" else "") else null,
        if (c.jellyfinReady()) "Jellyfin" + (if (c.jellyfinState() == LocalServer.LINKED) " (via LumenPlay)" else "") else null,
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
    val linkAvailable = remember { demo || LumenPlayLink.isAvailable(context) }
    // re-read on every resume (back from Setup)
    androidx.compose.runtime.LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            config = if (demo) com.ribin.lumentv.demo.DemoMode.config else SettingsStore.read(context)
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
                    val changed = LumenPlayLink.sync(context, refreshLinked = true)
                    config = SettingsStore.read(context)
                    linkMsg = if (changed) "Imported servers from LumenPlay" else "Up to date"
                }
            }) {
                Column(Modifier.weight(1f)) {
                    T(if (linked) "Connected via LumenPlay" else "LumenPlay", 17.sp, FontWeight.SemiBold)
                    Spacer(Modifier.height(3.dp))
                    T(
                        linkMsg ?: if (linked) "Servers signed in to LumenPlay are used here too" else "Use the servers signed in to LumenPlay",
                        13.sp, FontWeight.Normal, Muted,
                    )
                }
                Spacer(Modifier.width(16.dp))
                ValuePill(if (linked) "Linked" else "Sync")
            }
            OpenInRow()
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
            T("Open titles in", 17.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(3.dp))
            T(
                if (inPlay) "Continue Watching resumes in LumenPlay" else "Continue Watching opens the Plex / Jellyfin app",
                13.sp, FontWeight.Normal, Muted,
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
            T("Check for updates", 17.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(3.dp))
            T(Updater.describe(state), 13.sp, FontWeight.Normal, Muted)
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
            T("Sound volume", 17.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(3.dp))
            T(if (enabled) "Loudness of the navigation chime" else "Navigation sound is off", 13.sp, FontWeight.Normal, Muted)
        }
        Spacer(Modifier.width(16.dp))
        ValuePill(label)
    }
}

@Composable
private fun ValuePill(label: String) {
    Box(
        Modifier
            .background(Color(0x14FFFFFF), RoundedCornerShape(10.dp))
            .border(1.dp, BorderC, RoundedCornerShape(10.dp))
            .padding(horizontal = 18.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        T(label, 14.sp, FontWeight.SemiBold, Accent)
    }
}

@Composable
private fun AppRow(app: AppEntry, hidden: Boolean, onToggleHidden: () -> Unit, onMove: (up: Boolean) -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(CardBg, shape)
            .border(1.dp, BorderC, shape)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)).alpha(if (hidden) 0.35f else 1f),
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
            app.label, 16.sp, FontWeight.Medium,
            if (hidden) Muted else Color.White,
            Modifier.weight(1f).alpha(if (hidden) 0.7f else 1f),
        )
        Spacer(Modifier.width(12.dp))
        PillButton("↑") { onMove(true) }
        Spacer(Modifier.width(8.dp))
        PillButton("↓") { onMove(false) }
        Spacer(Modifier.width(10.dp))
        PillButton(if (hidden) "Show" else "Hide", minWidth = 68.dp, onClick = onToggleHidden)
    }
}

@Composable
private fun TogglePill(on: Boolean) {
    val track = if (on) OnColor else Color(0xFF3A4150)
    val scale by animateFloatAsState(if (on) 1f else 1f, label = "t")
    Box(
        Modifier
            .scale(scale)
            .width(62.dp)
            .height(30.dp)
            .background(track.copy(alpha = if (on) 0.28f else 0.18f), CircleShape)
            .border(1.5.dp, track, CircleShape)
            .padding(4.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(22.dp).background(track, CircleShape))
    }
}

@Composable
private fun PillButton(label: String, minWidth: androidx.compose.ui.unit.Dp = 40.dp, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, spring(dampingRatio = 0.6f, stiffness = 1100f), label = "s")
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier
            .scale(scale)
            .widthIn(min = minWidth)
            .height(38.dp)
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
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        T(label, 14.sp, FontWeight.SemiBold, if (focused) Color(0xFF0A0E16) else Color.White)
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
