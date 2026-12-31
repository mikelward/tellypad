package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.tellypad.core.PairedBluetoothAudio.ConnectionState

class BluetoothAudioTest {
    @Test
    fun `classifies audio devices by major class, audio UUID, or active connection and excludes remotes`() {
        assertTrue(BluetoothAudio.isAudioDevice(BluetoothAudio.MAJOR_AUDIO_VIDEO, emptyList(), isConnectedAudio = false))
        assertTrue(
            BluetoothAudio.isAudioDevice(
                majorClass = 0x1F00,
                serviceUuids = listOf("0000110B-0000-1000-8000-00805F9B34FB"),
                isConnectedAudio = false,
            ),
        )
        assertTrue(BluetoothAudio.isAudioDevice(majorClass = 0x0500, serviceUuids = emptyList(), isConnectedAudio = true))

        // TV remote / peripheral without audio UUIDs is excluded.
        assertFalse(
            BluetoothAudio.isAudioDevice(
                majorClass = 0x0500,
                serviceUuids = listOf("00001124-0000-1000-8000-00805f9b34fb"),
                isConnectedAudio = false,
            ),
        )
    }

    @Test
    fun `arranges connected devices first, then transitioning, then disconnected alphabetically`() {
        val devices = listOf(
            PairedBluetoothAudio("11:11:11:11:11:11", "Pixel Buds Pro", ConnectionState.DISCONNECTED),
            PairedBluetoothAudio("22:22:22:22:22:22", "WH-1000XM5", ConnectionState.CONNECTED, batteryPercent = 80),
            PairedBluetoothAudio("33:33:33:33:33:33", "AirPods Pro", ConnectionState.DISCONNECTED),
            PairedBluetoothAudio("44:44:44:44:44:44", "Bose QC", ConnectionState.CONNECTING),
            PairedBluetoothAudio("00:00:00:00:00:00", "Bogus", ConnectionState.CONNECTED),
            PairedBluetoothAudio("55:55:55:55:55:55", "   ", ConnectionState.CONNECTED),
        )

        val arranged = BluetoothAudio.arrange(devices)
        assertEquals(
            listOf("WH-1000XM5", "Bose QC", "AirPods Pro", "Pixel Buds Pro"),
            arranged.map { it.name },
        )
        assertEquals(80, arranged.first().batteryPercent)
    }

    @Test
    fun `deduplicates normalized addresses and strips out-of-range battery values`() {
        val devices = listOf(
            PairedBluetoothAudio("aa:bb:cc:dd:ee:ff", "WH-1000XM5", ConnectionState.DISCONNECTED, batteryPercent = -1),
            PairedBluetoothAudio("AA:BB:CC:DD:EE:FF", "WH-1000XM5", ConnectionState.CONNECTED, batteryPercent = 72),
            PairedBluetoothAudio("11:22:33:44:55:66", "Pixel Buds", ConnectionState.CONNECTED, batteryPercent = 120),
        )

        val arranged = BluetoothAudio.arrange(devices)
        assertEquals(2, arranged.size)
        assertEquals(
            PairedBluetoothAudio("AA:BB:CC:DD:EE:FF", "WH-1000XM5", ConnectionState.CONNECTED, batteryPercent = 72),
            arranged[1],
        )
        assertEquals(
            PairedBluetoothAudio("11:22:33:44:55:66", "Pixel Buds", ConnectionState.CONNECTED, batteryPercent = null),
            arranged[0],
        )
    }

    @Test
    fun `preserves existing row order while updating state in place and appending newly paired devices`() {
        val initial = listOf("AA:AA:AA:AA:AA:AA", "BB:BB:BB:BB:BB:BB")
        val updated = listOf(
            PairedBluetoothAudio("AA:AA:AA:AA:AA:AA", "WH-1000XM5", ConnectionState.DISCONNECTED),
            PairedBluetoothAudio("BB:BB:BB:BB:BB:BB", "Pixel Buds Pro", ConnectionState.CONNECTED, batteryPercent = 90),
            PairedBluetoothAudio("CC:CC:CC:CC:CC:CC", "AirPods", ConnectionState.CONNECTED),
        )

        val preserved = BluetoothAudio.preserveOrder(initial, updated)
        assertEquals(
            listOf("WH-1000XM5", "Pixel Buds Pro", "AirPods"),
            preserved.map { it.name },
        )
        assertEquals(ConnectionState.CONNECTED, preserved[1].state)
        assertEquals(90, preserved[1].batteryPercent)
    }
}
