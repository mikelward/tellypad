package tv.tellypad.apps

import android.Manifest
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.os.Parcel
import android.os.ParcelUuid
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import tv.tellypad.TellypadApp
import tv.tellypad.core.PairedBluetoothAudio
import tv.tellypad.core.PairedBluetoothAudio.ConnectionState
import tv.tellypad.core.TellypadLog
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class BluetoothAudioControllerTest {
    private val app = ApplicationProvider.getApplicationContext<TellypadApp>()

    private fun bluetoothClass(deviceClass: Int): BluetoothClass {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeInt(deviceClass)
            parcel.setDataPosition(0)
            BluetoothClass.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }

    @Test
    fun `lists bonded audio devices with state and battery, excludes remotes, and logs no names or addresses`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        shadowOf(adapter).setEnabled(true)

        val headphones = adapter.getRemoteDevice("AA:BB:CC:DD:EE:01").apply {
            shadowOf(this).setName("WH-1000XM5")
            shadowOf(this).setBluetoothClass(bluetoothClass(BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES))
        }
        val earbuds = adapter.getRemoteDevice("AA:BB:CC:DD:EE:02").apply {
            shadowOf(this).setName("Pixel Buds Pro")
            shadowOf(this).setUuids(arrayOf(ParcelUuid(UUID.fromString("0000110b-0000-1000-8000-00805f9b34fb"))))
        }
        val remote = adapter.getRemoteDevice("AA:BB:CC:DD:EE:03").apply {
            shadowOf(this).setName("Google TV Remote")
            shadowOf(this).setBluetoothClass(bluetoothClass(BluetoothClass.Device.PERIPHERAL_NON_KEYBOARD_NON_POINTING))
            shadowOf(this).setUuids(arrayOf(ParcelUuid(UUID.fromString("00001124-0000-1000-8000-00805f9b34fb"))))
        }
        shadowOf(adapter).setBondedDevices(setOf(earbuds, remote, headphones))

        val proxy = FakeA2dpProxy(
            states = mapOf(
                headphones.address to BluetoothProfile.STATE_CONNECTED,
                earbuds.address to BluetoothProfile.STATE_DISCONNECTED,
            ),
        )
        var released = 0

        val controller = AndroidBluetoothAudioController(
            context = app,
            io = Dispatchers.Unconfined,
            readBattery = { device -> if (device.address == headphones.address) 85 else null },
            acquireA2dpProxy = { proxy },
            releaseA2dpProxy = { _, _ -> released++ },
            readActiveAudioAddresses = { emptySet() },
        )

        val devices = controller.pairedDevices()
        assertEquals(
            listOf(
                PairedBluetoothAudio("AA:BB:CC:DD:EE:01", "WH-1000XM5", ConnectionState.CONNECTED, batteryPercent = 85),
                PairedBluetoothAudio("AA:BB:CC:DD:EE:02", "Pixel Buds Pro", ConnectionState.DISCONNECTED, batteryPercent = null),
            ),
            devices,
        )
        assertEquals(1, released)

        // Privacy invariant: debug log never carries device names or Bluetooth addresses.
        val recentLogs = TellypadLog.snapshot().takeLast(5)
        assertTrue(recentLogs.any { "2 paired audio devices" in it })
        val combined = recentLogs.joinToString("\n")
        assertFalse(combined.contains("WH-1000XM5"))
        assertFalse(combined.contains("Pixel Buds"))
        assertFalse(combined.contains("Google TV Remote"))
        assertFalse(combined.contains("AA:BB:CC:DD:EE"))
    }

    @Test
    fun `toggles A2DP connect and disconnect and handles failures without leaking addresses`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        shadowOf(adapter).setEnabled(true)

        val calls = mutableListOf<Pair<String, String>>()
        val proxy = FakeA2dpProxy()
        var released = 0

        val controller = AndroidBluetoothAudioController(
            context = app,
            io = Dispatchers.Unconfined,
            invokeA2dp = { _, method, device ->
                calls += method to device.address
                method == "connect"
            },
            acquireA2dpProxy = { proxy },
            releaseA2dpProxy = { _, _ -> released++ },
        )

        assertTrue(controller.setConnected("AA:BB:CC:DD:EE:01", connect = true))
        assertFalse(controller.setConnected("AA:BB:CC:DD:EE:01", connect = false))
        assertEquals(listOf("connect" to "AA:BB:CC:DD:EE:01", "disconnect" to "AA:BB:CC:DD:EE:01"), calls)
        assertEquals(2, released)

        // Reflection error is caught and returns false without throwing.
        val throwingController = AndroidBluetoothAudioController(
            context = app,
            io = Dispatchers.Unconfined,
            invokeA2dp = { _, _, _ -> throw NoSuchMethodException("connect") },
            acquireA2dpProxy = { proxy },
            releaseA2dpProxy = { _, _ -> released++ },
        )
        assertFalse(throwingController.setConnected("AA:BB:CC:DD:EE:01", connect = true))
        assertEquals(3, released)

        val combined = TellypadLog.snapshot().takeLast(10).joinToString("\n")
        assertTrue(combined.contains("bluetooth: connect accepted"))
        assertTrue(combined.contains("bluetooth: disconnect refused"))
        assertFalse(combined.contains("AA:BB:CC:DD:EE:01"))
    }

    @Test
    fun `returns empty and refuses toggle when BLUETOOTH_CONNECT permission is missing`() = runBlocking {
        val controller = AndroidBluetoothAudioController(
            context = app,
            io = Dispatchers.Unconfined,
        )
        assertFalse(controller.hasPermission())
        assertEquals(emptyList<PairedBluetoothAudio>(), controller.pairedDevices())
        assertFalse(controller.setConnected("AA:BB:CC:DD:EE:01", connect = true))
    }

    @Test
    fun `bindA2dpProxy closes proxy when cancelled after onServiceConnected resumes`() = runBlocking {
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        val proxy = FakeA2dpProxy()
        var closed = 0
        var capturedListener: BluetoothProfile.ServiceListener? = null
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher()

        val job = launch(dispatcher) {
            bindA2dpProxy(
                context = app,
                adapter = adapter,
                requestProxy = { listener ->
                    capturedListener = listener
                    true
                },
                closeProxy = { _, p ->
                    if (p === proxy) closed++
                },
            )
        }
        // Run until suspendCancellableCoroutine registers the listener.
        dispatcher.scheduler.runCurrent()
        // Service connects and resumes the continuation, but dispatcher hasn't run the resumed block yet.
        capturedListener!!.onServiceConnected(BluetoothProfile.A2DP, proxy)
        // Cancel before the coroutine resumes: prompt cancellation must still close the proxy once.
        job.cancel()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, closed)
    }

    @Test
    fun `changes registers and unregisters receivers on the io dispatcher`() = runBlocking {
        val ioDispatcher = kotlinx.coroutines.test.StandardTestDispatcher()
        val controller = AndroidBluetoothAudioController(
            context = app,
            io = ioDispatcher,
        )
        val collector = launch(Dispatchers.Unconfined) {
            controller.changes().collect {}
        }
        // Not registered yet until ioDispatcher runs.
        assertFalse(
            shadowOf(app).registeredReceivers.any {
                it.intentFilter.hasAction(android.bluetooth.BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            },
        )
        ioDispatcher.scheduler.runCurrent()
        assertTrue(
            shadowOf(app).registeredReceivers.any {
                it.intentFilter.hasAction(android.bluetooth.BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            },
        )
        collector.cancel()
        ioDispatcher.scheduler.runCurrent()
        assertFalse(
            shadowOf(app).registeredReceivers.any {
                it.intentFilter.hasAction(android.bluetooth.BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            },
        )
    }

    private class FakeA2dpProxy(
        private val states: Map<String, Int> = emptyMap(),
    ) : BluetoothProfile {
        override fun getConnectedDevices(): List<BluetoothDevice> = emptyList()
        override fun getDevicesMatchingConnectionStates(states: IntArray): List<BluetoothDevice> = emptyList()
        override fun getConnectionState(device: BluetoothDevice): Int =
            states[device.address] ?: BluetoothProfile.STATE_DISCONNECTED
    }
}
