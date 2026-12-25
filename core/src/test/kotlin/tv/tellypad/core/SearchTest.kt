package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    private fun find(query: String, vararg names: String) = Search.find(query, names.toList()) { it }

    @Test
    fun `beginnings come before the middle, and the given order breaks ties`() {
        assertEquals(listOf("Paramount+", "Pandora", "Apple Party"), find("pa", "Apple Party", "Paramount+", "Spa Day TV", "Pandora"))
        assertEquals(listOf("BBC iPlayer"), find("player", "BBC iPlayer", "Plex"))
        assertEquals(listOf("BBC Sounds", "My BBC"), find("bbc", "My BBC", "BBC Sounds"))
    }

    @Test
    fun `finds what's said, not only how it's written`() {
        assertEquals(listOf("Disney+"), find("Disney plus", "Disney+"))
        assertEquals(listOf("Pokémon TV"), find("pokemon", "Pokémon TV"))
        assertEquals(listOf("ITVX"), find("itv x", "ITVX"))
        assertEquals(listOf("BBC iPlayer"), find("iplayer bbc", "BBC iPlayer"))
        assertEquals(listOf("We're Here"), find("were here", "We're Here"))
    }

    @Test
    fun `nothing and near misses find nothing`() {
        assertNull(Search.rank("", "Netflix"))
        assertNull(Search.rank(" +", ""))
        assertNull(Search.rank("fl", "Netflix"))
        assertNull(Search.rank("netflix kids", "Netflix"))
    }

    @Test
    fun `headphone settings come first however they're asked for`() {
        fun settings(query: String) = Search.findSettings(query, TvSetting.entries) { it.name }
        assertEquals(TvSetting.BLUETOOTH, settings("headphones").first())
        assertEquals(TvSetting.BLUETOOTH, settings("headphone settings").first())
        assertEquals(TvSetting.PAIR, settings("pair").first())
        assertEquals(TvSetting.CAPTIONS, settings("subtitles").first())
        assertEquals(TvSetting.TV, settings("tv settings").first())
        assertTrue(settings("paddington").isEmpty())
    }

    @Test
    fun `matches CamelCase acronyms and anchored fuzzy subsequences like Type Launcher`() {
        assertEquals(listOf("YouTube"), find("yt", "YouTube", "Netflix"))
        assertEquals(listOf("Apple TV"), find("atv", "Apple TV", "Netflix"))
        assertEquals(listOf("BBC iPlayer"), find("bip", "BBC iPlayer", "Plex"))
        assertEquals(listOf("Netflix"), find("nflx", "Netflix", "Plex"))
        assertEquals(listOf("YouTube"), find("ytb", "YouTube", "Plex"))
        // Precise/anchored matches rank ahead of loose fuzzy matches.
        assertEquals(listOf("YouTube", "Yacht"), find("yt", "Yacht", "YouTube"))
        assertEquals(listOf("Apple TV", "Art Video"), find("atv", "Art Video", "Apple TV"))
        // Unanchored mid-word letters still don't match.
        assertNull(Search.rank("ub", "YouTube"))
        assertNull(Search.rank("lx", "Netflix"))
    }

    /** The best of [onTv], then [online], for [query]. */
    private fun best(query: String, onTv: List<String>, online: List<String> = emptyList()) =
        Search.best(onTv.map { Candidate(it, Search.match(query, it)) } + online.map { Candidate(it, Search.match(query, it), online = true) })

    @Test
    fun `an exact match is best, wherever it is on the page`() {
        assertEquals("Hulk", best("hulk", listOf("Hulu"), listOf("The Incredible Hulk", "Hulk")))
        assertEquals("Prime", best("prime", listOf("Prime Video"), listOf("Prime")))
        assertEquals("Netflix", best("netflix", listOf("Netflix"), listOf("NETFLIX!")))
    }

    @Test
    fun `without an exact match, what fits on the TV is best, then films, then near misses`() {
        assertEquals("Prime Video", best("prime", listOf("Prime Video"), listOf("Prime Suspect")))
        assertEquals("The Incredible Hulk", best("hulk", listOf("Hulu"), listOf("The Incredible Hulk")))
        assertEquals("Hulu", best("hulk", listOf("Hulu")))
        assertEquals(null, best("hulk", emptyList()))
    }

    @Test
    fun `a setting matches exactly by any word for it`() {
        assertEquals(Match.EXACT, Search.matchSetting("headset settings", TvSetting.PAIR, "Pair new headphones"))
        assertEquals(Match.PLAIN, Search.matchSetting("heads", TvSetting.PAIR, "Pair new headphones"))
        assertEquals(null, Search.matchSetting("netflix", TvSetting.PAIR, "Pair new headphones"))
    }

    @Test
    fun `a typo keeps its match with each further letter`() {
        for ((typed, name) in listOf("netfflix" to "Netflix", "disnney" to "Disney+", "spotfiy" to "Spotify", "twitchh" to "Twitch", "pllex" to "Plex")) {
            for (length in 4..typed.length) assertEquals(typed.take(length), listOf(name), find(typed.take(length), name))
        }
    }

    @Test
    fun `tolerates one typo for queries of four or more letters at lowest rank`() {
        // Adjacent transposition, substitution, extra letter, and prefix typo.
        assertEquals(listOf("Netflix"), find("netflxi", "Netflix", "Plex"))
        assertEquals(listOf("Disney+"), find("diseny", "Disney+", "Plex"))
        assertEquals(listOf("Netflix"), find("netfflix", "Netflix", "Plex"))
        assertEquals(listOf("Netflix"), find("netfk", "Netflix", "Plex"))
        assertEquals(listOf("BBC iPlayer"), find("iplayre", "BBC iPlayer", "Plex"))
        // Clean matches outrank typo matches.
        assertEquals(listOf("Netfix Tools", "Netflix"), find("netfix", "Netflix", "Netfix Tools"))
        // Short queries (< 4 chars) and 2-typo queries do not match.
        assertNull(Search.rank("nez", "Netflix"))
        assertNull(Search.rank("plx", "Disney+"))
        assertNull(Search.rank("netfflxii", "Netflix"))
    }

    @Test
    fun `quick TV settings keep menu order, drop missing pages, and collapse shared Display and Sound`() {
        assertEquals(
            listOf(QuickTvSetting.NETWORK, QuickTvSetting.DISPLAY, QuickTvSetting.SOUND, QuickTvSetting.APPS),
            QuickTvSetting.forTv(setOf(TvSetting.APPS, TvSetting.SOUND, TvSetting.DISPLAY, TvSetting.NETWORK, TvSetting.ABOUT)),
        )
        assertEquals(
            listOf(QuickTvSetting.NETWORK, QuickTvSetting.DISPLAY_AND_SOUND, QuickTvSetting.APPS),
            QuickTvSetting.forTv(setOf(TvSetting.NETWORK, TvSetting.DISPLAY, TvSetting.SOUND, TvSetting.APPS), displayAndSoundCombined = true),
        )
        assertEquals(
            listOf(QuickTvSetting.DISPLAY),
            QuickTvSetting.forTv(setOf(TvSetting.DISPLAY), displayAndSoundCombined = true),
        )
        assertEquals(emptyList<QuickTvSetting>(), QuickTvSetting.forTv(setOf(TvSetting.TV)))
    }

    @Test
    fun `hidden apps stay searchable, with non-exact matches ranked after shown apps`() {
        val hiddenPrefix = TvApp("com.example.hidden", "Notes Pro", hasTvIcon = false)
        val shownMiddle = TvApp("com.example.shown", "My Notes", hasTvIcon = true)
        val hiddenExact = TvApp("com.example.exact", "Notes", hasTvIcon = false)
        val shownExact = TvApp("com.example.shown.exact", "Notes", hasTvIcon = true)

        assertEquals(
            listOf(shownMiddle, hiddenPrefix),
            Search.findApps("notes", listOf(hiddenPrefix, shownMiddle), hidden = setOf(hiddenPrefix.packageName)),
        )
        assertEquals(
            listOf(hiddenExact, shownMiddle),
            Search.findApps("notes", listOf(shownMiddle, hiddenExact), hidden = setOf(hiddenExact.packageName)),
        )
        assertEquals(
            listOf(shownExact, hiddenExact),
            Search.findApps("notes", listOf(hiddenExact, shownExact), hidden = setOf(hiddenExact.packageName)),
        )
    }
}
