package tv.tellypad.apps

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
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

/** The headphones, speaker or soundbar connected to the TV, or null for its own speakers. */
fun audioDevice(context: Context, dispatcher: CoroutineDispatcher = Dispatchers.IO): Flow<AudioDevice?> {
    val audio = context.getSystemService(AudioManager::class.java)
    return callbackFlow {
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                trySend(Unit)
            }

            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                trySend(Unit)
            }
        }
        audio.registerAudioDeviceCallback(callback, null)
        trySend(Unit)
        awaitClose { audio.unregisterAudioDeviceCallback(callback) }
    }.conflate().map {
        val devices = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .map { AudioDevice(kindOf(it.type), it.productName?.toString()?.trim().orEmpty()) }
        AudioDevice.toShow(devices, Build.MODEL)
    }.distinctUntilChanged().flowOn(dispatcher)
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
