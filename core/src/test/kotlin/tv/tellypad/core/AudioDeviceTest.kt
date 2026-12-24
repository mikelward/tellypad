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
}
