package com.ribin.lumentv

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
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
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val DEFAULT_AMBIENT = Color(0xFF2F6FB0)
private val DESIGN_W = 960.dp
private val DESIGN_H = 540.dp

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
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) { clock = fmt.format(Date()); delay(1000) }
    }
    var weather by remember { mutableStateOf(WeatherState()) }
    LaunchedEffect(Unit) {
        while (true) { weather = WeatherClient.fetch(); delay(15 * 60 * 1000L) }
    }
    var net by remember { mutableStateOf(NetStatus.CONNECTED) }
    LaunchedEffect(Unit) {
        while (true) { net = withContext(Dispatchers.IO) { netStatus(ctx) }; delay(5000) }
    }
    val apps by produceState(initialValue = emptyList<AppInfo>()) {
        value = withContext(Dispatchers.IO) { loadApps(ctx) }
    }
    val media = remember { MediaRepository.continueWatching() }

    var ambient by remember { mutableStateOf(DEFAULT_AMBIENT) }
    var heroItem by remember { mutableStateOf<MediaItem?>(null) }
    val hero = heroItem ?: media.firstOrNull()
    val firstPoster = remember { FocusRequester() }
    LaunchedEffect(media) { if (media.isNotEmpty()) runCatching { firstPoster.requestFocus() } }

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
        WeatherBackground(weather.weather, Modifier.fillMaxSize())

        Image(
            painter = painterResource(R.drawable.lumen_logo),
            contentDescription = "LumenTV",
            modifier = Modifier.align(Alignment.TopStart).padding(start = 36.dp, top = 22.dp).size(26.dp),
        )
        Row(
            Modifier.align(Alignment.TopEnd).padding(end = 36.dp, top = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Txt(
                clock + (weather.tempC?.let { " · ${it}°C" } ?: ""),
                Color(0xFFEEF1F6), 15.sp, FontWeight.Medium,
            )
            WifiIcon(net, Modifier.size(15.dp))
        }

        // content band, vertically centered
        Row(
            Modifier.align(Alignment.CenterStart).fillMaxWidth().padding(start = 40.dp, end = 32.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Feature(hero, Modifier.width(300.dp))
            Spacer(Modifier.weight(1f))
            Rail(media, firstPoster) { item -> ambient = item.color; heroItem = item }
        }

        Dock(
            apps = apps,
            onFocusColor = { ambient = it },
            onLaunch = { app -> runCatching { ctx.startActivity(app.launch) } },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 34.dp),
        )
      }
    }
}

@Composable
private fun Feature(item: MediaItem?, modifier: Modifier = Modifier) {
    Column(modifier) {
        if (item != null) {
            Txt(item.source.uppercase(), Color(0xFF8FB9FF), 11.sp, FontWeight.Bold)
            Spacer(Modifier.height(5.dp))
            Txt(item.title, Color.White, 42.sp, FontWeight.ExtraBold)
            Spacer(Modifier.height(10.dp))
            Txt(listOfNotNull(item.year, item.subtitle).joinToString(" · "), Color(0xFFAEB6C4), 14.sp, FontWeight.Medium)
            Spacer(Modifier.height(14.dp))
            Box(Modifier.width(150.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(0.18f))) {
                Box(
                    Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).height(4.dp).clip(RoundedCornerShape(2.dp))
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

@Composable
private fun Rail(items: List<MediaItem>, firstFocus: FocusRequester, onFocusItem: (MediaItem) -> Unit) {
    Column {
        Txt("Continue watching", Color(0xFFD6DBE4), 13.sp, FontWeight.SemiBold, Modifier.padding(start = 2.dp, bottom = 12.dp))
        if (items.isEmpty()) {
            Txt("Nothing in progress yet", Color(0xFF6A7488), 13.sp, FontWeight.Normal)
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                itemsIndexed(items) { i, item ->
                    PosterCard(item, if (i == 0) Modifier.focusRequester(firstFocus) else Modifier, onFocusItem)
                }
            }
        }
    }
}

@Composable
private fun PosterCard(item: MediaItem, modifier: Modifier = Modifier, onFocus: (MediaItem) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .width(100.dp).height(150.dp)
            .scale(if (focused) 1.07f else 1f)
            .onFocusChanged { if (it.isFocused) { focused = true; onFocus(item) } else focused = false }
            .focusable()
            .clip(shape)
            .background(Brush.linearGradient(listOf(item.color, item.color.copy(alpha = 0.5f)))),
    ) {
        if (item.posterUrl != null) {
            AsyncImage(item.posterUrl, item.title, Modifier.fillMaxSize().clip(shape))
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
        // liquid-glass focus overlay
        if (focused) {
            Box(Modifier.fillMaxSize().clip(shape)
                .background(Brush.linearGradient(listOf(Color.White.copy(0.38f), Color.White.copy(0.05f), Color.Transparent)))
                .border(2.dp, Color.White, shape))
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
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassGroup {
            apps.forEachIndexed { i, app ->
                AppTile(app, { onFocusColor(app.color) }, { onLaunch(app) },
                    if (i == 0) Modifier.focusRequester(firstTile) else Modifier)
            }
        }
        GlassGroup {
            DockButton("▦") {}
            DockButton("⚙") {}
        }
    }
}

@Composable
private fun GlassGroup(content: @Composable () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.verticalGradient(listOf(Color.White.copy(0.17f), Color.White.copy(0.06f), Color.White.copy(0.03f))))
            .border(1.dp, Color.White.copy(0.16f), RoundedCornerShape(16.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = { content() },
    )
}

@Composable
private fun AppTile(app: AppInfo, onFocus: () -> Unit, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(11.dp)
    Box(
        modifier
            .size(44.dp)
            .scale(if (focused) 1.12f else 1f)
            .onFocusChanged { if (it.isFocused) { focused = true; onFocus() } else focused = false }
            .focusable()
            .clip(shape),
    ) {
        Image(app.icon, app.label, Modifier.fillMaxSize())
        if (focused) {
            Box(Modifier.fillMaxSize()
                .background(Brush.linearGradient(listOf(Color.White.copy(0.4f), Color.White.copy(0.05f), Color.Transparent)))
                .border(2.dp, Color.White, shape))
        }
    }
}

@Composable
private fun DockButton(glyph: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(11.dp)
    Box(
        Modifier
            .size(44.dp)
            .scale(if (focused) 1.12f else 1f)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clip(shape)
            .background(Color.White.copy(0.1f))
            .then(if (focused) Modifier.border(2.dp, Color.White, shape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Txt(glyph, Color.White, 18.sp, FontWeight.Normal)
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
