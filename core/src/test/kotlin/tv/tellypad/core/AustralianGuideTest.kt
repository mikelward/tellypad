package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AustralianGuideTest {
    private val now = Instant.parse("2026-12-25T18:10:00Z").toEpochMilli()

    private fun read(vararg programs: Pair<String, String>) = AustralianGuide.read(
        programs.joinToString("", "<tv>", "</tv>") { (channel, title) ->
            """<programme channel="$channel" start="20261225180000 +0000" stop="20261225190000 +0000"><title>$title</title></programme>"""
        }.byteInputStream(),
        "https://example.com/epg.xml",
        now,
    )

    private fun List<GuideChannel>.named(name: String) = first { it.channel.name == name }

    @Test
    fun `the main channels are first, and each has an app`() {
        val channels = AustralianGuide.guide(null, now, reading = false).map { it.channel }
        assertEquals(listOf("ABC TV", "SBS", "Seven", "Channel 9", "10"), channels.take(5).map { it.name })
        assertEquals(23, channels.size)
        assertTrue(channels.all { it.packageName in Services.names && it.isFromListings })
    }

    @Test
    fun `none is mistaken for a UK channel`() {
        val both = (UkGuide.guide(null, now, reading = false) + AustralianGuide.guide(null, now, reading = false))
        assertEquals(both.size, both.map { it.channel.id }.toSet().size)
        assertEquals(both.size, both.map { it.key }.toSet().size)
    }

    @Test
    fun `the listings' city settles which ABC TV opens`() {
        fun link(listings: Listings?) = AustralianGuide.guide(listings, now, reading = false).named("ABC TV").channel.link
        assertEquals("https://iview.abc.net.au/video/LS1807V001S00", link(read("mjh-abc-vic" to "Coast Road")))
        assertEquals("https://iview.abc.net.au/video/LS1806T001S00", link(read("mjh-abc-tas" to "Coast Road")))
        // Until that's known, iview just opens.
        assertNull(link(null))
    }

    @Test
    fun `a city's channels show what's on, whatever its listings call them`() {
        val guide = AustralianGuide.guide(read("mjh-seven-ade" to "Coast Road", "mjh-channel-9-sa" to "The Harbour", "mjh-sbs-sbst" to "Fish"), now, reading = false)
        assertEquals("Coast Road", guide.named("Seven").programs?.single()?.title)
        assertEquals("The Harbour", guide.named("Channel 9").programs?.single()?.title)
        assertEquals("Fish", guide.named("SBS").programs?.single()?.title)
        assertEquals(emptyList<GuideProgram>(), guide.named("10").programs)
    }

    @Test
    fun `listings for several cities keep the first of each channel`() {
        val listings = read("mjh-seven-syd" to "Coast Road", "mjh-seven-mel" to "The Harbour")
        assertEquals(setOf("mjh-seven-syd"), listings.programs.keys)
    }

    @Test
    fun `search finds what's on now`() {
        val found = LiveTv.find("coast", AustralianGuide.live(read("mjh-10-nsw" to "Coast Road"), now)).single()
        assertEquals("10", found.name)
    }

    @Test
    fun `only iview's channels have links`() {
        val listings = read("mjh-abc-nsw" to "Coast Road")
        val linked = AustralianGuide.guide(listings, now, reading = false).map { it.channel }.filter { it.link != null }
        assertEquals(listOf("ABC TV", "ABC Kids", "ABC Family", "ABC Entertains", "ABC NEWS"), linked.map { it.name })
        assertNull(UkGuide.link(AustralianGuide.guide(listings, now, reading = false).named("SBS").channel, "Fish"))
    }
}
