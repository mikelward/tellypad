package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AppDisambiguationTest {

    @Test
    fun `two Paramount+ apps are disambiguated as US and International`() {
        val apps = listOf(
            TvApp("com.cbs.ott", "Paramount+"),
            TvApp("com.cbs.ca", "Paramount+"),
            TvApp("com.netflix.ninja", "Netflix"),
        )
        assertEquals(
            listOf(
                TvApp("com.cbs.ott", "Paramount+ (US)"),
                TvApp("com.cbs.ca", "Paramount+ (International)"),
                TvApp("com.netflix.ninja", "Netflix"),
            ),
            disambiguateApps(apps),
        )
    }

    @Test
    fun `a single Paramount+ app keeps its plain name`() {
        val apps = listOf(
            TvApp("com.cbs.ca", "Paramount+"),
            TvApp("com.netflix.ninja", "Netflix"),
        )
        assertEquals(apps, disambiguateApps(apps))
    }

    @Test
    fun `same-brand apps with country codes in package names get country tags`() {
        val apps = listOf(
            TvApp("com.example.stream.uk", "Stream"),
            TvApp("com.example.stream.us", "Stream"),
        )
        assertEquals(
            listOf(
                TvApp("com.example.stream.uk", "Stream (UK)"),
                TvApp("com.example.stream.us", "Stream (US)"),
            ),
            disambiguateApps(apps),
        )
    }

    @Test
    fun `same-brand app with intl marker gets INTL tag`() {
        val apps = listOf(
            TvApp("com.chase.sig.android", "Chase"),
            TvApp("com.chase.intl", "Chase"),
        )
        assertEquals(
            listOf(
                TvApp("com.chase.sig.android", "Chase"),
                TvApp("com.chase.intl", "Chase (INTL)"),
            ),
            disambiguateApps(apps),
        )
    }

    @Test
    fun `does not double-append a tag the label already carries`() {
        val apps = listOf(
            TvApp("com.example.app.uk", "Example UK"),
            TvApp("com.example.app.us", "Example"),
        )
        assertEquals(
            listOf(
                TvApp("com.example.app.uk", "Example UK"),
                TvApp("com.example.app.us", "Example (US)"),
            ),
            disambiguateApps(apps),
        )
    }

    @Test
    fun `indistinguishable apps with no country code fall back to package name`() {
        val apps = listOf(
            TvApp("com.alpha.player", "Player"),
            TvApp("com.beta.player", "Player"),
        )
        assertEquals(
            listOf(
                TvApp("com.alpha.player", "Player (com.alpha.player)"),
                TvApp("com.beta.player", "Player (com.beta.player)"),
            ),
            disambiguateApps(apps),
        )
    }
}
