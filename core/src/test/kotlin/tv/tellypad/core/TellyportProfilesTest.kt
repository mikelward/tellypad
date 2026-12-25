package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TellyportProfilesTest {

    @Test
    fun `normalizes country codes, drops malformed rows, and deduplicates by profile ID`() {
        val parsed = parseTellyportProfiles(
            listOf(
                RawTellyportProfile(" gb ", " London ", " ldn ", " 🏠 "),
                RawTellyportProfile("us", "New York", "ny"),
                RawTellyportProfile("us", "Duplicate NY", "ny"),
                RawTellyportProfile(null, "Missing Country", "x1"),
                RawTellyportProfile("GB", "   ", "x2"),
                RawTellyportProfile("GB", "Missing ID", ""),
            ),
        )
        assertEquals(
            listOf(
                TellyportProfile("GB", "London", "ldn", "🏠"),
                TellyportProfile("US", "New York", "ny", null),
            ),
            parsed,
        )
    }

    @Test
    fun `countryFlag converts two-letter codes and UK to flag emoji`() {
        assertEquals("🇬🇧", countryFlag("gb"))
        assertEquals("🇬🇧", countryFlag("UK"))
        assertEquals("🇺🇸", countryFlag(" us "))
        assertNull(countryFlag(""))
        assertNull(countryFlag("USA"))
        assertNull(countryFlag("1A"))
    }

    @Test
    fun `formatRegionBadge respects style, prefers custom icon over flag, and falls back gracefully`() {
        assertEquals("🏠", formatRegionBadge("🏠", "GB", "London", RegionBadgeStyle.ICON))
        assertEquals("🇬🇧", formatRegionBadge(null, "GB", "London", RegionBadgeStyle.ICON))
        assertEquals("London", formatRegionBadge(null, "INVALID", "London", RegionBadgeStyle.ICON))
        assertEquals("🏠 London", formatRegionBadge("🏠", "GB", "London", RegionBadgeStyle.ICON_AND_NAME))
        assertEquals("🇬🇧 London", formatRegionBadge(null, "GB", "London", RegionBadgeStyle.ICON_AND_NAME))
        assertEquals("London", formatRegionBadge("🏠", "GB", "London", RegionBadgeStyle.NAME))
        assertEquals("🇬🇧", formatRegionBadge(null, "GB", "", RegionBadgeStyle.NAME))
    }

    @Test
    fun `formatRegionBadges joins icons with spaces and names with middle dots`() {
        val regions = listOf(
            AppRegion("GB", "London", "ldn"),
            AppRegion("US", "New York", "ny", icon = "🗽"),
        )
        assertEquals("🇬🇧 🗽", formatRegionBadges(regions, RegionBadgeStyle.ICON))
        assertEquals("🇬🇧 London · 🗽 New York", formatRegionBadges(regions, RegionBadgeStyle.ICON_AND_NAME))
        assertEquals("London · New York", formatRegionBadges(regions, RegionBadgeStyle.NAME))
        assertEquals("🇬🇧 London", formatRegionMenuLabel(null, "GB", "London"))
        assertEquals("🗽 New York", formatRegionMenuLabel("🗽", "US", "New York"))
    }
}
