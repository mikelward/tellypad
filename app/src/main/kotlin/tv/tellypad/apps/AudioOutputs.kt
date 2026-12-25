package tv.tellypad.apps

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import tv.tellypad.core.AudioDevice
import tv.tellypad.core.TellypadLog
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

internal const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
internal const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"

/** Whether the user allowed Tellypad to read connected Bluetooth device info (such as battery). */
fun hasBluetoothPermission(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

internal data class RawAudioOutput(
    val kind: AudioDevice.Kind,
    val name: String,
    val address: String?,
)

private fun readSystemOutputs(audio: AudioManager): List<RawAudioOutput> =
    audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { info ->
        RawAudioOutput(
            kind = kindOf(info.type),
            name = info.productName?.toString()?.trim().orEmpty(),
            address = info.address,
        )
    }

/** The headphones, speaker or soundbar connected to the TV, or null for its own speakers. */
internal fun audioDevice(
    context: Context,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    readInitialBattery: (Context, String) -> Int? = ::readBluetoothBattery,
    readOutputs: (AudioManager) -> List<RawAudioOutput> = ::readSystemOutputs,
): Flow<AudioDevice?> {
    val audio = context.getSystemService(AudioManager::class.java)
    val batteries = ConcurrentHashMap<String, Int>()
    return callbackFlow {
        batteries.clear()
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                trySend(Unit)
            }

            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                trySend(Unit)
            }
        }
        val batteryReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != ACTION_BATTERY_LEVEL_CHANGED) return
                if (!hasBluetoothPermission(ctx)) return
                val level = intent.getIntExtra(EXTRA_BATTERY_LEVEL, -1)
                val device = bluetoothDeviceFrom(intent) ?: return
                val address = normalizeAddress(device.address) ?: return
                if (level in 0..100) batteries[address] = level else batteries.remove(address)
                trySend(Unit)
            }
        }
        audio.registerAudioDeviceCallback(callback, null)
        ContextCompat.registerReceiver(
            context,
            batteryReceiver,
            IntentFilter(ACTION_BATTERY_LEVEL_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        trySend(Unit)
        awaitClose {
            batteries.clear()
            audio.unregisterAudioDeviceCallback(callback)
            try {
                context.unregisterReceiver(batteryReceiver)
            } catch (e: IllegalArgumentException) {
                TellypadLog.failure(e, "audio: battery receiver already unregistered")
            }
        }
    }.conflate().map {
        val canReadBattery = hasBluetoothPermission(context)
        val rawDevices = readOutputs(audio)
        val connectedAddresses = if (canReadBattery) {
            rawDevices.mapNotNull { info ->
                if (info.kind == AudioDevice.Kind.BLUETOOTH) normalizeAddress(info.address) else null
            }.toSet()
        } else {
            emptySet()
        }
        batteries.keys.retainAll(connectedAddresses)
        val devices = rawDevices.map { info ->
            val address = if (canReadBattery && info.kind == AudioDevice.Kind.BLUETOOTH) normalizeAddress(info.address) else null
            val battery = address?.let { addr ->
                batteries[addr] ?: readInitialBattery(context, addr)?.also { batteries[addr] = it }
            }
            AudioDevice(info.kind, info.name, battery)
        }
        AudioDevice.toShow(devices, Build.MODEL)
    }.distinctUntilChanged().flowOn(dispatcher)
}

internal fun bluetoothDeviceFrom(intent: Intent): BluetoothDevice? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
    } else {
        @Suppress("DEPRECATION")
        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
    }

internal fun normalizeAddress(raw: String?): String? =
    raw?.trim()?.uppercase(Locale.US)?.takeIf { it.isNotEmpty() && it != "00:00:00:00:00:00" }

private fun readBluetoothBattery(context: Context, address: String): Int? = try {
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
    val device = adapter.getRemoteDevice(address)
    val level = device.javaClass.getMethod("getBatteryLevel").invoke(device) as? Int
    level?.takeIf { it in 0..100 }
} catch (e: SecurityException) {
    TellypadLog.failure(e, "audio: Bluetooth battery query not permitted")
    null
} catch (e: ReflectiveOperationException) {
    TellypadLog.failure(e, "audio: Bluetooth battery method unavailable")
    null
} catch (e: IllegalArgumentException) {
    TellypadLog.failure(e, "audio: invalid Bluetooth address for battery query")
    null
}

internal fun kindOf(type: Int): AudioDevice.Kind = when (type) {
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_HEARING_AID,
    -> AudioDevice.Kind.BLUETOOTH

    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_USB_DEVICE,
    -> AudioDevice.Kind.WIRED

    AudioDeviceInfo.TYPE_HDMI_ARC,
    AudioDeviceInfo.TYPE_HDMI_EARC,
    -> AudioDevice.Kind.SOUNDBAR

    else -> AudioDevice.Kind.BUILT_IN
}

/**
 * Paired Bluetooth audio devices on this TV, with connected status and battery level when known.
 * Returns empty when `BLUETOOTH_CONNECT` isn't granted or Bluetooth is unavailable.
 */
internal fun readPairedAudioDevices(
    context: Context,
    connectedAudio: AudioDevice? = null,
    readOutputs: (AudioManager) -> List<RawAudioOutput> = ::readSystemOutputs,
    readBattery: (Context, String) -> Int? = ::readBluetoothBattery,
): List<tv.tellypad.core.PairedAudioDevice> {
    if (!hasBluetoothPermission(context)) return emptyList()
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
    val audio = context.getSystemService(AudioManager::class.java)
    val connectedAddresses = audio?.let { mgr ->
        readOutputs(mgr).mapNotNull { info ->
            if (info.kind == AudioDevice.Kind.BLUETOOTH) normalizeAddress(info.address) else null
        }.toSet()
    }.orEmpty()
    val bonded = try {
        adapter.bondedDevices.orEmpty()
    } catch (e: SecurityException) {
        TellypadLog.failure(e, "audio: paired Bluetooth device query not permitted")
        return emptyList()
    }
    val paired = bonded.mapNotNull { device ->
        try {
            val major = device.bluetoothClass?.majorDeviceClass
            if (major != android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO) return@mapNotNull null
            val name = device.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val address = normalizeAddress(device.address)
            val isConnected = (address != null && address in connectedAddresses) ||
                (connectedAudio?.kind == AudioDevice.Kind.BLUETOOTH && connectedAudio.name.equals(name, ignoreCase = true))
            val battery = if (isConnected) {
                if (connectedAudio?.name.equals(name, ignoreCase = true) && connectedAudio?.batteryPercent != null) {
                    connectedAudio.batteryPercent
                } else {
                    address?.let { readBattery(context, it) }
                }
            } else {
                null
            }
            tv.tellypad.core.PairedAudioDevice(name = name, connected = isConnected, batteryPercent = battery)
        } catch (e: SecurityException) {
            TellypadLog.failure(e, "audio: couldn't read a paired Bluetooth device")
            null
        }
    }
    return AudioDevice.sortPaired(paired)
}
