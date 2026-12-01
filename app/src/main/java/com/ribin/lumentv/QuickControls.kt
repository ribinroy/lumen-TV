package com.ribin.lumentv

import android.Manifest
import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

// Same palette as SettingsActivity (its values are private to that file).
private val Accent = Color(0xFF8FB9FF)
private val OnColor = Color(0xFF63D6A0)
private val Muted = Color(0xFF8A93A6)
private val CardBg = Color(0x0AFFFFFF)
private val CardFocusedBg = Color(0x1FFFFFFF)
private val BorderC = Color(0x12FFFFFF)

/**
 * Settings > Quick controls: the everyday device controls, so the system settings app is
 * rarely needed. What a normal app may do happens here; everything else is a row that says
 * it opens system settings, and is left out when that screen does not exist on the device.
 * One lazy item: [firstRow] lands on the first focusable row whatever state the groups are in.
 */
@Composable
internal fun QuickControlsSection(firstRow: FocusRequester) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val bluetooth = rememberBluetooth()
    val sound = rememberSound()
    // back from a system screen: things may have changed without a broadcast reaching us
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) { bluetooth.refresh(); sound.refresh() }
    }
    val pairIntent = remember { SystemScreens.pairAccessory(context) }
    val btIntent = remember { SystemScreens.bluetooth(context) }
    val soundIntent = remember { SystemScreens.sound(context) }

    // the permission row is replaced by the device list once allowed: focus would be left on nothing
    val needsPermission = bluetooth.state.value == BtState.NeedsPermission
    var hadPermissionRow by remember { mutableStateOf(needsPermission) }
    LaunchedEffect(needsPermission) {
        if (hadPermissionRow && !needsPermission) runCatching { firstRow.requestFocus() }
        hadPermissionRow = needsPermission
    }

    Column(Modifier.fillMaxWidth().focusRequester(firstRow), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GroupLabel("Bluetooth", first = true)
        BluetoothGroup(bluetooth, pairIntent, btIntent)
        GroupLabel("Sound")
        SoundGroup(sound, soundIntent, btIntent)
        GroupLabel("Sleep and power")
        PowerGroup()
    }
}

// ------------------------------------------------------------------------------- Bluetooth

@Composable
private fun BluetoothGroup(bluetooth: BluetoothWatch, pairIntent: Intent?, btIntent: Intent?) {
    val context = LocalContext.current
    when (val s = bluetooth.state.value) {
        BtState.Absent -> InfoRow("No Bluetooth", "This device has no Bluetooth radio")
        BtState.NeedsPermission -> BluetoothPermissionRow(bluetooth.refresh)
        BtState.Off -> {
            // turning the radio on from an app is deprecated / blocked on newer Android: hand off
            if (btIntent != null) HandOffRow("Bluetooth is off", "Opens system settings to turn it on", btIntent)
            else InfoRow("Bluetooth is off", "Turn it on in the system settings")
        }
        is BtState.On -> {
            if (s.devices.isEmpty()) InfoRow("No paired devices", "Remotes, headphones, speakers and gamepads show up here")
            s.devices.forEach { d ->
                // connect / disconnect / forget are hidden APIs: a device row leads to the system screen
                val status: @Composable RowScope.() -> Unit = {
                    T(if (d.connected) "Connected" else "Not connected", 11.sp, FontWeight.Bold, if (d.connected) OnColor else Muted)
                }
                if (btIntent != null) {
                    var failed by remember { mutableStateOf(false) }
                    CardRow(onClick = { failed = !SystemScreens.open(context, btIntent) }) {
                        TitleColumn(d.name, if (failed) "Couldn't open system settings" else "${d.kind} · OK opens system settings to manage it")
                        status()
                        T("›", 16.sp, FontWeight.Medium, Muted, Modifier.padding(start = 10.dp))
                    }
                } else InfoRow(d.name, d.kind, status)
            }
            if (pairIntent != null) HandOffRow("Pair a new device", "Opens the system pairing screen", pairIntent)
        }
    }
}

/** API 31+ only: BLUETOOTH_CONNECT is a runtime permission there ("Nearby devices"). */
@Composable
private fun BluetoothPermissionRow(onAnswered: () -> Unit) {
    val context = LocalContext.current
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refused = !granted
        onAnswered()
    }
    val details = remember { SystemScreens.appDetails(context) }
    CardRow(onClick = {
        // once refused the system may not show the dialog again: go to the app's permission page
        if (refused && details != null) SystemScreens.open(context, details)
        else runCatching { ask.launch(Manifest.permission.BLUETOOTH_CONNECT) }.onFailure { refused = true }
    }) {
        TitleColumn(
            "Allow Bluetooth access",
            when {
                !refused -> "Needed to list your paired devices"
                details != null -> "Not allowed. OK opens LumenTV's system page: allow Nearby devices there"
                else -> "Not allowed. Allow Nearby devices for LumenTV in the system settings"
            },
        )
        Pill("Allow")
    }
}

// ----------------------------------------------------------------------------------- Sound

@Composable
private fun SoundGroup(sound: SoundWatch, soundIntent: Intent?, btIntent: Intent?) {
    val context = LocalContext.current
    val s = sound.state.value
    // Android routes by itself; the nearest thing to "switch" is connecting a Bluetooth audio device
    val routing = "Android picks the output: Bluetooth audio takes over while it is connected"
    val target = soundIntent ?: btIntent
    if (target != null) {
        HandOffRow("Playing through ${s.output}", "$routing. OK opens system " + (if (soundIntent != null) "sound" else "Bluetooth") + " settings", target)
    } else InfoRow("Playing through ${s.output}", routing)

    val pct = if (s.max > 0) s.level * 100 / s.max else 0
    val sub = when {
        s.fixed -> "Fixed on this output: use the TV or receiver remote"
        s.muted -> "Muted"
        s.hdmi -> "$pct% · over HDMI the TV may apply its own level"
        else -> "$pct%"
    }
    InfoRow("Volume", sub) {
        // isVolumeFixed means these calls are ignored: no buttons rather than dead ones
        if (!s.fixed) {
            PillButton("−") { adjustVolume(context, AudioManager.ADJUST_LOWER); sound.refresh() }
            Spacer(Modifier.width(8.dp))
            PillButton("+") { adjustVolume(context, AudioManager.ADJUST_RAISE); sound.refresh() }
            Spacer(Modifier.width(10.dp))
            PillButton(if (s.muted) "Unmute" else "Mute", minWidth = 60.dp) {
                adjustVolume(context, AudioManager.ADJUST_TOGGLE_MUTE); sound.refresh()
            }
        }
    }
}

// --------------------------------------------------------------------------- Sleep and power

private val SLEEP_MINUTES = listOf(15, 30, 60, 90)

@Composable
private fun PowerGroup() {
    val context = LocalContext.current
    val connected by PowerControl.connected.collectAsState()
    val canWrite = remember { PowerControl.canWriteSecure(context) }
    val a11yIntent = remember { SystemScreens.accessibility(context) }
    val aboutIntent = remember { SystemScreens.about(context) }
    var turningOn by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    // binding the service is asynchronous: give it a few seconds before calling it a failure
    LaunchedEffect(turningOn, connected) {
        if (connected) { turningOn = false; note = null }
        else if (turningOn) { delay(5_000); turningOn = false; note = "Couldn't turn on. Try again, or enable it under system Accessibility" }
    }
    LaunchedEffect(Unit) { SleepTimer.restore(context) }

    // ---- the switch everything below depends on
    val about = "Lets LumenTV put the device to sleep and open the power menu. Uses an accessibility service that reads nothing"
    // ONE row for every state, so focus stays put when the service connects or disconnects
    if (connected || canWrite || a11yIntent != null) CardRow(onClick = {
        when {
            connected -> PowerControl.disable(context)
            canWrite -> if (!turningOn) {
                note = null
                turningOn = PowerControl.enable(context)
                if (!turningOn) note = "Couldn't turn on: the system refused the change"
            }
            // no adb grant: the user can still flip the service on by hand in the system list
            a11yIntent != null -> if (!SystemScreens.open(context, a11yIntent)) note = "Couldn't open system Accessibility settings"
        }
    }) {
        TitleColumn(
            "Power controls",
            when {
                connected -> "On: sleep timer, Sleep now and the power menu are available"
                note != null -> note!!
                canWrite -> about
                else -> "Off. OK opens system Accessibility settings: turn on “LumenTV power controls” there"
            },
        )
        Pill(if (connected) "On" else if (turningOn) "…" else "Off", if (connected) OnColor else Accent)
    } else InfoRow("Power controls", "Off. Needs WRITE_SECURE_SETTINGS granted to LumenTV over adb")

    if (connected) {
        SleepTimerRow()
        var sleepFailed by remember { mutableStateOf(false) }
        CardRow(onClick = { sleepFailed = !PowerControl.sleepNow() }) {
            TitleColumn("Sleep now", if (sleepFailed) "The system refused. Use the remote's power button" else "Puts the device to sleep, and the TV with it if HDMI-CEC is on")
        }
        var menuFailed by remember { mutableStateOf(false) }
        CardRow(onClick = { menuFailed = !PowerControl.powerMenu() }) {
            TitleColumn("Power menu", if (menuFailed) "The system refused to show it" else "Shows the system power menu: restart or power off")
            T("›", 16.sp, FontWeight.Medium, Muted)
        }
    }
    if (aboutIntent != null) HandOffRow("Restart from system settings", "Opens system settings › About, where Restart is", aboutIntent)
}

@Composable
private fun SleepTimerRow() {
    val context = LocalContext.current
    val deadline by SleepTimer.deadline.collectAsState()
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(deadline) {
        while (deadline != null) { now = SystemClock.elapsedRealtime(); delay(1_000) }
    }
    val left = deadline?.let { (it - now).coerceAtLeast(0) }
    val sub = when {
        left == null -> "Put the device to sleep after a set time"
        left >= 60_000 -> "Going to sleep in ${(left + 59_999) / 60_000} min"
        else -> "Going to sleep in ${left / 1000} s"
    }
    val firstPreset = remember { FocusRequester() }
    InfoRow("Sleep timer", sub) {
        SLEEP_MINUTES.forEachIndexed { i, m ->
            PillButton("$m min", minWidth = 54.dp, modifier = if (i == 0) Modifier.focusRequester(firstPreset) else Modifier) {
                SleepTimer.start(context, m)
            }
            Spacer(Modifier.width(6.dp))
        }
        // only while a timer runs, so there is never a Cancel that cancels nothing; it
        // disappears on use, so hand focus to a button that stays first
        if (left != null) PillButton("Cancel", minWidth = 54.dp) {
            runCatching { firstPreset.requestFocus() }
            SleepTimer.cancel(context)
        }
    }
}

// ------------------------------------------------- rows, in the Settings screen's visual style

@Composable
private fun GroupLabel(text: String, first: Boolean = false) {
    T(text.uppercase(), 9.5.sp, FontWeight.Bold, Muted, Modifier.padding(start = 4.dp, top = if (first) 0.dp else 10.dp))
}

@Composable
private fun RowScope.TitleColumn(title: String, subtitle: String) {
    Column(Modifier.weight(1f)) {
        T(title, 13.sp, FontWeight.SemiBold)
        Spacer(Modifier.height(2.dp))
        T(subtitle, 10.5.sp, FontWeight.Medium, Muted)
    }
    Spacer(Modifier.width(12.dp))
}

/** A row that leaves LumenTV for a system screen; says so if that fails. */
@Composable
private fun HandOffRow(title: String, subtitle: String, intent: Intent) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    CardRow(onClick = { failed = !SystemScreens.open(context, intent) }) {
        TitleColumn(title, if (failed) "Couldn't open that system screen on this device" else subtitle)
        T("›", 16.sp, FontWeight.Medium, Muted)
    }
}

/** Focusable card, fires on DPAD-center / Enter key-up (same behaviour as Settings' CardRow). */
@Composable
private fun CardRow(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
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
            .onOkKeyUp(onClick)
            .background(if (focused) CardFocusedBg else CardBg, shape)
            .border(if (focused) 2.dp else 1.dp, if (focused) Accent else BorderC, shape)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** A card that is not itself focusable: plain information, or a holder for pill buttons. */
@Composable
private fun InfoRow(title: String, subtitle: String, trailing: @Composable RowScope.() -> Unit = {}) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .background(CardBg, shape)
            .border(1.dp, BorderC, shape)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TitleColumn(title, subtitle)
        trailing()
    }
}

@Composable
private fun Pill(label: String, color: Color = Accent) {
    Box(
        Modifier
            .height(26.dp)
            .background(Color(0x14FFFFFF), RoundedCornerShape(9.dp))
            .border(1.dp, Color(0x1AFFFFFF), RoundedCornerShape(9.dp))
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(label, 11.5.sp, FontWeight.Bold, color)
            T("›", 14.sp, FontWeight.Bold, Muted, Modifier.padding(start = 6.dp))
        }
    }
}

@Composable
private fun PillButton(label: String, minWidth: Dp = 30.dp, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, spring(dampingRatio = 0.6f, stiffness = 1100f), label = "s")
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier
            .scale(scale)
            .widthIn(min = minWidth)
            .height(26.dp)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .onOkKeyUp(onClick)
            .background(if (focused) Accent else Color(0x14FFFFFF), shape)
            .border(1.dp, if (focused) Accent else BorderC, shape)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        T(label, 11.sp, FontWeight.Bold, if (focused) Color(0xFF0A0E16) else Color.White)
    }
}

private fun Modifier.onOkKeyUp(onClick: () -> Unit): Modifier = onKeyEvent { e ->
    val ev = e.nativeKeyEvent
    if (ev.action == KeyEvent.ACTION_UP &&
        (ev.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || ev.keyCode == KeyEvent.KEYCODE_ENTER || ev.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
    ) { onClick(); true } else false
}

@Composable
private fun T(
    text: String,
    size: TextUnit = 16.sp,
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
