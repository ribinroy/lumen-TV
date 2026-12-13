package com.ribin.lumentv

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import java.net.Inet4Address

/*
 * Wi-Fi section of Settings.
 *
 * What an ordinary app may do (LumenTV targets API 34, is not a system app):
 *  - read the current connection and scan for nearby networks: yes, done here
 *    (the scan list needs the Location permission and Location switched on);
 *  - join / forget a network, or switch Wi-Fi on: no. WifiManager.addNetwork, enableNetwork,
 *    removeNetwork, disconnect and setWifiEnabled always fail for apps targeting Android 10+.
 * So those actions open the system network screen; nothing here pretends to connect.
 */

// Same palette as SettingsActivity (its values are private to that file).
private val WAccent = Color(0xFF8FB9FF)
private val WOn = Color(0xFF63D6A0)
private val WMuted = Color(0xFF8A93A6)
private val WCardBg = Color(0x0AFFFFFF)
private val WCardFocusedBg = Color(0x1FFFFFFF)
private val WBorder = Color(0x12FFFFFF)

private const val UNKNOWN_SSID = "<unknown ssid>"
private const val MAX_NETWORKS = 14

/** The live connection: Wi-Fi and, when a cable is plugged in, Ethernet. */
internal data class WifiLink(
    val hasWifi: Boolean = true,
    val wifiOn: Boolean = false,
    val wifiConnected: Boolean = false,
    /** null when Android withholds the name (no Location permission, or Location off). */
    val ssid: String? = null,
    val rssi: Int = 0,
    val mbps: Int = 0,
    val frequency: Int = 0,
    val wifiIp: String? = null,
    val ethernet: Boolean = false,
    val ethernetIp: String? = null,
    /** the default network reached the internet (Android's own check) */
    val online: Boolean = false,
)

/** One nearby network name (its strongest access point). */
internal data class WifiNetwork(
    val ssid: String,
    val rssi: Int,
    val secured: Boolean,
    val enterprise: Boolean,
    val frequency: Int,
)

/** 0..4 bars from dBm. */
internal fun wifiBars(rssi: Int): Int = when {
    rssi >= -55 -> 4
    rssi >= -66 -> 3
    rssi >= -77 -> 2
    rssi >= -88 -> 1
    else -> 0
}

private fun signalWord(rssi: Int): String = when (wifiBars(rssi)) {
    4 -> "Excellent signal"
    3 -> "Good signal"
    2 -> "Fair signal"
    else -> "Weak signal"
}

private fun bandLabel(frequency: Int): String? = when {
    frequency in 2400..2500 -> "2.4 GHz"
    frequency in 4900..5900 -> "5 GHz"
    frequency in 5925..7125 -> "6 GHz"
    else -> null
}

/**
 * Android allows a foreground app 4 scans per 2 minutes; a 5th just fails. Counted per process
 * (not per screen) so leaving and re-entering the section can't burn the budget.
 * Main thread only.
 */
private object ScanBudget {
    private const val WINDOW_MS = 120_000L
    private const val MAX = 4
    private val times = ArrayDeque<Long>()

    /** 0 when a scan may start now, else how long until one may. */
    fun waitMs(now: Long): Long {
        while (times.isNotEmpty() && now - times.first() >= WINDOW_MS) times.removeFirst()
        return if (times.size < MAX) 0L else WINDOW_MS - (now - times.first())
    }

    fun record(now: Long) { times.addLast(now) }
    fun sinceLastMs(now: Long): Long = times.lastOrNull()?.let { now - it } ?: Long.MAX_VALUE
}

/** Reads Wi-Fi state and listens for changes between [start] and [stop]. Main thread only. */
private class WifiController(private val app: Context) {
    private val wifi: WifiManager? = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val cm: ConnectivityManager? = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val location: LocationManager? = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val main = Handler(Looper.getMainLooper())
    private var started = false

    var link by mutableStateOf(WifiLink(hasWifi = app.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI)))
        private set
    var networks by mutableStateOf<List<WifiNetwork>>(emptyList())
        private set
    var hasPermission by mutableStateOf(false)
        private set
    var locationOn by mutableStateOf(true)
        private set
    var scanning by mutableStateOf(false)
        private set
    /** bumped on every scan start, so the screen can time a scan out */
    var scanToken by mutableStateOf(0)
        private set
    /** why the list may be stale (throttled / refused), or null */
    var scanNote by mutableStateOf<String?>(null)
        private set

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val received = intent ?: return
            when (received.action) {
                WifiManager.SCAN_RESULTS_AVAILABLE_ACTION -> {
                    val fresh = received.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, true)
                    if (scanning) {
                        scanning = false
                        scanNote = if (fresh) null else "Android skipped that scan. Showing the last results."
                    }
                    readNetworks()
                }
                // every few seconds: only the current connection / signal changes, so don't
                // re-read and regroup the whole scan list on the main thread
                WifiManager.RSSI_CHANGED_ACTION -> readLink()
                else -> refresh() // Wi-Fi on/off, connected/disconnected, Location on/off
            }
        }
    }

    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = readLink()
        override fun onLost(network: Network) = readLink()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = readLink()
        override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = readLink()
    }

    fun start() {
        if (started) return
        started = true
        val filter = IntentFilter().apply {
            addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            addAction(WifiManager.RSSI_CHANGED_ACTION)
            addAction(LocationManager.MODE_CHANGED_ACTION)
        }
        // all of these are system-only broadcasts
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else app.registerReceiver(receiver, filter)
        runCatching { cm?.registerDefaultNetworkCallback(netCallback, main) }
        refresh()
        // show what Android already has, and look again unless we just did
        if (ScanBudget.sinceLastMs(SystemClock.elapsedRealtime()) > 20_000L) scan(userAsked = false)
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { app.unregisterReceiver(receiver) }
        runCatching { cm?.unregisterNetworkCallback(netCallback) }
        scanning = false
    }

    fun refresh() {
        hasPermission = app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        locationOn = runCatching { location?.isLocationEnabled }.getOrNull() ?: true
        readLink()
        readNetworks()
    }

    @Suppress("DEPRECATION") // allNetworks / connectionInfo: still the simple way to read this on API 28..34
    private fun readLink() {
        val hasWifi = link.hasWifi
        val wifiOn = runCatching { wifi?.isWifiEnabled }.getOrNull() == true
        var wifiNet: Network? = null
        var ethNet: Network? = null
        runCatching {
            for (n in cm?.allNetworks.orEmpty()) {
                val caps = cm?.getNetworkCapabilities(n) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                if (wifiNet == null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifiNet = n
                if (ethNet == null && caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) ethNet = n
            }
        }
        val info = if (wifiNet != null) runCatching { wifi?.connectionInfo }.getOrNull() else null
        val ssid = info?.ssid?.takeIf { it.isNotEmpty() && it != UNKNOWN_SSID }?.removeSurrounding("\"")
        val online = runCatching {
            cm?.activeNetwork?.let { cm?.getNetworkCapabilities(it) }
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }.getOrNull() == true
        link = WifiLink(
            hasWifi = hasWifi,
            wifiOn = wifiOn,
            wifiConnected = wifiNet != null,
            ssid = ssid,
            rssi = info?.rssi ?: 0,
            mbps = info?.linkSpeed ?: 0,
            frequency = info?.frequency ?: 0,
            wifiIp = ipOf(wifiNet),
            ethernet = ethNet != null,
            ethernetIp = ipOf(ethNet),
            online = online,
        )
    }

    private fun ipOf(network: Network?): String? = runCatching {
        if (network == null) return@runCatching null
        cm?.getLinkProperties(network)?.linkAddresses
            ?.firstOrNull { it.address is Inet4Address }?.address?.hostAddress
    }.getOrNull()

    /** Android's latest scan results (cached ones too); empty without permission / Location. */
    @Suppress("DEPRECATION") // ScanResult.SSID: the replacement is API 33+
    private fun readNetworks() {
        if (!link.wifiOn || !hasPermission || !locationOn) { networks = emptyList(); return }
        // checked again right here, not only via the cached flag: it can be revoked meanwhile
        if (app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            networks = emptyList(); return
        }
        val results = runCatching { wifi?.scanResults }.getOrNull().orEmpty()
        networks = results
            .filter { !it.SSID.isNullOrEmpty() } // hidden networks have no name to show
            .groupBy { it.SSID }
            .map { (ssid, aps) ->
                val best = aps.maxByOrNull { it.level }!!
                val caps = best.capabilities.orEmpty()
                val enterprise = caps.contains("EAP")
                WifiNetwork(
                    ssid = ssid,
                    rssi = best.level,
                    secured = enterprise || caps.contains("PSK") || caps.contains("SAE") || caps.contains("WEP"),
                    enterprise = enterprise,
                    frequency = best.frequency,
                )
            }
            .sortedByDescending { it.rssi }
            .take(MAX_NETWORKS)
    }

    /** Ask Android for a fresh scan. Results arrive by broadcast; cached ones stay on screen. */
    @Suppress("DEPRECATION") // startScan: deprecated without replacement, still honoured
    fun scan(userAsked: Boolean) {
        if (!started || scanning || !link.wifiOn || !hasPermission || !locationOn) return
        val now = SystemClock.elapsedRealtime()
        val wait = ScanBudget.waitMs(now)
        if (wait > 0) {
            if (userAsked) scanNote = "Android allows 4 scans every 2 minutes. Try again in ${(wait + 999) / 1000} s."
            return
        }
        val accepted = runCatching { wifi?.startScan() }.getOrNull() == true
        if (accepted) {
            ScanBudget.record(now)
            scanning = true
            scanToken++
            scanNote = null
        } else {
            scanNote = "Android refused to scan right now. Showing the last results."
            readNetworks()
        }
    }

    /** No results broadcast came back: stop the spinner and show what there is. */
    fun scanTimedOut(token: Int) {
        if (!scanning || token != scanToken) return
        scanning = false
        scanNote = "The scan didn't finish. Showing the last results."
        readNetworks()
    }
}

/** Open the system screen that can join / forget networks. False when the device has none. */
internal fun openSystemWifiSettings(context: Context): Boolean = startFirst(
    context,
    Intent(Settings.ACTION_WIFI_SETTINGS),
    // Android TV's network screen by name, for builds that don't answer the standard action
    Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.connectivity.NetworkActivity"),
    Intent(Settings.ACTION_WIRELESS_SETTINGS),
    Intent(Settings.ACTION_SETTINGS),
)

private fun openLocationSettings(context: Context): Boolean = startFirst(
    context,
    Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS),
    Intent(Settings.ACTION_SETTINGS),
)

private fun openAppDetails(context: Context): Boolean = startFirst(
    context,
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
    Intent(Settings.ACTION_SETTINGS),
)

private fun startFirst(context: Context, vararg intents: Intent): Boolean {
    for (intent in intents) {
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // not found, or not exported on this build: try the next one
        if (runCatching { context.startActivity(intent) }.isSuccess) return true
    }
    return false
}

/** The whole Wi-Fi section: this connection, then the networks nearby. */
@Composable
internal fun WifiSection() {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val ctrl = remember { WifiController(context.applicationContext) }
    var noSystemScreen by remember { mutableStateOf(false) }
    var permissionDenied by remember { mutableStateOf(false) }

    // listen only while the screen is visible: also re-reads everything on the way back
    // from the system Wi-Fi screen
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            ctrl.start()
            try { awaitCancellation() } finally { ctrl.stop() }
        }
    }
    DisposableEffect(Unit) { onDispose { ctrl.stop() } }
    LaunchedEffect(ctrl.scanToken) {
        val token = ctrl.scanToken
        if (ctrl.scanning) { delay(15_000); ctrl.scanTimedOut(token) }
    }

    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        permissionDenied = granted[Manifest.permission.ACCESS_FINE_LOCATION] != true
        ctrl.refresh()
        ctrl.scan(userAsked = false)
    }
    val openWifi = { noSystemScreen = !openSystemWifiSettings(context) }

    val link = ctrl.link
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ConnectionRow(link, onClick = openWifi)
        if (noSystemScreen) {
            WT("This device has no system Wi-Fi screen that LumenTV can open.", 10.5.sp, FontWeight.Medium, WMuted, Modifier.padding(horizontal = 4.dp))
        }

        when {
            !link.hasWifi -> WT("This device has no Wi-Fi.", 11.5.sp, FontWeight.Medium, WMuted, Modifier.padding(start = 4.dp, top = 6.dp))
            !link.wifiOn -> WifiRow(onClick = openWifi) {
                RowText("Wi-Fi is off", "Switch it on in the system Wi-Fi screen")
                WPill("Open")
            }
            !ctrl.hasPermission -> WifiRow(onClick = {
                if (permissionDenied) openAppDetails(context)
                else askPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }) {
                RowText(
                    "Show nearby networks",
                    if (permissionDenied) "Location was not allowed. Allow it for LumenTV under Permissions"
                    else "Android only gives Wi-Fi names to apps with the Location permission",
                )
                WPill(if (permissionDenied) "Open" else "Allow")
            }
            !ctrl.locationOn -> WifiRow(onClick = { openLocationSettings(context) }) {
                RowText("Location is off", "Android hides nearby networks while Location is off")
                WPill("Open")
            }
            else -> {
                Row(Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    WT("Nearby networks", 12.sp, FontWeight.Bold, Color.White, Modifier.weight(1f))
                    WT("Joining and forgetting happen in the system Wi-Fi screen", 10.sp, FontWeight.Medium, WMuted)
                }
                WifiRow(onClick = { ctrl.scan(userAsked = true) }) {
                    RowText(
                        "Scan again",
                        ctrl.scanNote ?: when {
                            ctrl.scanning -> "Looking for networks…"
                            ctrl.networks.isEmpty() -> "No networks found"
                            ctrl.networks.size == 1 -> "1 network found"
                            else -> "${ctrl.networks.size} networks found"
                        },
                    )
                    WPill(if (ctrl.scanning) "Scanning…" else "Scan")
                }
                ctrl.networks.forEach { n ->
                    key(n.ssid) {
                        NetworkRow(n, connected = link.wifiConnected && link.ssid == n.ssid, onClick = openWifi)
                    }
                }
            }
        }
    }
}

/** Top row: what the device is connected through right now. OK opens the system screen. */
@Composable
private fun ConnectionRow(link: WifiLink, onClick: () -> Unit) {
    val title: String
    val detail: String
    when {
        link.wifiConnected -> {
            title = link.ssid ?: "Wi-Fi"
            detail = listOfNotNull(
                if (link.online) "Connected" else "Connected, no internet",
                signalWord(link.rssi),
                bandLabel(link.frequency),
                if (link.mbps > 0) "${link.mbps} Mbps" else null,
                link.wifiIp,
                if (link.ethernet) "Ethernet also plugged in" else null,
            ).joinToString(" · ")
        }
        link.ethernet -> {
            title = "Ethernet"
            detail = listOfNotNull(
                if (link.online) "Connected by cable" else "Cable connected, no internet",
                link.ethernetIp,
                if (link.hasWifi && link.wifiOn) "Wi-Fi not in use" else null,
            ).joinToString(" · ")
        }
        else -> {
            title = "Not connected"
            detail = if (link.hasWifi) "Join a network in the system Wi-Fi screen" else "Plug in a network cable"
        }
    }
    WifiRow(onClick = onClick) {
        if (link.wifiConnected) {
            SignalIcon(wifiBars(link.rssi), WOn)
            Spacer(Modifier.width(12.dp))
        }
        RowText(title, detail)
        WPill(if (link.wifiConnected) "Change or forget" else "Wi-Fi settings")
    }
}

@Composable
private fun NetworkRow(n: WifiNetwork, connected: Boolean, onClick: () -> Unit) {
    WifiRow(onClick = onClick) {
        SignalIcon(wifiBars(n.rssi), if (connected) WOn else Color.White)
        Spacer(Modifier.width(12.dp))
        RowText(
            n.ssid,
            listOfNotNull(
                when {
                    n.enterprise -> "Needs a sign-in"
                    n.secured -> "Needs a password"
                    else -> "Open"
                },
                bandLabel(n.frequency),
                signalWord(n.rssi),
            ).joinToString(" · "),
        )
        if (n.secured) {
            LockIcon()
            Spacer(Modifier.width(10.dp))
        }
        if (connected) WPill("Connected", WOn, chevron = false) else WPill("Join")
    }
}

@Composable
private fun RowScope.RowText(title: String, subtitle: String) {
    Column(Modifier.weight(1f)) {
        WT(title, 13.sp, FontWeight.SemiBold, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        WT(subtitle, 10.5.sp, FontWeight.Medium, WMuted)
    }
    Spacer(Modifier.width(12.dp))
}

/** Focusable glass row in the Settings style; fires on OK (a full press on this row). */
@Composable
private fun WifiRow(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    // a key-up alone can belong to a press that started elsewhere (another row, another screen)
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.012f else 1f, spring(dampingRatio = 0.75f, stiffness = 900f), label = "s")
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .scale(scale)
            .onFocusChanged { focused = it.isFocused; if (!it.isFocused) pressed = false }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                val ok = ev.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || ev.keyCode == KeyEvent.KEYCODE_ENTER ||
                    ev.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
                when {
                    !ok -> false
                    ev.action == KeyEvent.ACTION_DOWN -> { pressed = true; true }
                    ev.action == KeyEvent.ACTION_UP -> { if (pressed) { pressed = false; onClick() }; true }
                    else -> false
                }
            }
            .focusable()
            .background(if (focused) WCardFocusedBg else WCardBg, shape)
            .border(if (focused) 2.dp else 1.dp, if (focused) WAccent else WBorder, shape)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun WPill(label: String, color: Color = WAccent, chevron: Boolean = true) {
    Box(
        Modifier
            .height(26.dp)
            .background(Color(0x14FFFFFF), RoundedCornerShape(9.dp))
            .border(1.dp, Color(0x1AFFFFFF), RoundedCornerShape(9.dp))
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            WT(label, 11.5.sp, FontWeight.Bold, color, maxLines = 1)
            if (chevron) WT("›", 14.sp, FontWeight.Bold, WMuted, Modifier.padding(start = 6.dp), maxLines = 1)
        }
    }
}

/** Four rising bars; [bars] of them lit. */
@Composable
private fun SignalIcon(bars: Int, color: Color) {
    Canvas(Modifier.size(16.dp)) {
        val u = size.width / 16f
        for (i in 0 until 4) {
            val h = (4f + 3.5f * i) * u
            drawRoundRect(
                color.copy(alpha = if (i < bars.coerceAtLeast(1)) 0.95f else 0.22f),
                topLeft = Offset((1f + 3.8f * i) * u, size.height - h - 0.5f * u),
                size = Size(2.6f * u, h),
                cornerRadius = CornerRadius(1f * u),
            )
        }
    }
}

@Composable
private fun LockIcon() {
    Canvas(Modifier.size(13.dp)) {
        val u = size.width / 16f
        drawArc(WMuted, 180f, 180f, false, Offset(4.5f * u, 2f * u), Size(7f * u, 9f * u), style = Stroke(1.6f * u))
        drawRoundRect(WMuted, Offset(3f * u, 7f * u), Size(10f * u, 7.5f * u), CornerRadius(1.6f * u))
    }
}

@Composable
private fun WT(
    text: String,
    size: TextUnit,
    weight: FontWeight,
    color: Color = Color.White,
    modifier: Modifier = Modifier,
    maxLines: Int = 2,
) {
    BasicText(
        text = text,
        modifier = modifier,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(color = color, fontSize = size, fontWeight = weight, fontFamily = Manrope),
    )
}
