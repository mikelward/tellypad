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
}
