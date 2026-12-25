package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioDeviceTest {
    @Test
    fun `label appends battery percentage only when in valid range`() {
        assertEquals("WH-1000XM5 · 80%", AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", 80).label())
        assertEquals("WH-1000XM5 · 0%", AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", 0).label())
        assertEquals("WH-1000XM5 · 100%", AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", 100).label())
        assertEquals("WH-1000XM5", AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", null).label())
        assertEquals("WH-1000XM5", AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", -1).label())
        assertEquals("WH-1000XM5", AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", 101).label())
    }

    @Test
    fun `sortPaired deduplicates by name and puts connected devices first`() {
        val sorted = AudioDevice.sortPaired(
            listOf(
                PairedAudioDevice("AirPods Pro", connected = false),
                PairedAudioDevice("WH-1000XM5", connected = false),
                PairedAudioDevice("WH-1000XM5", connected = true, batteryPercent = 85),
                PairedAudioDevice("  ", connected = false),
                PairedAudioDevice("Bose QC45", connected = false),
            ),
        )
        assertEquals(
            listOf(
                PairedAudioDevice("WH-1000XM5", connected = true, batteryPercent = 85),
                PairedAudioDevice("AirPods Pro", connected = false),
                PairedAudioDevice("Bose QC45", connected = false),
            ),
            sorted,
        )
        assertEquals("WH-1000XM5 · Connected · 85%", sorted[0].label("Connected"))
        assertEquals("AirPods Pro", sorted[1].label("Connected"))
        assertEquals("WH-1000XM5 · Connected", PairedAudioDevice("WH-1000XM5", connected = true).label("Connected"))
    }
}
