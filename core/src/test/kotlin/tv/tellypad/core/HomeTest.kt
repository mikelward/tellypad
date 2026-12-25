package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeTest {
    private val netflix = TvApp("com.netflix.ninja", "Netflix")
    private val youtube = TvApp("com.google.android.youtube.tv", "YouTube")
    private val vlc = TvApp("vlc", "VLC")
    private val plexamp = TvApp("amp", "amp")
    private val zed = TvApp("zed", "Zed")
    private val day = 24L * 60 * 60 * 1000

    @Test
    fun `a new dock holds the streaming apps that are installed`() {
        val home = Home.arrange(listOf(vlc, netflix, youtube), null, emptyMap(), 0)
        assertEquals(listOf(youtube, netflix), home.dock)
        assertEquals(listOf(vlc), home.others)
    }

    @Test
    fun `Live TV is first in a new dock and takes one of its places`() {
        val live = TvApp(Home.LIVE_TV, "Live TV")
        val services = Services.all.take(8).map { TvApp(it.packages.first(), it.name) }
        val home = Home.arrange(services + live, null, emptyMap(), 0)
        assertEquals(listOf(live) + services.take(6), home.dock)
        assertEquals(services.drop(6).toSet(), home.others.toSet())
    }

    @Test
    fun `Live TV leaves a dock the user has changed alone`() {
        val live = TvApp(Home.LIVE_TV, "Live TV")
        val home = Home.arrange(listOf(live, netflix), listOf("com.netflix.ninja"), emptyMap(), 0)
        assertEquals(listOf(netflix), home.dock)
        assertEquals(listOf(live), home.others)
    }

    @Test
    fun `apps are most used first, then by name`() {
        val usage = mapOf("zed" to Usage(0.0, 0).opened(0))
        val home = Home.arrange(listOf(vlc, plexamp, zed), emptyList(), usage, 0)
        assertEquals(listOf(zed, plexamp, vlc), home.others)
    }

    @Test
    fun `sorted by name, use doesn't matter`() {
        val usage = mapOf("zed" to Usage(0.0, 0).opened(0))
        val home = Home.arrange(listOf(zed, vlc, plexamp), emptyList(), usage, 0, AppSort.NAME)
        assertEquals(listOf(plexamp, vlc, zed), home.others)
    }

    @Test
    fun `recent use outweighs more use long ago`() {
        var old = Usage(0.0, 0)
        repeat(4) { old = old.opened(0) }
        val recent = Usage(0.0, 0).opened(60 * day)
        val home = Home.arrange(listOf(vlc, zed), emptyList(), mapOf("vlc" to old, "zed" to recent), 60 * day)
        assertEquals(listOf(zed, vlc), home.others)
    }

    @Test
    fun `a clock set back doesn't inflate a score`() {
        assertEquals(1.0, Usage(1.0, 1000).scoreAt(0), 0.0)
    }

    @Test
    fun `the saved dock keeps its order and skips an app that's gone`() {
        val home = Home.arrange(listOf(youtube, netflix, vlc), listOf("vlc", "gone", "com.netflix.ninja"), emptyMap(), 0)
        assertEquals(listOf(vlc, netflix), home.dock)
        assertEquals(listOf(youtube), home.others)
    }

    @Test
    fun `a full dock takes no more, but a missing app doesn't use up a place`() {
        val seven = (1..7).map { "app$it" }
        assertNull(Home.addToDock(seven, seven.toSet(), "vlc"))
        assertEquals(seven + "vlc", Home.addToDock(seven, seven.drop(1).toSet(), "vlc"))
        assertEquals(seven, Home.addToDock(seven, seven.toSet(), "app1"))
    }

    @Test
    fun `an app coming back to a dock filled since doesn't overfill it`() {
        val eight = (1..8).map { TvApp("app$it", "App $it") }
        val home = Home.arrange(eight, eight.map { it.packageName }, emptyMap(), 0)
        assertEquals(eight.take(7), home.dock)
        assertEquals(eight.drop(7), home.others)
    }

    @Test
    fun `moving in the dock passes the neighbor the user sees`() {
        val dock = listOf("a", "gone", "b", "c")
        val shown = setOf("a", "b", "c")
        assertEquals(listOf("b", "gone", "a", "c"), Home.moveInDock(dock, shown, "a", 1))
        assertEquals(listOf("a", "gone", "c", "b"), Home.moveInDock(dock, shown, "c", -1))
        assertEquals(dock, Home.moveInDock(dock, shown, "a", -1))
        assertEquals(dock, Home.moveInDock(dock, shown, "elsewhere", 1))
    }

    @Test
    fun `no app belongs to two services`() {
        val packages = Services.all.flatMap { it.packages }
        assertEquals(packages.distinct(), packages)
        assertEquals("Hulu", Services.forPackage("com.hulu.livingroomplus")?.name)
    }

    @Test
    fun `TMDB's names find the service, whatever the plan`() {
        assertEquals(listOf("netflix"), Services.forProvider("Netflix Standard with Ads", "GB").map { it.id })
        assertEquals(listOf("prime"), Services.forProvider("Amazon Prime Video with Ads", "GB").map { it.id })
        assertEquals(listOf("prime"), Services.forProvider("Amazon Prime Video Free with Ads", "GB").map { it.id })
        assertEquals(listOf("discovery"), Services.forProvider("Discovery +", "US").map { it.id })
        assertTrue(Services.forProvider("Paramount+ Amazon Channel", "US").isEmpty())
    }

    @Test
    fun `headphones are named before a soundbar, and the TV's own speakers never`() {
        val headphones = AudioDevice(AudioDevice.Kind.BLUETOOTH, "Example Headphones")
        val soundbar = AudioDevice(AudioDevice.Kind.SOUNDBAR, "Example Soundbar")
        val speakers = AudioDevice(AudioDevice.Kind.BUILT_IN, "Example TV")
        assertEquals(headphones, AudioDevice.toShow(listOf(speakers, soundbar, headphones), "Example TV"))
        assertEquals(soundbar, AudioDevice.toShow(listOf(speakers, soundbar), "Example TV"))
        assertNull(AudioDevice.toShow(listOf(speakers, soundbar.copy(name = "example tv")), "Example TV"))
        assertNull(AudioDevice.toShow(listOf(headphones.copy(name = " ")), "Example TV"))
    }

    @Test
    fun `apps without a TV icon stay hidden by default unless media, streaming, or VPN-mapped`() {
        val phoneUtility = TvApp("com.example.notes", "Notes", hasTvIcon = false)
        val phoneCalculator = TvApp("com.example.calc", "Calculator", hasTvIcon = false)
        val mediaCategory = TvApp("com.example.player", "Video Player", hasTvIcon = false, isMediaApp = true)
        val vpnMapped = TvApp("com.example.regional", "Regional App", hasTvIcon = false)
        val knownMedia = listOf(
            "com.google.android.youtube",
            "com.google.android.youtube.tv",
            "com.google.android.youtube.tvunplugged",
            "com.google.android.apps.youtube.unplugged",
            "com.google.android.apps.youtube.music",
            "com.netflix.ninja",
            "com.netflix.mediaclient",
            "com.justwatch.justwatch",
            "com.bskyb.sportnews",
            "com.ted.android",
            "com.ted.android.tv",
            "uk.co.uktv.dave",
            "uk.co.freeview.uktv",
            "com.sling",
            "com.sling.airtvmini",
            "com.cbs.ott",
            "com.cbs.app",
            "com.cbs.ca",
            "com.bskyb.nowtv.beta",
            "com.nowtv.ie",
            "au.com.ninenow.ctv",
            "au.com.mi9.jumpin.app",
            "au.net.abc.iview",
            "com.beinsports.andcontent",
            "ptv.bein.ui",
            "com.beinsports.connect.apac",
            "com.beinsports.connect.tv.apac",
            "com.dazn",
            "com.amazon.imdb.tv.mobile.app",
            "com.amazon.imdb.tv.android.app",
            "uk.co.freeview.android",
            "uk.co.freeview.explore",
            "au.com.freeview.fv",
            "com.google.android.videos",
            "com.nousguide.android.orftvthek",
        ).map { TvApp(it, it, hasTvIcon = false) }

        val home = Home.arrange(
            apps = listOf(phoneUtility, phoneCalculator, mediaCategory, vpnMapped) + knownMedia,
            savedDock = emptyList(),
            usage = emptyMap(),
            now = 0,
            vpnMappedPackages = setOf(vpnMapped.packageName),
        )
        assertEquals(listOf(phoneCalculator, phoneUtility), home.hidden)
        assertTrue(mediaCategory in home.others)
        assertTrue(vpnMapped in home.others)
        knownMedia.forEach { assertTrue("${it.packageName} should show by default", it in home.others) }
    }

    @Test
    fun `user overrides show hidden apps, hide default apps, and never hide Live TV`() {
        val live = TvApp(Home.LIVE_TV, "Live TV")
        val notes = TvApp("com.example.notes", "Notes", hasTvIcon = false)
        val home = Home.arrange(
            apps = listOf(live, netflix, vlc, notes),
            savedDock = listOf(Home.LIVE_TV, netflix.packageName),
            usage = emptyMap(),
            now = 0,
            shownApps = setOf(notes.packageName),
            hiddenApps = setOf(Home.LIVE_TV, netflix.packageName, vlc.packageName),
        )
        assertEquals(listOf(live), home.dock)
        assertEquals(listOf(notes), home.others)
        assertEquals(listOf(netflix, vlc), home.hidden)
    }

    @Test
    fun `media and music names show by default, while remotes and Netflix games stay hidden`() {
        val radio = TvApp("com.example.radio", "BBC Radio", hasTvIcon = false)
        val movies = TvApp("com.example.indie", "Indie Movies", hasTvIcon = false)
        val localTv = TvApp("com.example.local", "Local TV", hasTvIcon = false)
        val podcasts = TvApp("com.example.pods", "My Podcasts", hasTvIcon = false)
        val tvRemote = TvApp("com.example.remote", "Smart TV Remote", hasTvIcon = false)
        val netflixGame = TvApp("com.netflix.NGP.Game", "Netflix Game", hasTvIcon = false)

        val home = Home.arrange(
            apps = listOf(radio, movies, localTv, podcasts, tvRemote, netflixGame),
            savedDock = emptyList(),
            usage = emptyMap(),
            now = 0,
        )
        assertEquals(setOf(radio, movies, localTv, podcasts), home.others.toSet())
        assertEquals(listOf(netflixGame, tvRemote), home.hidden)
    }

    @Test
    fun `previously docked non-media apps stay visible unless explicitly hidden`() {
        val notes = TvApp("com.example.notes", "Notes", hasTvIcon = false)
        val calc = TvApp("com.example.calc", "Calculator", hasTvIcon = false)
        val upgraded = Home.arrange(
            apps = listOf(netflix, notes, calc),
            savedDock = listOf(netflix.packageName, notes.packageName),
            usage = emptyMap(),
            now = 0,
        )
        assertEquals(listOf(netflix, notes), upgraded.dock)
        assertEquals(listOf(calc), upgraded.hidden)

        val explicitlyHidden = Home.arrange(
            apps = listOf(netflix, notes, calc),
            savedDock = listOf(netflix.packageName, notes.packageName),
            usage = emptyMap(),
            now = 0,
            hiddenApps = setOf(notes.packageName),
        )
        assertEquals(listOf(netflix), explicitlyHidden.dock)
        assertEquals(listOf(calc, notes), explicitlyHidden.hidden)
    }
}
