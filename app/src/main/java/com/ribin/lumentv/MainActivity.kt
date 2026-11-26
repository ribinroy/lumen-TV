package com.ribin.lumentv

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val DEFAULT_AMBIENT = Color(0xFF2F6FB0)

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

    // live clock
    var clock by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) { clock = fmt.format(Date()); delay(1000) }
    }
    // weather
    var weather by remember { mutableStateOf(WeatherState()) }
    LaunchedEffect(Unit) {
        while (true) { weather = WeatherClient.fetch(); delay(15 * 60 * 1000L) }
    }
    // apps + media
    val apps by produceState(initialValue = emptyList<AppInfo>()) {
        value = withContext(Dispatchers.IO) { loadApps(ctx) }
    }
    val media = remember { MediaRepository.continueWatching() }

    // ambient color (driven by focus)
    var ambient by remember { mutableStateOf(DEFAULT_AMBIENT) }
    // hero shows the currently focused media item (or the first one)
    var heroItem by remember { mutableStateOf<MediaItem?>(null) }
    val hero = heroItem ?: media.firstOrNull()

    Box(Modifier.fillMaxSize().background(Color(0xFF05070D))) {
        AmbientGlow(ambient, Modifier.fillMaxSize())
        WeatherBackground(weather.weather, Modifier.fillMaxSize())

        // top-left logo
        Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = "LumenTV",
            modifier = Modifier.align(Alignment.TopStart).padding(start = 40.dp, top = 24.dp).size(52.dp),
        )
        // top-right clock + temp
        Txt(
            text = clock + (weather.tempC?.let { " · ${it}°C" } ?: ""),
            color = Color(0xFFEEF1F6), size = 26.sp, weight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.TopEnd).padding(end = 44.dp, top = 30.dp),
        )

        // center band: feature (left) + continue-watching rail (right)
        Row(
            Modifier.align(Alignment.CenterStart).fillMaxWidth().padding(horizontal = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Feature(hero, Modifier.weight(1f))
            Spacer(Modifier.width(32.dp))
            Rail(
                items = media,
                onFocusItem = { item -> ambient = item.color; heroItem = item },
            )
        }

        // bottom dock
        Dock(
            apps = apps,
            onFocusColor = { ambient = it },
            onLaunch = { app -> runCatching { ctx.startActivity(app.launch) } },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 46.dp),
        )
    }
}

@Composable
private fun Feature(item: MediaItem?, modifier: Modifier = Modifier) {
    Column(modifier) {
        if (item != null) {
            Txt("Continue watching · ${item.source}", Color(0xFF8FB9FF), 15.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            Txt(item.title, Color.White, 54.sp, FontWeight.ExtraBold)
            Spacer(Modifier.height(10.dp))
            Txt(
                listOfNotNull(item.year, item.subtitle).joinToString(" · "),
                Color(0xFFAEB6C4), 20.sp, FontWeight.Medium,
            )
            Spacer(Modifier.height(18.dp))
            // progress
            Box(Modifier.width(300.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(0.18f))) {
                Box(
                    Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).height(5.dp).clip(RoundedCornerShape(3.dp))
                        .background(Brush.horizontalGradient(listOf(Color(0xFFCFE0FF), Color(0xFF7FA6FF)))),
                )
            }
        } else {
            Txt(greeting(), Color.White, 50.sp, FontWeight.ExtraBold)
            Spacer(Modifier.height(12.dp))
            Txt("Connect Plex or Jellyfin in Settings", Color(0xFFAEB6C4), 20.sp, FontWeight.Medium)
        }
    }
}

@Composable
private fun Rail(items: List<MediaItem>, onFocusItem: (MediaItem) -> Unit) {
    Column {
        Txt("Continue watching", Color(0xFFD6DBE4), 18.sp, FontWeight.SemiBold, Modifier.padding(start = 4.dp, bottom = 14.dp))
        if (items.isEmpty()) {
            Txt("Nothing in progress yet", Color(0xFF6A7488), 16.sp, FontWeight.Normal)
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                itemsIndexed(items) { _, item -> PosterCard(item, onFocusItem) }
            }
        }
    }
}

@Composable
private fun PosterCard(item: MediaItem, onFocus: (MediaItem) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .width(150.dp)
            .onFocusChanged { if (it.isFocused) { focused = true; onFocus(item) } else focused = false }
            .focusable(),
    ) {
        Box(
            Modifier
                .width(150.dp).height(225.dp)
                .scale(if (focused) 1.06f else 1f)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(listOf(item.color, item.color.copy(alpha = 0.55f))))
                .border(
                    width = if (focused) 3.dp else 0.dp,
                    color = if (focused) Color.White else Color.Transparent,
                    shape = RoundedCornerShape(16.dp),
                ),
        ) {
            if (item.posterUrl != null) {
                AsyncImage(
                    model = item.posterUrl, contentDescription = item.title,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)),
                )
            }
            // bottom gradient + title
            Box(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().height(90.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(0.9f)))),
            )
            Txt(
                item.title, Color.White, 17.sp, FontWeight.Bold,
                Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 10.dp, bottom = 14.dp),
            )
            // progress bar
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.White.copy(0.22f))) {
                Box(Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).height(4.dp).background(Color.White))
            }
        }
    }
}

@Composable
private fun Dock(
    apps: List<AppInfo>,
    onFocusColor: (Color) -> Unit,
    onLaunch: (AppInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    val firstTile = remember { FocusRequester() }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassGroup {
            apps.forEachIndexed { i, app ->
                AppTile(
                    app = app,
                    onFocus = { onFocusColor(app.color) },
                    onClick = { onLaunch(app) },
                    modifier = if (i == 0) Modifier.focusRequester(firstTile) else Modifier,
                )
            }
        }
        GlassGroup {
            DockButton("▦") {}
            DockButton("⚙") {}
        }
    }
    LaunchedEffect(apps) { if (apps.isNotEmpty()) runCatching { firstTile.requestFocus() } }
}

@Composable
private fun GlassGroup(content: @Composable () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(26.dp))
            .background(
                Brush.linearGradient(
                    listOf(Color.White.copy(0.13f), Color.White.copy(0.04f), Color.White.copy(0.02f)),
                ),
            )
            .border(1.dp, Color.White.copy(0.14f), RoundedCornerShape(26.dp))
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = { content() },
    )
}

@Composable
private fun AppTile(app: AppInfo, onFocus: () -> Unit, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    Image(
        bitmap = app.icon,
        contentDescription = app.label,
        modifier = modifier
            .size(64.dp)
            .scale(if (focused) 1.1f else 1f)
            .clip(RoundedCornerShape(16.dp))
            .border(if (focused) 3.dp else 0.dp, if (focused) Color.White else Color.Transparent, RoundedCornerShape(16.dp))
            .onFocusChanged { if (it.isFocused) { focused = true; onFocus() } else focused = false }
            .focusable(),
    )
}

@Composable
private fun DockButton(glyph: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(64.dp)
            .scale(if (focused) 1.1f else 1f)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(0.1f))
            .border(if (focused) 3.dp else 0.dp, if (focused) Color.White else Color.Transparent, RoundedCornerShape(16.dp))
            .onFocusChanged { focused = it.isFocused }
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        Txt(glyph, Color.White, 24.sp, FontWeight.Normal)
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
        style = TextStyle(color = color, fontSize = size, fontWeight = weight),
    )
}
