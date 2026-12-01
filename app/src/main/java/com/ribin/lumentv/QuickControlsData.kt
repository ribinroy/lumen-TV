package com.ribin.lumentv

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

private const val TAG = "QuickControls"

// ---------------------------------------------------------------------------------------------
// Hand-offs: things only the system may do (pair / forget a device, pick the sound output,
// restart) open the system screen for it. Each is the first candidate that resolves to an
// exported activity on this device, or null, in which case the entry is not shown.
// ---------------------------------------------------------------------------------------------
internal object SystemScreens {
    private const val TV_SETTINGS = "com.android.tv.settings"

    /** Android TV's "searching for accessories" pairing flow (TvSettings AddAccessoryActivity). */
    fun pairAccessory(c: Context): Intent? = firstResolving(
        c,
        Intent("com.google.android.intent.action.CONNECT_INPUT"),
        Intent().setClassName(TV_SETTINGS, "$TV_SETTINGS.accessories.AddAccessoryActivity"),
        Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
    )

    /** Where paired devices are renamed / disconnected / forgotten ("Remotes & accessories"). */
    fun bluetooth(c: Context): Intent? = firstResolving(c, Intent(Settings.ACTION_BLUETOOTH_SETTINGS), Intent(Settings.ACTION_SETTINGS))

    fun sound(c: Context): Intent? = firstResolving(c, Intent(Settings.ACTION_SOUND_SETTINGS))

    /** "About" holds Restart on Android TV. */
    fun about(c: Context): Intent? = firstResolving(c, Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))

    fun accessibility(c: Context): Intent? = firstResolving(c, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

    fun appDetails(c: Context): Intent? =
        firstResolving(c, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.packageName, null)))

    private fun firstResolving(c: Context, vararg candidates: Intent): Intent? = candidates.firstOrNull { i ->
        val ai = runCatching { c.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo }.getOrNull()
        // a non-exported or permission-guarded activity resolves fine and then throws on start
        ai != null && ai.exported && (ai.permission == null || c.checkSelfPermission(ai.permission) == PackageManager.PERMISSION_GRANTED)
    }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** False when the screen could not be opened after all (the row then says so). */
    fun open(c: Context, intent: Intent): Boolean =
        runCatching { c.startActivity(intent) }.onFailure { Log.w(TAG, "hand-off failed: $intent", it) }.isSuccess
}

// ---------------------------------------------------------------------------------------------
// Bluetooth: read-only. Paired devices, what they are, and whether they are connected.
// ---------------------------------------------------------------------------------------------
internal data class BtDevice(val address: String, val name: String, val kind: String, val connected: Boolean)

internal sealed interface BtState {
    data object Absent : BtState
    data object NeedsPermission : BtState
    data object Off : BtState
    data class On(val devices: List<BtDevice>) : BtState
}

private const val PROFILE_HID_HOST = 4 // BluetoothProfile.HID_HOST: remotes, gamepads, keyboards

private fun btPermitted(c: Context): Boolean =
    Build.VERSION.SDK_INT < 31 || c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

/** [refresh] re-reads now (after a permission answer); otherwise it follows the system's broadcasts. */
internal class BluetoothWatch(val state: State<BtState>, val refresh: () -> Unit)

@SuppressLint("MissingPermission")
@Composable
internal fun rememberBluetooth(): BluetoothWatch {
    val context = LocalContext.current.applicationContext
    val state = remember { mutableStateOf<BtState>(BtState.Absent) }
    val proxies = remember { HashMap<Int, BluetoothProfile>() }
    val manager = remember { context.getSystemService(BluetoothManager::class.java) }
    val adapter: BluetoothAdapter? = remember { runCatching { manager?.adapter }.getOrNull() }

    fun read(): BtState {
        if (adapter == null) return BtState.Absent
        if (!btPermitted(context)) return BtState.NeedsPermission
        return try {
            if (!adapter.isEnabled) return BtState.Off
            // Connected = in any profile's connected list (audio, headset, HID) or holding a GATT
            // link (LE remotes). BluetoothDevice.isConnected() would say it directly but is a
            // hidden API, so it is only tried, never relied on.
            val live = HashSet<String>()
            proxies.values.forEach { p -> runCatching { p.connectedDevices.forEach { live += it.address } } }
            runCatching { manager?.getConnectedDevices(BluetoothProfile.GATT)?.forEach { live += it.address } }
            BtState.On(
                adapter.bondedDevices.orEmpty().map { d ->
                    val name = (if (Build.VERSION.SDK_INT >= 30) runCatching { d.alias }.getOrNull() else null) ?: d.name ?: d.address
                    BtDevice(d.address, name, btKind(d, name), d.address in live || hiddenIsConnected(d))
                }.sortedWith(compareByDescending<BtDevice> { it.connected }.thenBy { it.name.lowercase() }),
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "bluetooth read denied", e)
            BtState.NeedsPermission
        }
    }
    val requested = remember { HashSet<Int>() } // asked for, may not have connected yet
    val watch = remember {
        object {
            val listener = object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) { proxies[profile] = proxy; state.value = read() }
                override fun onServiceDisconnected(profile: Int) { proxies.remove(profile); state.value = read() }
            }
            // also runs on refresh: the proxies can only be opened once the permission is there
            fun refresh() {
                if (adapter != null && btPermitted(context)) {
                    for (p in listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET, PROFILE_HID_HOST)) {
                        if (requested.add(p) && runCatching { adapter.getProfileProxy(context, listener, p) }.getOrNull() != true) requested.remove(p)
                    }
                }
                state.value = read()
            }
        }
    }

    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = watch.refresh()
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_NAME_CHANGED)
        }
        // EXPORTED: these come from the Bluetooth process, not system_server (all protected broadcasts)
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        watch.refresh()
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
            proxies.forEach { (p, proxy) -> runCatching { adapter?.closeProfileProxy(p, proxy) } }
            proxies.clear(); requested.clear()
        }
    }
    return remember { BluetoothWatch(state) { watch.refresh() } }
}

private val hiddenIsConnectedMethod by lazy { runCatching { BluetoothDevice::class.java.getMethod("isConnected") }.getOrNull() }
private fun hiddenIsConnected(d: BluetoothDevice): Boolean =
    runCatching { hiddenIsConnectedMethod?.invoke(d) as? Boolean }.getOrNull() == true

/** "Remote", "Headphones", "Speaker", "Gamepad"… from the class of device, else from the name. */
@SuppressLint("MissingPermission")
private fun btKind(d: BluetoothDevice, name: String): String {
    val cls = runCatching { d.bluetoothClass }.getOrNull()
    val dc = cls?.deviceClass ?: 0
    when (cls?.majorDeviceClass) {
        BluetoothClass.Device.Major.AUDIO_VIDEO -> return when (dc) {
            BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES, BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET,
            BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE -> "Headphones"
            BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER, BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO,
            BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO, BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO -> "Speaker"
            else -> byName(name) ?: "Audio device"
        }
        // peripheral minor bits: 0x40 keyboard, 0x80 pointing; low nibble 0x04 joystick, 0x08 gamepad, 0x0C remote
        BluetoothClass.Device.Major.PERIPHERAL -> return when {
            dc and 0x3C == 0x0C -> "Remote"
            dc and 0x3C == 0x08 || dc and 0x3C == 0x04 -> "Gamepad"
            dc and 0x40 != 0 -> "Keyboard"
            dc and 0x80 != 0 -> "Mouse"
            else -> byName(name) ?: "Input device"
        }
    }
    // LE-only devices (most TV remotes) usually report no class at all
    return byName(name) ?: "Bluetooth device"
}

private fun byName(name: String): String? {
    val n = name.lowercase()
    fun has(vararg w: String) = w.any { it in n }
    return when {
        has("remote", "rcu", "fernbedienung") -> "Remote"
        has("controller", "gamepad", "dualsense", "dualshock", "xbox", "joy-con", "8bitdo") -> "Gamepad"
        has("buds", "headphone", "headset", "airpods", "earphone", "kopfhörer", "wh-", "wf-") -> "Headphones"
        has("speaker", "soundbar", "boom", "soundlink", "lautsprecher") -> "Speaker"
        has("keyboard", "tastatur") -> "Keyboard"
        else -> null
    }
}

// ---------------------------------------------------------------------------------------------
// Sound: where media audio goes, and the media volume. Android picks the output itself
// (Bluetooth audio wins while connected); choosing it needs MODIFY_AUDIO_ROUTING (signature).
// ---------------------------------------------------------------------------------------------
internal data class SoundState(
    val output: String,        // "TV (HDMI)", "WH-1000XM4 (Bluetooth)"
    val hdmi: Boolean,         // over HDMI the level is usually the TV's business (CEC)
    val level: Int, val max: Int, val muted: Boolean,
    val fixed: Boolean,        // AudioManager.isVolumeFixed: volume calls are ignored
)

private fun outputLabel(d: AudioDeviceInfo): String {
    val product = d.productName?.toString()?.takeIf { it.isNotBlank() && it != Build.MODEL }
    return when (d.type) {
        AudioDeviceInfo.TYPE_HDMI -> "TV (HDMI)"
        AudioDeviceInfo.TYPE_HDMI_ARC, 29 /* HDMI_EARC */ -> "Receiver (HDMI ARC)"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26, 27, 30 /* BLE headset / speaker / broadcast */ ->
            if (product != null) "$product (Bluetooth)" else "Bluetooth"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY ->
            if (product != null) "$product (USB)" else "USB audio"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Headphone jack"
        AudioDeviceInfo.TYPE_LINE_DIGITAL -> "Digital out (S/PDIF)"
        AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_AUX_LINE -> "Line out"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Built-in speaker"
        else -> product ?: "This device"
    }
}

private fun isBluetoothOut(t: Int) = t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == 26 || t == 27 || t == 30
private fun isHdmiOut(t: Int) = t == AudioDeviceInfo.TYPE_HDMI || t == AudioDeviceInfo.TYPE_HDMI_ARC || t == 29

/**
 * The device media is routed to. API 33+ can ask (getAudioDevicesForAttributes); before that
 * there is only the list of everything attached, so apply the platform's own priority for
 * media: Bluetooth audio, then wired / USB, then HDMI, then whatever is built in.
 */
@Suppress("DEPRECATION")
private fun mediaOutput(am: AudioManager): AudioDeviceInfo? {
    if (Build.VERSION.SDK_INT >= 33) {
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        runCatching { am.getAudioDevicesForAttributes(attrs).firstOrNull() }.getOrNull()?.let { return it }
    }
    val outs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }.getOrDefault(emptyList())
    val rank = { d: AudioDeviceInfo ->
        when {
            isBluetoothOut(d.type) -> if (d.type != AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || am.isBluetoothA2dpOn) 0 else 9
            d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET -> 1
            d.type == AudioDeviceInfo.TYPE_USB_HEADSET || d.type == AudioDeviceInfo.TYPE_USB_DEVICE -> 2
            isHdmiOut(d.type) -> 3
            d.type == AudioDeviceInfo.TYPE_LINE_DIGITAL || d.type == AudioDeviceInfo.TYPE_LINE_ANALOG -> 4
            d.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> 5
            else -> 8 // telephony, remote submix and friends: never what the user hears
        }
    }
    return outs.minByOrNull(rank)?.takeIf { rank(it) < 8 }
}

internal fun readSound(c: Context): SoundState {
    val am = c.getSystemService(AudioManager::class.java)
    val out = mediaOutput(am)
    return SoundState(
        output = out?.let(::outputLabel) ?: "This device",
        hdmi = out != null && isHdmiOut(out.type),
        level = runCatching { am.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0),
        max = runCatching { am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0),
        muted = runCatching { am.isStreamMute(AudioManager.STREAM_MUSIC) }.getOrDefault(false),
        fixed = am.isVolumeFixed,
    )
}

/**
 * Same path as the remote's volume keys: on an HDMI source with CEC volume control, AudioService
 * forwards it to the TV instead of changing its own (full-volume) level. FLAG_SHOW_UI brings up
 * the system volume bar, which is the only feedback in that case.
 */
internal fun adjustVolume(c: Context, direction: Int): Boolean = runCatching {
    c.getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
}.onFailure { Log.w(TAG, "volume change refused", it) }.isSuccess

/** [refresh] re-reads now; otherwise it follows output and volume changes. */
internal class SoundWatch(val state: State<SoundState>, val refresh: () -> Unit)

@Composable
internal fun rememberSound(): SoundWatch {
    val context = LocalContext.current.applicationContext
    val state = remember { mutableStateOf(readSound(context)) }
    DisposableEffect(Unit) {
        val am = context.getSystemService(AudioManager::class.java)
        val devices = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) { state.value = readSound(context) }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) { state.value = readSound(context) }
        }
        val volume = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { state.value = readSound(context) }
        }
        am.registerAudioDeviceCallback(devices, null)
        ContextCompat.registerReceiver(
            context, volume,
            IntentFilter().apply { addAction("android.media.VOLUME_CHANGED_ACTION"); addAction("android.media.STREAM_MUTE_CHANGED_ACTION") },
            ContextCompat.RECEIVER_EXPORTED,
        )
        onDispose {
            am.unregisterAudioDeviceCallback(devices)
            runCatching { context.unregisterReceiver(volume) }
        }
    }
    return remember { SoundWatch(state) { state.value = readSound(context) } }
}
