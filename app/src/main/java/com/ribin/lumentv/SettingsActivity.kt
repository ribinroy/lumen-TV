package com.ribin.lumentv

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Display-settings screen for LumenTV. Launch via Intent(context, SettingsActivity::class.java). */
class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SettingsScreen() }
    }
}

private val Bg = Color(0xFF05070D)
private val RowBg = Color(0xFF11141D)
private val RowBgFocused = Color(0xFF1C2130)
private val Accent = Color(0xFFE3B341)
private val Border = Color(0xFF2A2F3C)
private val Muted = Color(0xFF8A93A6)
private val OnColor = Color(0xFF6FCF97)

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

    // Query installed launcher apps once, off the main thread.
    val apps by produceState<List<AppEntry>?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { loadLauncherApps(context.packageManager) }
    }

    // Build the display order: saved appOrder first, remainder alphabetical.
    val orderedApps = remember(apps, settings.appOrder) {
        val list = apps ?: emptyList()
        val byPkg = list.associateBy { it.packageName }
        val ordered = settings.appOrder.mapNotNull { byPkg[it] }
        val remainder = list
            .filter { it.packageName !in settings.appOrder }
            .sortedBy { it.label.lowercase() }
        ordered + remainder
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            .padding(horizontal = 48.dp, vertical = 36.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            LabelText("Settings", size = 34.sp, weight = FontWeight.Bold)
            Spacer(Modifier.height(20.dp))
        }

        item {
            ToggleRow(
                title = "Show clock",
                subtitle = "Display the clock in the top-right corner",
                value = settings.showClock,
            ) { scope.launch { UiPrefs.setShowClock(context, it) } }
        }
        item {
            ToggleRow(
                title = "Show weather",
                subtitle = "Display current weather on the dashboard",
                value = settings.showWeather,
            ) { scope.launch { UiPrefs.setShowWeather(context, it) } }
        }
        item {
            ToggleRow(
                title = "Weather animations",
                subtitle = "Animated weather effects in the background",
                value = settings.weatherEffects,
            ) { scope.launch { UiPrefs.setWeatherEffects(context, it) } }
        }

        item {
            Spacer(Modifier.height(24.dp))
            LabelText("Connections", size = 22.sp, weight = FontWeight.SemiBold, color = Accent)
            Spacer(Modifier.height(10.dp))
            FocusableRow(onClick = { context.startActivity(Intent(context, SetupActivity::class.java)) }) {
                Column(modifier = Modifier.weight(1f)) {
                    LabelText("Media servers", size = 17.sp, weight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    LabelText("Connect Plex and Jellyfin for Continue Watching", size = 12.sp, color = Muted)
                }
                LabelText("›", size = 24.sp, color = Muted)
            }
        }

        item {
            Spacer(Modifier.height(24.dp))
            LabelText("Apps", size = 22.sp, weight = FontWeight.SemiBold, color = Accent)
            Spacer(Modifier.height(4.dp))
            LabelText(
                "Hide apps or reorder them in the dock",
                size = 13.sp,
                color = Muted,
            )
            Spacer(Modifier.height(10.dp))
        }

        if (apps == null) {
            item { LabelText("Loading apps…", size = 14.sp, color = Muted) }
        } else if (orderedApps.isEmpty()) {
            item { LabelText("No launchable apps found.", size = 14.sp, color = Muted) }
        } else {
            items(orderedApps, key = { it.packageName }) { app ->
                val hidden = app.packageName in settings.hiddenApps
                AppRow(
                    app = app,
                    hidden = hidden,
                    onToggleHidden = {
                        scope.launch { UiPrefs.toggleHidden(context, app.packageName) }
                    },
                    onMove = { up ->
                        moveWithSeed(scope, context, orderedApps, app.packageName, up)
                    },
                )
            }
        }
    }
}

/** Seed appOrder from the current displayed order if empty, then move one slot. */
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
private fun ToggleRow(
    title: String,
    subtitle: String,
    value: Boolean,
    onChange: (Boolean) -> Unit,
) {
    FocusableRow(onClick = { onChange(!value) }) {
        Column(modifier = Modifier.weight(1f)) {
            LabelText(title, size = 17.sp, weight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            LabelText(subtitle, size = 12.sp, color = Muted)
        }
        Spacer(Modifier.width(16.dp))
        TogglePill(on = value)
    }
}

@Composable
private fun AppRow(
    app: AppEntry,
    hidden: Boolean,
    onToggleHidden: () -> Unit,
    onMove: (up: Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(RowBg, RoundedCornerShape(14.dp))
            .border(1.dp, Border, RoundedCornerShape(14.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(8.dp))
                .alpha(if (hidden) 0.4f else 1f),
            contentAlignment = Alignment.Center,
        ) {
            val icon = app.icon
            if (icon != null) {
                androidx.compose.foundation.Image(
                    bitmap = icon,
                    contentDescription = app.label,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Border, RoundedCornerShape(8.dp)),
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        LabelText(
            app.label,
            size = 16.sp,
            weight = FontWeight.Medium,
            color = if (hidden) Muted else Color.White,
            modifier = Modifier
                .weight(1f)
                .alpha(if (hidden) 0.6f else 1f),
        )
        Spacer(Modifier.width(12.dp))
        SmallButton(label = "↑") { onMove(true) }
        Spacer(Modifier.width(8.dp))
        SmallButton(label = "↓") { onMove(false) }
        Spacer(Modifier.width(12.dp))
        SmallButton(
            label = if (hidden) "Show" else "Hide",
            minWidth = 64.dp,
            onClick = onToggleHidden,
        )
    }
}

/** A row that is itself focusable and fires onClick on DPAD-center / Enter. */
@Composable
private fun FocusableRow(
    onClick: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .onKeyEvent { event ->
                if (event.nativeKeyEvent.action == KeyEvent.ACTION_UP &&
                    (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                        event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ENTER ||
                        event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            .background(if (focused) RowBgFocused else RowBg, RoundedCornerShape(14.dp))
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) Accent else Border,
                shape = RoundedCornerShape(14.dp),
            )
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun TogglePill(on: Boolean) {
    val bg = if (on) OnColor else Color(0xFF3A4150)
    Row(
        modifier = Modifier
            .width(68.dp)
            .background(bg.copy(alpha = 0.22f), CircleShape)
            .border(1.dp, bg, CircleShape)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (on) Arrangement.End else Arrangement.Start,
    ) {
        if (on) {
            LabelText("ON", size = 11.sp, weight = FontWeight.Bold, color = OnColor)
            Spacer(Modifier.width(6.dp))
        }
        Box(
            modifier = Modifier
                .size(18.dp)
                .background(bg, CircleShape),
        )
        if (!on) {
            Spacer(Modifier.width(6.dp))
            LabelText("OFF", size = 11.sp, weight = FontWeight.Bold, color = Muted)
        }
    }
}

@Composable
private fun SmallButton(
    label: String,
    minWidth: androidx.compose.ui.unit.Dp = 36.dp,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier = Modifier
            .widthIn(min = minWidth)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .onKeyEvent { event ->
                if (event.nativeKeyEvent.action == KeyEvent.ACTION_UP &&
                    (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                        event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ENTER ||
                        event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            .background(if (focused) Accent else RowBgFocused, RoundedCornerShape(9.dp))
            .border(1.dp, if (focused) Accent else Border, RoundedCornerShape(9.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        LabelText(
            label,
            size = 14.sp,
            weight = FontWeight.SemiBold,
            color = if (focused) Bg else Color.White,
        )
    }
}

@Composable
private fun LabelText(
    text: String,
    size: androidx.compose.ui.unit.TextUnit = 16.sp,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Color.White,
    modifier: Modifier = Modifier,
) {
    androidx.compose.foundation.text.BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(color = color, fontSize = size, fontWeight = weight),
    )
}

/** Query LEANBACK + standard launcher apps, dedupe by package, skip our own package. */
private fun loadLauncherApps(pm: PackageManager): List<AppEntry> {
    val seen = LinkedHashMap<String, AppEntry>()
    val intents = listOf(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
    )
    for (intent in intents) {
        for (ri in pm.queryIntentActivities(intent, 0)) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == "com.ribin.lumentv") continue
            if (seen.containsKey(pkg)) continue
            val label = ri.loadLabel(pm)?.toString()?.ifBlank { pkg } ?: pkg
            val icon: ImageBitmap? = runCatching {
                ri.loadIcon(pm)?.toBitmap()?.asImageBitmap()
            }.getOrNull()
            seen[pkg] = AppEntry(packageName = pkg, label = label, icon = icon)
        }
    }
    return seen.values.toList()
}
