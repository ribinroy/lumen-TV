package com.ribin.lumentv

import android.os.Bundle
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Standalone in-app setup for Plex + Jellyfin backends. */
class SetupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SetupScreen(onDone = { finish() }) }
    }
}

private val Bg = Color(0xFF05070D)
private val Accent = Color(0xFFE3B341)
private val FieldBg = Color(0xFF11141D)

@Composable
private fun SetupScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Prefill from any saved config.
    var loaded by remember { mutableStateOf<LumenConfig?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        loaded = SettingsStore.read(context)
    }
    val cfg = loaded

    var jfUrl by remember(cfg) { mutableStateOf(cfg?.jellyfinUrl ?: "") }
    var jfUser by remember(cfg) { mutableStateOf(cfg?.jellyfinUser ?: "") }
    var jfPass by remember { mutableStateOf("") }
    var jfStatus by remember { mutableStateOf("") }
    var jfCode by remember { mutableStateOf("") }
    var jfChoices by remember { mutableStateOf(emptyList<JellyfinAuth.Server>()) }

    var plexUrl by remember(cfg) { mutableStateOf(cfg?.plexUrl ?: "") }
    var plexToken by remember(cfg) { mutableStateOf(cfg?.plexToken ?: "") }
    var plexStatus by remember { mutableStateOf("") }
    var plexPinCode by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .width(640.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 40.dp),
        ) {
            Text("LumenTV Setup", size = 32.sp, weight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("Connect your Continue Watching sources.", color = Color(0xFF8A93A6))
            Spacer(Modifier.height(32.dp))

            // ---- Jellyfin ----
            SectionHeader("Jellyfin")
            LabeledField("Server URL", jfUrl, { jfUrl = it }, hint = "http://192.168.0.x:8096 (or https:// if remote)")
            CleartextWarning(jfUrl)
            if (jfChoices.isNotEmpty()) {
                androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    jfChoices.forEach { server ->
                        ActionButton("${server.name} · ${server.url}", filled = false) {
                            jfUrl = server.url
                            jfChoices = emptyList()
                            jfStatus = "Using ${server.name} — now sign in"
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            LabeledField("Username", jfUser, { jfUser = it })
            LabeledField("Password", jfPass, { jfPass = it }, password = true)
            Spacer(Modifier.height(12.dp))
            androidx.compose.foundation.layout.Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ActionButton("Connect") {
                    jfStatus = "Connecting…"
                    scope.launch {
                        val result = JellyfinClient.authenticate(jfUrl, jfUser, jfPass)
                        result.onSuccess { (token, userId) ->
                            SettingsStore.saveJellyfin(context, jfUrl, jfUser, token, userId)
                            jfStatus = "Connected ✓"
                        }.onFailure {
                            jfStatus = "Connection failed"
                        }
                    }
                }
                ActionButton("Sign in with Quick Connect", filled = false) {
                    jfCode = ""
                    jfStatus = "Starting Quick Connect…"
                    scope.launch {
                        // Find a server if the URL field is empty.
                        var url = jfUrl
                        if (url.isBlank()) {
                            jfStatus = "Searching for a server…"
                            val servers = JellyfinAuth.discoverServers()
                            if (servers.isEmpty()) {
                                jfStatus = "No server found — enter the URL and retry"
                                return@launch
                            }
                            if (servers.size > 1) {
                                // several answered: let the user pick instead of trusting the first
                                jfChoices = servers
                                jfStatus = "Found ${servers.size} servers — pick yours, then sign in again"
                                return@launch
                            }
                            url = servers.first().url
                            jfUrl = url
                            jfStatus = "Using ${servers.first().name} ($url)"
                        }
                        if (!JellyfinAuth.quickConnectEnabled(url)) {
                            jfStatus = "Enable Quick Connect on your Jellyfin server first"
                            return@launch
                        }
                        JellyfinAuth.initiate(url).onSuccess { quick ->
                            jfCode = quick.code
                            jfStatus = "Waiting for approval…"
                            JellyfinAuth.poll(url, quick.secret).onSuccess { (token, userId, userName) ->
                                SettingsStore.saveJellyfin(context, url, userName, token, userId)
                                jfCode = ""
                                jfStatus = "Connected ✓ ($url)"
                            }.onFailure {
                                jfCode = ""
                                jfStatus = "Approval timed out — try again"
                            }
                        }.onFailure {
                            jfCode = ""
                            jfStatus = "Couldn't start Quick Connect — try again"
                        }
                    }
                }
            }
            if (jfCode.isNotBlank()) {
                Spacer(Modifier.height(16.dp))
                Text("In Jellyfin (web/app) → Quick Connect,", size = 14.sp, color = Color(0xFF8A93A6))
                Spacer(Modifier.height(2.dp))
                Text("enter this code:", size = 14.sp, color = Color(0xFF8A93A6))
                Spacer(Modifier.height(8.dp))
                Text(jfCode, size = 44.sp, weight = FontWeight.Bold, color = Color.White)
            }
            StatusLine(jfStatus)

            Spacer(Modifier.height(36.dp))

            // ---- Plex ----
            SectionHeader("Plex")
            LabeledField("Server URL", plexUrl, { plexUrl = it }, hint = "http://192.168.0.x:32400 (or https:// if remote)")
            CleartextWarning(plexUrl)
            LabeledField("Token", plexToken, { plexToken = it }, password = true)
            Spacer(Modifier.height(12.dp))
            androidx.compose.foundation.layout.Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ActionButton("Save") {
                    plexStatus = "Saving…"
                    scope.launch {
                        SettingsStore.savePlex(context, plexUrl, plexToken)
                        // Validate: a failed request must not look like success.
                        plexStatus = PlexClient.onDeckResult(plexUrl, plexToken).fold(
                            onSuccess = { items -> if (items.isNotEmpty()) "Saved ✓ (${items.size} items)" else "Saved ✓" },
                            onFailure = { "Saved, but couldn't reach the server — check the URL and token" },
                        )
                    }
                }
                ActionButton("Sign in with PIN", filled = false) {
                    plexPinCode = ""
                    plexStatus = "Requesting PIN…"
                    scope.launch {
                        PlexAuth.requestPin().onSuccess { pin ->
                            plexPinCode = pin.code
                            plexStatus = "Waiting for authorization…"
                            PlexAuth.pollToken(pin.id).onSuccess { token ->
                                plexToken = token
                                plexPinCode = ""
                                if (plexUrl.isNotBlank()) {
                                    // User typed a server URL — honor it.
                                    SettingsStore.savePlex(context, plexUrl, token)
                                    plexStatus = "Connected ✓"
                                } else {
                                    plexStatus = "Finding your server…"
                                    val discovered = PlexAuth.discoverServer(token)
                                    if (discovered != null) {
                                        plexUrl = discovered
                                        SettingsStore.savePlex(context, discovered, token)
                                        plexStatus = "Connected ✓ ($discovered)"
                                    } else {
                                        plexStatus = "Signed in — enter your server URL and Save"
                                    }
                                }
                            }.onFailure {
                                plexPinCode = ""
                                plexStatus = "Authorization timed out — try again"
                            }
                        }.onFailure {
                            plexPinCode = ""
                            plexStatus = "Couldn't request a PIN — try again"
                        }
                    }
                }
            }
            if (plexPinCode.isNotBlank()) {
                Spacer(Modifier.height(16.dp))
                Text("On a phone/computer go to", size = 14.sp, color = Color(0xFF8A93A6))
                Spacer(Modifier.height(2.dp))
                Text("plex.tv/link", size = 18.sp, weight = FontWeight.SemiBold, color = Accent)
                Spacer(Modifier.height(10.dp))
                Text("and enter this code:", size = 14.sp, color = Color(0xFF8A93A6))
                Spacer(Modifier.height(8.dp))
                Text(plexPinCode, size = 44.sp, weight = FontWeight.Bold, color = Color.White)
            }
            StatusLine(plexStatus)

            Spacer(Modifier.height(40.dp))
            ActionButton("Done", filled = false, onClick = onDone)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Text(
    text: String,
    size: androidx.compose.ui.unit.TextUnit = 16.sp,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Color.White,
) {
    androidx.compose.foundation.text.BasicText(
        text = text,
        style = TextStyle(color = color, fontSize = size, fontWeight = weight),
    )
}

/** S4: plain http is only allowed to LAN hosts — say so before the user hits Connect. */
@Composable
private fun CleartextWarning(url: String) {
    val parsed = url.trim().toHttpUrlOrNull() ?: return
    if (!parsed.isHttps && !isPrivateHost(parsed.host)) {
        Text("⚠ Plain http:// is only allowed on your home network. Use https:// for a remote server.",
            size = 13.sp, color = Color(0xFFE7B24A))
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(title, size = 22.sp, weight = FontWeight.SemiBold, color = Accent)
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun StatusLine(status: String) {
    if (status.isNotBlank()) {
        Spacer(Modifier.height(8.dp))
        Text(status, size = 14.sp, color = Color(0xFF9FC79A))
    }
}

@Composable
private fun LabeledField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    hint: String = "",
    password: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Column(modifier = Modifier.padding(bottom = 14.dp)) {
        Text(label, size = 13.sp, color = Color(0xFF8A93A6))
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(FieldBg, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    color = if (focused) Accent else Color(0xFF2A2F3C),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                // BasicTextField is itself focusable; the shared interactionSource
                // lets the surrounding box react to D-pad focus.
                interactionSource = interaction,
                textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
                cursorBrush = SolidColor(Accent),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (password) KeyboardType.Password else KeyboardType.Uri,
                ),
            )
            if (value.isEmpty() && hint.isNotBlank()) {
                Text(hint, size = 16.sp, color = Color(0xFF4A5160))
            }
        }
    }
}

@Composable
private fun ActionButton(
    label: String,
    filled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val bg = when {
        focused -> Accent
        filled -> Color(0xFF1C2130)
        else -> Color.Transparent
    }
    val fg = if (focused) Color(0xFF05070D) else Color.White
    Box(
        modifier = Modifier
            // clickable() makes the element focusable and fires on D-pad
            // center / Enter when focused, which is what TV remotes send.
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .background(bg, androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
            .border(
                width = 1.dp,
                color = if (focused) Accent else Color(0xFF2A2F3C),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
            )
            .padding(horizontal = 28.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, size = 16.sp, weight = FontWeight.SemiBold, color = fg)
    }
}
