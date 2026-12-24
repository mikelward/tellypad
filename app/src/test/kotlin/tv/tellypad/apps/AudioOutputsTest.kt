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
}
