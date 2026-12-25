package tv.tellypad.apps

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowLooper
import tv.tellypad.TellypadApp
import tv.tellypad.core.AudioDevice

@RunWith(RobolectricTestRunner::class)
class AudioOutputsTest {
    @Test
    fun `drops cached battery when headphones disconnect and re-reads on reconnect`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TellypadApp>()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val audio = shadowOf(app.getSystemService(AudioManager::class.java))
        val address = "AA:BB:CC:DD:EE:FF"
        val btInfo = AudioDeviceInfoBuilder.newBuilder()
            .setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            .build()
        val headphones = RawAudioOutput(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", address)

        var currentOutputs = listOf(headphones)
        var initialReads = 0
        var nextInitial: Int? = 80
        val seen = mutableListOf<AudioDevice?>()
        audio.setOutputDevices(listOf(btInfo))

        val collector = launch(Dispatchers.Unconfined) {
            audioDevice(
                context = app,
                dispatcher = Dispatchers.Unconfined,
                readInitialBattery = { _, _ ->
                    initialReads++
                    nextInitial
                },
                readOutputs = { currentOutputs },
            ).take(4).toList(seen)
        }

        // Initial connect reads 80%.
        assertEquals(AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", 80), seen.last())
        assertEquals(1, initialReads)

        // Broadcast updates battery to 65%.
        val adapter = app.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
        val device = adapter.getRemoteDevice(address)
        app.sendBroadcast(
            Intent(ACTION_BATTERY_LEVEL_CHANGED)
                .putExtra(BluetoothDevice.EXTRA_DEVICE, device)
                .putExtra(EXTRA_BATTERY_LEVEL, 65),
        )
        ShadowLooper.idleMainLooper()
        assertEquals(AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", 65), seen.last())

        // Disconnect headphones -> no external audio device, cached 65% is dropped.
        currentOutputs = emptyList()
        audio.removeOutputDevice(btInfo, true)
        ShadowLooper.idleMainLooper()
        assertEquals(null, seen.last())

        // Reconnect headphones with unknown initial battery -> must re-read and NOT reuse stale 65%.
        nextInitial = null
        currentOutputs = listOf(headphones)
        audio.addOutputDevice(btInfo, true)
        ShadowLooper.idleMainLooper()
        collector.join()
        assertEquals(2, initialReads)
        assertEquals(AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", null), seen.last())
    }

    @Test
    fun `re-reads battery when collection restarts after stopping`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TellypadApp>()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val address = "AA:BB:CC:DD:EE:FF"
        val headphones = RawAudioOutput(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", address)
        var nextInitial: Int? = 85
        val flow = audioDevice(
            context = app,
            dispatcher = Dispatchers.Unconfined,
            readInitialBattery = { _, _ -> nextInitial },
            readOutputs = { listOf(headphones) },
        )

        val first = flow.take(1).toList().single()
        assertEquals(85, first?.batteryPercent)

        // While Home was in the background, battery dropped to 40%.
        nextInitial = 40
        val second = flow.take(1).toList().single()
        assertEquals(40, second?.batteryPercent)
    }

    @Test
    fun `readPairedAudioDevices requires permission, skips non-audio devices, and matches connected device by address`() {
        val app = ApplicationProvider.getApplicationContext<TellypadApp>()
        fun btClass(deviceClass: Int): android.bluetooth.BluetoothClass {
            val parcel = android.os.Parcel.obtain()
            try {
                parcel.writeInt(deviceClass)
                parcel.setDataPosition(0)
                return android.bluetooth.BluetoothClass.CREATOR.createFromParcel(parcel)
            } finally {
                parcel.recycle()
            }
        }
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        val headphones = adapter.getRemoteDevice("AA:BB:CC:DD:EE:01")
        shadowOf(headphones).apply {
            setName("WH-1000XM5")
            setBluetoothClass(btClass(android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES))
        }
        val buds = adapter.getRemoteDevice("AA:BB:CC:DD:EE:02")
        shadowOf(buds).apply {
            setName("AirPods Pro")
            setBluetoothClass(btClass(android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES))
        }
        val remote = adapter.getRemoteDevice("AA:BB:CC:DD:EE:03")
        shadowOf(remote).apply {
            setName("Google TV Remote")
            setBluetoothClass(btClass(android.bluetooth.BluetoothClass.Device.PERIPHERAL_NON_KEYBOARD_NON_POINTING))
        }
        shadowOf(adapter).setBondedDevices(setOf(headphones, buds, remote))

        val outputs = listOf(RawAudioOutput(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", "aa:bb:cc:dd:ee:01"))
        // Without BLUETOOTH_CONNECT, nothing is read.
        assertEquals(
            emptyList<tv.tellypad.core.PairedAudioDevice>(),
            readPairedAudioDevices(app, readOutputs = { outputs }, readBattery = { _, _ -> 85 }),
        )

        // With permission, only AUDIO_VIDEO devices are returned, with connected + battery matched by address.
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val paired = readPairedAudioDevices(app, readOutputs = { outputs }, readBattery = { _, addr -> if (addr == "AA:BB:CC:DD:EE:01") 85 else null })
        assertEquals(
            listOf(
                tv.tellypad.core.PairedAudioDevice("WH-1000XM5", connected = true, batteryPercent = 85),
                tv.tellypad.core.PairedAudioDevice("AirPods Pro", connected = false, batteryPercent = null),
            ),
            paired,
        )
    }
}
