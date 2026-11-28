package com.ribin.lumentv

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Plex + Jellyfin sign-in, built for the remote (same look as Settings). */
class SetupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SetupScreen(onDone = { finish() }) }
    }
}

private val Accent = Color(0xFF8FB9FF)
private val OnColor = Color(0xFF63D6A0)
private val Warn = Color(0xFFE7B24A)
private val Danger = Color(0xFFFF8A80)
private val Muted = Color(0xFF8A93A6)
private val RowBg = Color(0x0AFFFFFF)
private val RowFocusBg = Color(0x1FFFFFFF)
private val RowBorder = Color(0x12FFFFFF)

private enum class Source(val title: String, val subtitle: String) {
    JELLYFIN("Jellyfin", "Easiest: Quick Connect — approve a code from your phone. Or sign in with your user name."),
    PLEX("Plex", "Easiest: sign in with a PIN at plex.tv/link — LumenTV then finds your server."),
}

private val NAV_TOP = 153.dp
private val NAV_PITCH = 38.dp

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun SetupScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var cfg by remember { mutableStateOf<LumenConfig?>(null) }
    LaunchedEffect(Unit) { cfg = SettingsStore.read(context) }
    suspend fun reload() { cfg = SettingsStore.read(context) }

    // ---- Jellyfin state
    var jfUrl by remember(cfg == null) { mutableStateOf(cfg?.jellyfinUrl ?: "") }
    var jfUser by remember(cfg == null) { mutableStateOf(cfg?.jellyfinUser ?: "") }
    var jfPass by remember { mutableStateOf("") }
    var jfStatus by remember { mutableStateOf("") }
    var jfCode by remember { mutableStateOf("") }
    var jfChoices by remember { mutableStateOf(emptyList<JellyfinAuth.Server>()) }

    // ---- Plex state
    var plexUrl by remember(cfg == null) { mutableStateOf(cfg?.plexUrl ?: "") }
    var plexToken by remember(cfg == null) { mutableStateOf(cfg?.plexToken ?: "") }
    var plexStatus by remember { mutableStateOf("") }
    var plexPinCode by remember { mutableStateOf("") }

    val sources = remember { Source.entries.toList() }
    var selected by remember { mutableStateOf(Source.JELLYFIN) }
    var contentFocused by remember { mutableStateOf(false) }
    val navReq = remember { sources.associateWith { FocusRequester() } }
    val firstRow = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { navReq.getValue(selected).requestFocus() } }
    BackHandler(enabled = contentFocused) { runCatching { navReq.getValue(selected).requestFocus() } }
    BackHandler(enabled = !contentFocused) { onDone() }

    fun quickConnect() {
        jfCode = ""
        jfStatus = "Starting Quick Connect…"
        scope.launch {
            var url = jfUrl
            if (url.isBlank()) {
                jfStatus = "Searching your network for Jellyfin…"
                val servers = JellyfinAuth.discoverServers()
                if (servers.isEmpty()) { jfStatus = "No server found — enter the server address below, then try again"; return@launch }
                if (servers.size > 1) { jfChoices = servers; jfStatus = "Found ${servers.size} servers — pick yours below"; return@launch }
                url = servers.first().url
                jfUrl = url
            }
            if (!JellyfinAuth.quickConnectEnabled(url)) { jfStatus = "Quick Connect is off on this server — turn it on in Jellyfin's dashboard, or sign in below"; return@launch }
            JellyfinAuth.initiate(url).onSuccess { quick ->
                jfCode = quick.code
                jfStatus = "Waiting for approval…"
                JellyfinAuth.poll(url, quick.secret).onSuccess { (token, userId, userName) ->
                    SettingsStore.saveJellyfin(context, url, userName, token, userId)
                    jfUser = userName
                    jfCode = ""
                    jfStatus = "Connected ✓ as $userName"
                    reload()
                }.onFailure { jfCode = ""; jfStatus = "Approval timed out — try again" }
            }.onFailure { jfCode = ""; jfStatus = "Couldn't start Quick Connect — check the server address" }
        }
    }

    fun plexPin() {
        plexPinCode = ""
        plexStatus = "Requesting a PIN…"
        scope.launch {
            PlexAuth.requestPin().onSuccess { pin ->
                plexPinCode = pin.code
                plexStatus = "Waiting for you to enter the code…"
                PlexAuth.pollToken(pin.id).onSuccess { token ->
                    plexToken = token
                    plexPinCode = ""
                    if (plexUrl.isNotBlank()) {
                        SettingsStore.savePlex(context, plexUrl, token)
                        plexStatus = "Connected ✓"
                    } else {
                        plexStatus = "Finding your server…"
                        val found = PlexAuth.discoverServer(token)
                        if (found != null) {
                            plexUrl = found
                            SettingsStore.savePlex(context, found, token)
                            plexStatus = "Connected ✓ ($found)"
                        } else plexStatus = "Signed in — enter your server address below and Save"
                    }
                    reload()
                }.onFailure { plexPinCode = ""; plexStatus = "The code expired — try again" }
            }.onFailure { plexPinCode = ""; plexStatus = "Couldn't get a PIN — check the internet connection" }
        }
    }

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
        // ---- left: title + sources
        val density = LocalDensity.current
        val barY by animateFloatAsState(
            with(density) { (NAV_TOP + NAV_PITCH * sources.indexOf(selected) + 9.dp).toPx() },
            spring(dampingRatio = 0.8f, stiffness = 500f), label = "bar",
        )
        Box(Modifier.fillMaxHeight().width(232.dp)) {
            Image(painterResource(R.drawable.lumentv_mark), null, Modifier.offset(36.dp, 26.dp).size(24.dp))
            T("Media servers", 24.sp, FontWeight.ExtraBold, Color.White, Modifier.offset(36.dp, 76.dp))
            T("Sources for Continue Watching", 11.5.sp, FontWeight.Medium, Muted, Modifier.offset(36.dp, 112.dp))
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
                sources.forEach { s ->
                    val c = cfg
                    val dot = when {
                        c == null -> null
                        s == Source.PLEX && c.plexReady() -> if (c.plexPaused) Muted else OnColor
                        s == Source.JELLYFIN && c.jellyfinReady() -> if (c.jellyfinPaused) Muted else OnColor
                        else -> null
                    }
                    SourceItem(s, s == selected, dot, navReq.getValue(s)) { selected = s }
                }
            }
            T("Left / Back: sources · Back again: close", 10.sp, FontWeight.SemiBold, Color(0x998A93A6), Modifier.offset(36.dp, 503.dp))
        }

        // ---- right: the selected source
        Column(
            Modifier
                .padding(start = 252.dp, end = 40.dp, top = 72.dp)
                .fillMaxSize()
                .onFocusChanged { contentFocused = it.hasFocus }
                .focusProperties {
                    enter = { firstRow }
                    exit = { dir ->
                        when (dir) {
                            FocusDirection.Left -> navReq.getValue(selected)
                            FocusDirection.Right, FocusDirection.Up, FocusDirection.Down -> FocusRequester.Cancel
                            else -> FocusRequester.Default
                        }
                    }
                }
                .focusGroup(),
        ) {
            T(selected.title, 20.sp, FontWeight.ExtraBold)
            T(selected.subtitle, 11.5.sp, FontWeight.Medium, Muted, Modifier.padding(top = 3.dp))
            androidx.compose.runtime.key(selected) {
                Column(
                    Modifier.fillMaxWidth().weight(1f).padding(top = 12.dp).verticalScroll(rememberScrollState())
                        .padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (selected) {
                        Source.JELLYFIN -> {
                            val c = cfg
                            val ready = c?.jellyfinReady() == true
                            if (c != null && ready) {
                                Box(Modifier.focusRequester(firstRow)) {
                                    UseToggleRow(!c.jellyfinPaused, c.jellyfinServerName.ifBlank { c.jellyfinUrl } + (if (c.jellyfinUser.isNotBlank()) " · ${c.jellyfinUser}" else "")) { on ->
                                        scope.launch { SettingsStore.setPaused(context, plex = false, paused = !on); reload() }
                                    }
                                }
                                RemoveRow("Jellyfin") {
                                    scope.launch {
                                        SettingsStore.removeJellyfin(context)
                                        jfUrl = ""; jfUser = ""; jfPass = ""; jfCode = ""
                                        jfStatus = "Jellyfin removed"
                                        reload()
                                    }
                                }
                                Divider("Sign in again or switch account")
                            }
                            Box(if (!ready) Modifier.focusRequester(firstRow) else Modifier) {
                                ActionRow(
                                    "Sign in with Quick Connect",
                                    if (jfUrl.isBlank()) "Finds your server, then shows a code to approve" else "Shows a code to approve in Jellyfin",
                                    "Start", primary = true, onClick = ::quickConnect,
                                )
                            }
                            if (jfCode.isNotBlank()) CodeCard("In Jellyfin on your phone or computer: profile → Quick Connect, enter", jfCode)
                            jfChoices.forEach { server ->
                                ActionRow(server.name, server.url, "Use") {
                                    jfUrl = server.url; jfChoices = emptyList(); quickConnect()
                                }
                            }
                            StatusLine(jfStatus)
                            Divider("Or sign in with your user name")
                            EditRow("Server address", jfUrl, { jfUrl = it }, "http://192.168.0.x:8096", KeyboardType.Uri)
                            CleartextWarning(jfUrl)
                            EditRow("User name", jfUser, { jfUser = it }, "Your Jellyfin user", KeyboardType.Text)
                            EditRow("Password", jfPass, { jfPass = it }, "Your password", KeyboardType.Password, password = true)
                            ActionRow("Connect", "Sign in with the details above", "Connect") {
                                jfStatus = "Connecting…"
                                scope.launch {
                                    JellyfinClient.authenticate(jfUrl, jfUser, jfPass).onSuccess { (token, userId) ->
                                        SettingsStore.saveJellyfin(context, jfUrl, jfUser, token, userId)
                                        jfStatus = "Connected ✓"
                                        reload()
                                    }.onFailure { jfStatus = "Couldn't sign in — check the address, user name and password" }
                                }
                            }
                        }
                        Source.PLEX -> {
                            val c = cfg
                            val ready = c?.plexReady() == true
                            if (c != null && ready) {
                                Box(Modifier.focusRequester(firstRow)) {
                                    UseToggleRow(!c.plexPaused, c.plexServerName.ifBlank { c.plexUrl }) { on ->
                                        scope.launch { SettingsStore.setPaused(context, plex = true, paused = !on); reload() }
                                    }
                                }
                                RemoveRow("Plex") {
                                    scope.launch {
                                        SettingsStore.removePlex(context)
                                        plexUrl = ""; plexToken = ""; plexPinCode = ""
                                        plexStatus = "Plex removed"
                                        reload()
                                    }
                                }
                                Divider("Sign in again or switch account")
                            }
                            Box(if (!ready) Modifier.focusRequester(firstRow) else Modifier) {
                                ActionRow("Sign in with a PIN", "Shows a code to enter at plex.tv/link", "Start", primary = true, onClick = ::plexPin)
                            }
                            if (plexPinCode.isNotBlank()) CodeCard("On your phone or computer go to plex.tv/link and enter", plexPinCode)
                            StatusLine(plexStatus)
                            Divider("Or enter the server and token yourself")
                            EditRow("Server address", plexUrl, { plexUrl = it }, "http://192.168.0.x:32400", KeyboardType.Uri)
                            CleartextWarning(plexUrl)
                            EditRow("Token", plexToken, { plexToken = it }, "X-Plex-Token", KeyboardType.Password, password = true)
                            ActionRow("Save", "Check the server and save", "Save") {
                                plexStatus = "Checking…"
                                scope.launch {
                                    SettingsStore.savePlex(context, plexUrl, plexToken)
                                    plexStatus = PlexClient.onDeckResult(plexUrl, plexToken).fold(
                                        onSuccess = { items -> if (items.isNotEmpty()) "Saved ✓ (${items.size} in progress)" else "Saved ✓" },
                                        onFailure = { "Saved, but couldn't reach the server — check the address and token" },
                                    )
                                    reload()
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(30.dp))
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------ pieces

@Composable
private fun SourceItem(source: Source, selected: Boolean, dot: Color?, req: FocusRequester, onFocus: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val ring by animateFloatAsState(if (focused) 1f else 0f, tween(120), label = "ring")
    val sel by animateFloatAsState(if (selected) 1f else 0f, tween(120), label = "sel")
    val fg = if (selected || focused) Color.White else Color(0x8CEEF1F6)
    val focusManager = LocalFocusManager.current
    Row(
        Modifier
            .padding(bottom = 4.dp)
            .focusRequester(req)
            .onFocusChanged { val f = it.isFocused; if (f && !focused) onFocus(); focused = f }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                if (!isOk(ev.keyCode)) false
                else { if (ev.action == KeyEvent.ACTION_UP) focusManager.moveFocus(FocusDirection.Right); true }
            }
            .focusable()
            .fillMaxWidth()
            .height(34.dp)
            .glass(sel * 0.07f + ring * 0.05f, lerp(Color.White.copy(alpha = 0.06f * sel), Accent, ring), ring, 10.dp, skipWhenClear = true)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(source.title, 13.sp, FontWeight.SemiBold, fg, Modifier.weight(1f))
        if (dot != null) Box(Modifier.size(6.dp).background(dot, CircleShape))
    }
}

/**
 * A field as a TV row: it shows the value and is NOT a text box until you press OK. Then the
 * keyboard opens; ✓ (Done), Up / Down or Back closes it again. So the D-pad always moves
 * between rows instead of getting stuck inside a text field.
 */
@Composable
private fun EditRow(
    label: String, value: String, onChange: (String) -> Unit, hint: String,
    type: KeyboardType, password: Boolean = false,
) {
    var editing by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val rowReq = remember { FocusRequester() }
    val fieldReq = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    fun stop(then: FocusDirection? = null) {
        editing = false
        keyboard?.hide()
        runCatching { rowReq.requestFocus() }
        if (then != null) focusManager.moveFocus(then)
    }
    LaunchedEffect(editing) {
        if (editing) { runCatching { fieldReq.requestFocus() }; keyboard?.show() }
    }
    val active = focused || editing
    val scale by animateFloatAsState(if (active) 1.012f else 1f, spring(dampingRatio = 0.75f, stiffness = 900f), label = "s")
    val shown = when {
        value.isEmpty() -> hint
        password -> "•".repeat(value.length.coerceAtMost(16))
        else -> value
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .scale(scale)
            .focusRequester(rowReq)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                if (!editing && isOk(ev.keyCode)) { if (ev.action == KeyEvent.ACTION_UP) editing = true; true } else false
            }
            .focusable()
            .background(if (active) RowFocusBg else RowBg, RoundedCornerShape(12.dp))
            .border(if (active) 2.dp else 1.dp, if (active) Accent else RowBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            T(label, 10.5.sp, FontWeight.Medium, Muted)
            Spacer(Modifier.height(2.dp))
            if (editing) {
                BasicTextField(
                    value = value,
                    onValueChange = onChange,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(fieldReq)
                        .onPreviewKeyEvent { e ->
                            val ev = e.nativeKeyEvent
                            when (ev.keyCode) {
                                KeyEvent.KEYCODE_DPAD_UP -> { if (ev.action == KeyEvent.ACTION_UP) stop(FocusDirection.Up); true }
                                KeyEvent.KEYCODE_DPAD_DOWN -> { if (ev.action == KeyEvent.ACTION_UP) stop(FocusDirection.Down); true }
                                KeyEvent.KEYCODE_BACK -> { if (ev.action == KeyEvent.ACTION_UP) stop(); true }
                                else -> false
                            }
                        },
                    textStyle = TextStyle(color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = Manrope),
                    cursorBrush = SolidColor(Accent),
                    visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onDone = { stop(FocusDirection.Down) }),
                )
            } else {
                T(shown, 13.sp, FontWeight.SemiBold, if (value.isEmpty()) Color(0x66FFFFFF) else Color.White)
            }
        }
        Spacer(Modifier.width(12.dp))
        Pill(if (editing) "✓ Done" else if (value.isEmpty()) "Enter" else "Edit")
    }
}

/** "Use for Continue Watching": on / off without signing out. */
@Composable
private fun UseToggleRow(on: Boolean, server: String, onChange: (Boolean) -> Unit) {
    OkRow(onClick = { onChange(!on) }) { focused ->
        Column(Modifier.weight(1f)) {
            T("Use for Continue Watching", 13.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            T(if (on) "Connected · $server" else "Off — still signed in to $server, but not shown on Home", 10.5.sp, FontWeight.Medium, Muted)
        }
        Spacer(Modifier.width(12.dp))
        Toggle(on)
    }
}

/** Remove a server: the first OK arms it, a second OK removes (no accidental sign-outs). */
@Composable
private fun RemoveRow(name: String, onRemove: () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    OkRow(onClick = { if (armed) { armed = false; onRemove() } else armed = true }, onBlur = { armed = false }) { focused ->
        Column(Modifier.weight(1f)) {
            T("Remove $name", 13.sp, FontWeight.SemiBold, if (armed) Danger else Color.White)
            Spacer(Modifier.height(2.dp))
            T(if (armed) "Press OK again to sign out and forget this server" else "Sign out and forget this server on LumenTV", 10.5.sp, FontWeight.Medium, Muted)
        }
        Spacer(Modifier.width(12.dp))
        Box(
            Modifier.height(26.dp)
                .background(if (armed) Danger else Color(0x14FFFFFF), RoundedCornerShape(9.dp))
                .border(1.dp, if (armed) Danger else Color(0x1AFFFFFF), RoundedCornerShape(9.dp))
                .padding(horizontal = 11.dp),
            contentAlignment = Alignment.Center,
        ) { T(if (armed) "Confirm" else "Remove", 11.5.sp, FontWeight.Bold, if (armed) Color(0xFF1A0B0B) else Danger) }
    }
}

/** Focusable glass row that fires on OK (key-up). */
@Composable
private fun OkRow(onClick: () -> Unit, onBlur: () -> Unit = {}, content: @Composable RowScope.(Boolean) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.012f else 1f, spring(dampingRatio = 0.75f, stiffness = 900f), label = "s")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .scale(scale)
            .onFocusChanged { focused = it.isFocused; if (!it.isFocused) onBlur() }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                if (isOk(ev.keyCode)) { if (ev.action == KeyEvent.ACTION_UP) onClick(); true } else false
            }
            .focusable()
            .background(if (focused) RowFocusBg else RowBg, RoundedCornerShape(12.dp))
            .border(if (focused) 2.dp else 1.dp, if (focused) Accent else RowBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content(focused) }
}

@Composable
private fun Toggle(on: Boolean) {
    val track = if (on) OnColor else Color(0xFF3A4150)
    Box(
        Modifier.width(44.dp).height(22.dp)
            .background(track.copy(alpha = if (on) 0.16f else 0f), CircleShape)
            .border(1.5.dp, track, CircleShape)
            .padding(4.5.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.size(13.dp).background(track, CircleShape)) }
}

/** A row that does something on OK. */
@Composable
private fun ActionRow(title: String, subtitle: String, action: String, primary: Boolean = false, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.012f else 1f, spring(dampingRatio = 0.75f, stiffness = 900f), label = "s")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .scale(scale)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                if (isOk(ev.keyCode)) { if (ev.action == KeyEvent.ACTION_UP) onClick(); true } else false
            }
            .focusable()
            .background(if (focused) RowFocusBg else if (primary) Color(0x148FB9FF) else RowBg, RoundedCornerShape(12.dp))
            .border(if (focused) 2.dp else 1.dp, if (focused) Accent else if (primary) Color(0x408FB9FF) else RowBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            T(title, 13.sp, FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            T(subtitle, 10.5.sp, FontWeight.Medium, Muted)
        }
        Spacer(Modifier.width(12.dp))
        Pill(action, filled = focused)
    }
}

@Composable
private fun Pill(text: String, filled: Boolean = false) {
    Box(
        Modifier
            .height(26.dp)
            .background(if (filled) Accent else Color(0x14FFFFFF), RoundedCornerShape(9.dp))
            .border(1.dp, if (filled) Accent else Color(0x1AFFFFFF), RoundedCornerShape(9.dp))
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) { T(text, 11.5.sp, FontWeight.Bold, if (filled) Color(0xFF0A0E16) else Accent) }
}

/** The sign-in code, big enough to read from the sofa. */
@Composable
private fun CodeCard(instruction: String, code: String) {
    Column(
        Modifier.fillMaxWidth()
            .background(Color(0x0F8FB9FF), RoundedCornerShape(12.dp))
            .border(1.dp, Color(0x338FB9FF), RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        T(instruction, 11.sp, FontWeight.Medium, Muted)
        Spacer(Modifier.height(4.dp))
        T(code, 30.sp, FontWeight.ExtraBold, Color.White)
    }
}

@Composable
private fun Divider(text: String) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        T(text.uppercase(), 10.sp, FontWeight.Bold, Accent)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).height(1.dp).background(Color(0x14FFFFFF)))
    }
}

@Composable
private fun StatusLine(status: String) {
    if (status.isBlank()) return
    val ok = status.contains("✓")
    T(status, 11.sp, FontWeight.SemiBold, if (ok) OnColor else Color(0xFFBFD0EA), Modifier.padding(start = 4.dp))
}

/** Plain http is only allowed to LAN hosts — say so before the user tries to connect. */
@Composable
private fun CleartextWarning(url: String) {
    val parsed = url.trim().toHttpUrlOrNull() ?: return
    if (!parsed.isHttps && !isPrivateHost(parsed.host)) {
        T("⚠ Plain http:// only works on your home network. Use https:// for a remote server.", 10.5.sp, FontWeight.Medium, Warn, Modifier.padding(start = 4.dp))
    }
}

private fun isOk(code: Int) =
    code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER

private fun Modifier.glass(fillAlpha: Float, border: Color, ring: Float, radius: Dp, skipWhenClear: Boolean = false) = drawBehind {
    if (skipWhenClear && fillAlpha <= 0.001f && ring <= 0.001f) return@drawBehind
    val cr = CornerRadius(radius.toPx())
    drawRoundRect(Color.White.copy(alpha = fillAlpha), cornerRadius = cr)
    val w = (1f + ring).dp.toPx()
    drawRoundRect(border, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), cornerRadius = CornerRadius(cr.x - w / 2), style = Stroke(w))
}

@Composable
private fun T(
    text: String,
    size: TextUnit = 13.sp,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Color.White,
    modifier: Modifier = Modifier,
) {
    BasicText(
        text = text,
        modifier = modifier,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(color = color, fontSize = size, fontWeight = weight, fontFamily = Manrope),
    )
}
