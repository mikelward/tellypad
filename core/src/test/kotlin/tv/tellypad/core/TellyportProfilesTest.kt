package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Test

class TellyportProfilesTest {

    @Test
    fun `normalizes country codes, drops malformed rows, and deduplicates by profile ID`() {
        val parsed = parseTellyportProfiles(
            listOf(
                RawTellyportProfile(" gb ", " London ", " ldn "),
                RawTellyportProfile("us", "New York", "ny"),
                RawTellyportProfile("us", "Duplicate NY", "ny"),
                RawTellyportProfile(null, "Missing Country", "x1"),
                RawTellyportProfile("GB", "   ", "x2"),
                RawTellyportProfile("GB", "Missing ID", ""),
            ),
        )
        assertEquals(
            listOf(
                TellyportProfile("GB", "London", "ldn"),
                TellyportProfile("US", "New York", "ny"),
            ),
            parsed,
        )
    }
}
