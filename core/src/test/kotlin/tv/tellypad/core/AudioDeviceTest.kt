package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioDeviceTest {
    @Test
    fun `label and batterySuffix include battery percentage only when in valid range`() {
        assertEquals("WH-1000XM5 · 80%", AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", 80).label())
        assertEquals(" · 80%", AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", 80).batterySuffix())
        assertEquals("WH-1000XM5 · 0%", AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", 0).label())
        assertEquals(" · 0%", AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", 0).batterySuffix())
        assertEquals("WH-1000XM5 · 100%", AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", 100).label())
        assertEquals(" · 100%", AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", 100).batterySuffix())
        assertEquals("WH-1000XM5", AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", null).label())
        assertNull(AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", null).batterySuffix())
        assertEquals("WH-1000XM5", AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", -1).label())
        assertNull(AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", -1).batterySuffix())
        assertEquals("WH-1000XM5", AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", 101).label())
        assertNull(AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", 101).batterySuffix())
    }

    @Test
    fun `nameWithoutProfilePrefix strips matching possessive prefix and leaves others alone`() {
        fun strip(deviceName: String, profileName: String?): String? =
            AudioDevice(AudioDevice.Kind.BLUETOOTH, deviceName).nameWithoutProfilePrefix(profileName)

        assertEquals("AirPods Pro", strip("Alex's AirPods Pro", "Alex"))
        assertEquals("AirPods Pro", strip("Alex\u2019s AirPods Pro", "Alex"))
        assertEquals("WH-1000XM5", strip("alex's WH-1000XM5", "Alex"))
        assertEquals("WH-1000XM5", strip("ALEX'S  WH-1000XM5", "Alex"))
        assertEquals("AirPods", strip("James' AirPods", "James"))
        assertEquals("AirPods", strip("James\u2019 AirPods", "James"))
        assertEquals("AirPods", strip("James's AirPods", "James"))
        assertEquals("Buds", strip("  Alex's Buds ", " Alex "))

        assertNull(strip("Sam's AirPods Pro", "Alex"))
        assertNull(strip("Alexa's AirPods Pro", "Alex"))
        assertNull(strip("Alex AirPods Pro", "Alex"))
        assertNull(strip("Alex' AirPods Pro", "Alex"))
        assertNull(strip("Alex'sAirPods", "Alex"))
        assertNull(strip("Alex's", "Alex"))
        assertNull(strip("Alex's   ", "Alex"))
        assertNull(strip("Alex's AirPods Pro", null))
        assertNull(strip("Alex's AirPods Pro", "   "))
    }
}
