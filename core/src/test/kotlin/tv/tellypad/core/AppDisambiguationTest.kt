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
                TvApp("com.cbs.ott", "Paramount+ (US)", "Paramount+"),
                TvApp("com.cbs.ca", "Paramount+ (International)", "Paramount+"),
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
                TvApp("com.example.stream.uk", "Stream (UK)", "Stream"),
                TvApp("com.example.stream.us", "Stream (US)", "Stream"),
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
                TvApp("com.chase.intl", "Chase (INTL)", "Chase"),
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
                TvApp("com.example.app.us", "Example (US)", "Example"),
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
                TvApp("com.alpha.player", "Player (com.alpha.player)", "Player"),
                TvApp("com.beta.player", "Player (com.beta.player)", "Player"),
            ),
            disambiguateApps(apps),
        )
    }

    @Test
    fun `an app is still found by exactly its own name`() {
        val apps = disambiguateApps(listOf(TvApp("com.cbs.ott", "Paramount+"), TvApp("com.cbs.ca", "Paramount+")))
        assertEquals(listOf(Match.EXACT, Match.EXACT), apps.map { Search.matchApp("paramount+", it) })
        assertEquals("com.cbs.ca", Search.findApps("paramount international", apps).single().packageName)
        assertEquals(Match.EXACT, Search.matchApp("paramount plus us", apps.first()))
    }

    @Test
    fun `the phone version of a TV app says so, and the TV one keeps its name`() {
        assertEquals(
            listOf("Netflix", "Netflix (phone)", "Paramount+ (US)", "Paramount+ (US, phone)", "Paramount+ (International)"),
            disambiguateApps(
                listOf(
                    TvApp("com.netflix.ninja", "Netflix"),
                    TvApp("com.netflix.mediaclient", "Netflix"),
                    TvApp("com.cbs.ott", "Paramount+"),
                    TvApp("com.cbs.app", "Paramount+"),
                    TvApp("com.cbs.ca", "Paramount+"),
                ),
                phoneApps = setOf("com.netflix.mediaclient", "com.cbs.app"),
            ).map { it.label },
        )
    }

    @Test
    fun `two phone apps with one name still need their package names`() {
        assertEquals(
            listOf("Player", "Player (com.beta.player)", "Player (com.gamma.player)"),
            disambiguateApps(
                listOf(TvApp("com.alpha.player", "Player"), TvApp("com.beta.player", "Player"), TvApp("com.gamma.player", "Player")),
                phoneApps = setOf("com.beta.player", "com.gamma.player"),
            ).map { it.label },
        )
    }
}
