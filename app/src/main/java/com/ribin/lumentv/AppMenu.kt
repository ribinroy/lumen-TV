package com.ribin.lumentv

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class AppAction { OPEN, MOVE, HIDE, INFO, UNINSTALL }

/** How [pkg] can be removed: null = not at all (LumenTV itself, a plain system app, or gone). */
internal fun uninstallLabel(ctx: Context, pkg: String): String? {
    if (pkg == ctx.packageName) return null
    val flags = runCatching { ctx.packageManager.getApplicationInfo(pkg, 0).flags }.getOrNull() ?: return null
    return when {
        flags and ApplicationInfo.FLAG_SYSTEM == 0 -> "Uninstall"
        // a preinstalled app that was updated: only the update can be removed
        flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0 -> "Uninstall updates"
        else -> null
    }
}

/**
 * The long-press menu of a dock app. Hoisted in Dashboard (see [rememberAppMenu]); the dock
 * hangs [anchor] on the icon of [anchorPkg], which is where focus returns when the menu closes.
 */
internal class AppMenuState(private val scope: CoroutineScope) {
    var app by mutableStateOf<AppInfo?>(null)
        private set
    var anchorPkg by mutableStateOf<String?>(null)
    val anchor = FocusRequester()

    // an app we expect to drop out of the dock (hidden / being uninstalled): once it is gone,
    // focus goes to [fallback] (its neighbour) instead of being left on nothing
    var leaving: String? = null
    var fallback: String? = null
    var leavingAt = 0L
    var uninstalling: String? = null
    var onAction: (AppInfo, AppAction) -> Unit = { _, _ -> }

    fun open(a: AppInfo) { anchorPkg = a.packageName; app = a }

    /** Close and put focus back on the icon the menu came from. */
    fun close() {
        if (app == null) return
        app = null
        focusAnchor(30)
    }

    /** Close without touching focus (Home reset decides where focus goes). */
    fun dismiss() { app = null }

    fun focusAnchor(afterMs: Long, orElse: () -> Unit = {}) {
        scope.launch { delay(afterMs); if (runCatching { anchor.requestFocus() }.isFailure) orElse() }
    }

    fun expectGone(pkg: String, apps: List<AppInfo>) {
        val i = apps.indexOfFirst { it.packageName == pkg }
        leaving = pkg
        fallback = (apps.getOrNull(i + 1) ?: apps.getOrNull(i - 1))?.packageName
        leavingAt = android.os.SystemClock.uptimeMillis()
    }
}

/**
 * State + behaviour of the dock app menu. Call it AFTER Dashboard's other BackHandlers so Back
 * closes the menu first. [onMove] enters dock edit mode (focus is back on the app by then, so it
 * is the one picked up); [onReload] re-queries installed apps; [onFocusLost] is where focus goes
 * when the dock has no app left to hold it.
 */
@Composable
internal fun rememberAppMenu(
    apps: List<AppInfo>, onMove: () -> Unit, onReload: () -> Unit,
    onNotice: (String) -> Unit, onFocusLost: () -> Unit,
): AppMenuState {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember { AppMenuState(scope) }
    val lost by rememberUpdatedState(onFocusLost)
    val reload by rememberUpdatedState(onReload)
    state.onAction = { app, action ->
        val pkg = app.packageName
        when (action) {
            AppAction.OPEN -> { state.close(); runCatching { ctx.startActivity(app.launch) } }
            AppAction.MOVE -> { state.close(); onMove() }
            AppAction.HIDE -> {
                state.expectGone(pkg, apps)
                state.dismiss()
                scope.launch { UiPrefs.toggleHidden(ctx, pkg) }
                onNotice("Hid ${app.label}   ·   bring it back in Settings › Apps")
            }
            // the system screen is the only place a normal app can offer Force stop / Clear cache
            AppAction.INFO -> {
                state.close()
                runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))) }
                    .onFailure { onNotice("This device has no app info screen") }
            }
            AppAction.UNINSTALL -> {
                state.close()
                state.expectGone(pkg, apps)
                state.uninstalling = pkg
                // the system asks for confirmation; started in Home's own task so Back / Home drop it
                val uri = Uri.parse("package:$pkg")
                @Suppress("DEPRECATION")
                val ok = runCatching { ctx.startActivity(Intent(Intent.ACTION_DELETE, uri)) }.isSuccess ||
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_UNINSTALL_PACKAGE, uri)) }.isSuccess
                if (!ok) { state.uninstalling = null; state.leaving = null; onNotice("Couldn't open the uninstaller") }
            }
        }
    }
    BackHandler(enabled = state.app != null) { state.close() }
    // Back from the uninstall dialog: reload the apps even if the package broadcast is late or
    // lost (LauncherApps' callback normally does it), and again a moment later for slow removals.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME && state.uninstalling != null) {
                state.uninstalling = null
                reload()
                scope.launch { delay(2500); reload() }
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    // the hidden / uninstalled app has left the dock: move focus to its neighbour
    LaunchedEffect(apps) {
        val gone = state.leaving ?: return@LaunchedEffect
        if (apps.any { it.packageName == gone }) return@LaunchedEffect
        state.leaving = null
        if (android.os.SystemClock.uptimeMillis() - state.leavingAt > 120_000L) return@LaunchedEffect // stale: the user moved on
        state.anchorPkg = state.fallback
        if (state.fallback == null) { delay(60); lost() } else state.focusAnchor(60) { lost() }
    }
    return state
}

/** The menu itself: same dark glass sheet as the Continue Watching card menu. */
@Composable
internal fun BoxScope.AppMenu(state: AppMenuState) {
    val app = state.app ?: return
    val ctx = LocalContext.current
    val uninstall = remember(app.packageName) { uninstallLabel(ctx, app.packageName) }
    // label, quiet secondary text
    val options = buildList {
        add(Triple(AppAction.OPEN, "Open", ""))
        add(Triple(AppAction.MOVE, "Move", ""))
        add(Triple(AppAction.HIDE, "Hide from Home", ""))
        add(Triple(AppAction.INFO, "App info", "Force stop · Clear cache"))
        if (uninstall != null) add(Triple(AppAction.UNINSTALL, uninstall, ""))
    }
    // one requester per row: Up/Down are moved by hand so focus can't fall through to what's behind
    val rows = remember(options.size) { List(options.size) { FocusRequester() } }
    LaunchedEffect(app.packageName) { runCatching { rows[0].requestFocus() } }
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(180)) }
    Box(Modifier.matchParentSize().graphicsLayer { alpha = appear.value }.background(Color(0xB805070D)))
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .align(Alignment.Center)
            .width(300.dp)
            .graphicsLayer {
                alpha = appear.value
                val s = 0.96f + 0.04f * appear.value
                scaleX = s; scaleY = s
            }
            .background(Brush.verticalGradient(listOf(Color(0xFF1A2130), Color(0xFF11161F))), shape)
            .border(1.dp, Color.White.copy(0.14f), shape)
            .padding(horizontal = 14.dp, vertical = 16.dp),
    ) {
        Row(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(app.icon, null, Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)))
            Spacer(Modifier.width(10.dp))
            Txt(app.label, Color.White, 15.sp, FontWeight.ExtraBold, maxLines = 1)
        }
        options.forEachIndexed { i, (action, label, hint) ->
            AppMenuRow(
                label, hint, destructive = action == AppAction.UNINSTALL,
                modifier = Modifier.focusRequester(rows[i]),
                onUp = { if (i > 0) runCatching { rows[i - 1].requestFocus() } },
                onDown = { if (i < rows.lastIndex) runCatching { rows[i + 1].requestFocus() } },
                onClick = { state.onAction(app, action) },
                onBack = { state.close() },
            )
        }
    }
}

@Composable
private fun AppMenuRow(
    label: String, hint: String, destructive: Boolean, modifier: Modifier,
    onUp: () -> Unit, onDown: () -> Unit, onClick: () -> Unit, onBack: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    // -1 until an OK goes DOWN on this row: the still-held press that opened the menu (its
    // repeats and its UP land here) is ignored instead of clicking "Open"
    var downAt by remember { mutableStateOf(-1L) }
    val shape = RoundedCornerShape(11.dp)
    val bg by animateFloatAsState(if (focused) 1f else 0f, tween(110), label = "appMenuRow")
    Row(
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                when {
                    isSelectKey(ev.keyCode) -> handleSelectKey(ev, downAt, { downAt = it }, onClick = onClick, onLongPress = onClick)
                    ev.action != KeyEvent.ACTION_DOWN -> false
                    ev.keyCode == KeyEvent.KEYCODE_BACK -> { onBack(); true }
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_UP -> { onUp(); true }
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> { onDown(); true }
                    // focus stays trapped inside the menu
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || ev.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> true
                    else -> false
                }
            }
            .focusable()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.92f * bg), shape)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val fg = when {
            focused -> Color(0xFF0A0E16)
            destructive -> Color(0xFFFF9C9C)
            else -> Color(0xFFE6EAF2)
        }
        Txt(label, fg, 13.sp, FontWeight.SemiBold, Modifier.weight(1f), maxLines = 1)
        if (hint.isNotEmpty()) Txt(hint, if (focused) Color(0xFF4A5262) else Color(0xFF8A93A6), 10.5.sp, FontWeight.Medium, maxLines = 1)
    }
}
