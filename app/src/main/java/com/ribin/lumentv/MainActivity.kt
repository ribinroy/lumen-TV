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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AppInfo(
    val label: String,
    val packageName: String,
    val launch: Intent,
    val icon: ImageBitmap,
)

private fun loadApps(ctx: Context): List<AppInfo> {
    val pm = ctx.packageManager
    val seen = LinkedHashMap<String, AppInfo>()
    val categories = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
    for (cat in categories) {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(cat)
        val ris = pm.queryIntentActivities(intent, 0)
        android.util.Log.i("LumenTV", "query $cat -> ${ris.size} activities")
        for (ri in ris) {
            val ai = ri.activityInfo
            val pkg = ai.packageName
            if (pkg == ctx.packageName || seen.containsKey(pkg)) continue
            val launch = Intent(Intent.ACTION_MAIN).apply {
                addCategory(cat)
                setClassName(pkg, ai.name)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            }
            val label = ri.loadLabel(pm).toString()
            val icon = runCatching { ai.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull() ?: continue
            seen[pkg] = AppInfo(label, pkg, launch, icon)
        }
    }
    android.util.Log.i("LumenTV", "loadApps -> ${seen.size} apps")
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
        while (true) {
            clock = fmt.format(Date())
            delay(1000)
        }
    }

    val apps by produceState(initialValue = emptyList<AppInfo>()) {
        value = withContext(Dispatchers.IO) { loadApps(ctx) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF05070D))
            .padding(48.dp)
    ) {
        Text(
            text = "$clock · 13°C",
            color = Color(0xFFEEF1F6),
            fontSize = 26.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.TopEnd),
        )

        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
            Text(
                text = "Apps",
                color = Color(0xFFEEF1F6),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 16.dp),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                items(apps) { app -> AppTile(app) { ctx.startActivity(app.launch) } }
            }
        }
    }
}

@Composable
private fun AppTile(app: AppInfo, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Image(
        bitmap = app.icon,
        contentDescription = app.label,
        modifier = Modifier
            .size(84.dp)
            .scale(if (focused) 1.1f else 1f)
            .clip(RoundedCornerShape(18.dp))
            .border(
                width = if (focused) 3.dp else 0.dp,
                color = if (focused) Color.White else Color.Transparent,
                shape = RoundedCornerShape(18.dp),
            )
            .focusable(interactionSource = interaction),
    )
}

@Composable
private fun Text(
    text: String,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
    fontWeight: FontWeight,
    modifier: Modifier = Modifier,
) {
    androidx.compose.foundation.text.BasicText(
        text = text,
        modifier = modifier,
        style = androidx.compose.ui.text.TextStyle(
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
        ),
    )
}
