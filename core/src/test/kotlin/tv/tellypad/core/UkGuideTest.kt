package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant

class UkGuideTest {
    private val now = Instant.parse("2026-12-25T18:10:00Z").toEpochMilli()
    private val address = "https://example.com/epg.xml"

    private fun program(channel: String, start: String, stop: String, inside: String) =
        """<programme channel="$channel" start="$start" stop="$stop">$inside</programme>"""

    private fun read(vararg programs: String) = UkGuide.read(
        """<?xml version="1.0"?><!DOCTYPE tv SYSTEM "xmltv.dtd"><tv><channel id="5.uk"><display-name>5 HD</display-name></channel>${programs.joinToString("")}</tv>""".byteInputStream(),
        address,
        now,
    )

    @Test
    fun `keeps what's on from now, for the channels it knows, in order`() {
        val listings = read(
            program("BBCOneLondonHD.uk", "20261225190000 +0000", "20261225200000 +0000", "<title>Later</title>"),
            program("BBCOneLondonHD.uk", "20261225190000 +0100", "20261225190000 +0000", "<title lang='en'>Fish &amp; Chips</title><title>Autre</title><desc>Salt.</desc><icon src='https://example.com/a.jpg'/>"),
            program("BBCOneLondonHD.uk", "20261225160000 +0000", "20261225180000 +0000", "<title>Over</title>"),
            program("BBCOneLondonHD.uk", "20270101160000 +0000", "20270101180000 +0000", "<title>Next week</title>"),
            program("BBCOneLondonHD.uk", "soon", "20261225200000 +0000", "<title>Unreadable</title>"),
            program("BBCOneLondonHD.uk", "20261225200000 +0000", "20261225210000 +0000", "<desc>No title</desc>"),
            program("Elsewhere.uk", "20261225180000 +0000", "20261225190000 +0000", "<title>Not ours</title>"),
        )
        assertEquals(setOf("BBCOneLondonHD.uk"), listings.programs.keys)
        val programs = listings.programs.values.single()
        assertEquals(listOf("Fish & Chips", "Later"), programs.map { it.title })
        // Its picture is left out, since asking for it would say what's being looked at.
        assertEquals(GuideProgram("Fish & Chips", Instant.parse("2026-12-25T18:00:00Z").toEpochMilli(), Instant.parse("2026-12-25T19:00:00Z").toEpochMilli(), "Salt."), programs.first())
    }

    @Test
    fun `something else isn't listings`() {
        assertThrows(IOException::class.java) { UkGuide.read("<html><body>Not found".byteInputStream(), address, now) }
        assertThrows(IOException::class.java) { read() }
    }

    @Test
    fun `every channel shows, with nothing listed only once that's known`() {
        val listings = read(program("ITV1London.uk", "20261225180000", "20261225190000", "<title>Coast Road</title>"))
        val guide = UkGuide.guide(listings, now, reading = false)
        assertEquals(listOf("BBC One", "BBC Two", "ITV1", "Channel 4", "5"), guide.take(5).map { it.channel.name })
        assertEquals("Coast Road", guide[2].programs?.single()?.title)
        assertEquals(emptyList<GuideProgram>(), guide[0].programs)
        assertNull(UkGuide.guide(null, now, reading = true)[0].programs)
        // Never mistaken for one of the TV's.
        assertTrue(guide.all { it.channel.isFromListings })
        assertEquals(guide.size, guide.map { it.key }.toSet().size)
    }

    @Test
    fun `each regular channel has a link that names its app's channel, and each has an app`() {
        val channels = UkGuide.guide(null, now, reading = false).map { it.channel }
        assertTrue(channels.all { it.packageName in Services.names })
        assertEquals(listOf("U"), channels.filter { it.link == null }.map { Services.names[it.packageName] }.distinct())
    }

    @Test
    fun `a U channel links to its show's page, and the others to the channel`() {
        val channels = UkGuide.guide(null, now, reading = false).map { it.channel }
        val dave = channels.first { it.name == "U&Dave" }
        fun page(title: String) = UkGuide.link(dave, title)?.removePrefix("https://u.co.uk/shows/")?.removeSuffix("/watch-online")
        assertEquals("would-i-lie-to-you", page("Would I Lie To You?"))
        assertEquals("bangers-and-cash", page("Bangers & Cash"))
        assertEquals("pete-wicks-for-dogs-sake", page("Pete Wicks: For Dogs' Sake"))
        assertEquals("whitstable-pearl", page("New: Whitstable Pearl"))
        assertNull(page("?"))
        assertNull(UkGuide.link(dave, null))
        assertEquals(channels[0].link, UkGuide.link(channels[0], "Fish & Chips"))
        // One the TV has itself isn't one of these.
        assertNull(UkGuide.link(dave.copy(id = 5), "QI"))
    }

    /** The region's first three channels, by name and what's on, wherever they are in a file with several regions. */
    private fun regional(place: String): List<GuideChannel> {
        val address = UkGuide.places.first { it.name == place }.address
        val file = listOf("BBCOneWest.uk", "BBCOneLondonHD.uk", "BBCOneScotHD.uk", "BBCTwoWales.uk", "BBCTwoHD.uk", "ITV1West.uk", "ITV1London.uk", "STVNorth.uk", "UTV.uk")
            .joinToString("", "<tv>", "</tv>") { program(it, "20261225180000 +0000", "20261225190000 +0000", "<title>On $it</title>") }
        return UkGuide.guide(UkGuide.read(file.byteInputStream(), address, now), now, reading = false).take(3)
    }

    private fun GuideChannel.on() = channel.name to programs?.singleOrNull()?.title

    @Test
    fun `a region has its own BBC One and ITV1, or STV or UTV in its place`() {
        assertEquals(listOf("BBC One" to "On BBCOneWest.uk", "BBC Two" to "On BBCTwoHD.uk", "ITV1" to "On ITV1West.uk"), regional("West").map { it.on() })
        assertEquals(listOf("BBC One" to "On BBCOneScotHD.uk", "BBC Two" to "On BBCTwoHD.uk", "STV" to "On STVNorth.uk"), regional("Scotland (North)").map { it.on() })
        assertEquals("UTV" to "On UTV.uk", regional("Northern Ireland")[2].on())
        val stv = regional("Scotland (North)")[2].channel
        assertEquals("STV Player", Services.names[stv.packageName])
        assertNull(stv.link)
    }

    @Test
    fun `London is what an address without a region has, as before there were others`() {
        assertEquals("https://raw.githubusercontent.com/dp247/Freeview-EPG/master/epg.xml", UkGuide.places.first { it.name == "London" }.address)
        assertEquals(listOf("On BBCOneLondonHD.uk", "On BBCTwoHD.uk", "On ITV1London.uk"), regional("London").map { it.on().second })
    }

    @Test
    fun `a region's channels are right before its listings are read`() {
        val address = UkGuide.places.first { it.name == "Scotland (Central)" }.address
        val channels = UkGuide.guide(Listings.none(address), now, reading = false).map { it.channel }
        assertTrue(channels[0].link.orEmpty().endsWith("/bbc_one_scotland_hd"))
        assertEquals("STV", channels[2].name)
    }

    @Test
    fun `search finds what's on now`() {
        val listings = read(
            program("ITV1London.uk", "20261225180000 +0000", "20261225190000 +0000", "<title>Coast Road</title>"),
            program("ITV1London.uk", "20261225190000 +0000", "20261225200000 +0000", "<title>News</title>"),
        )
        val found = LiveTv.find("coast", UkGuide.live(listings, now)).single()
        assertEquals("ITV1", found.name)
        assertEquals("Coast Road", found.nowPlaying)
    }

    @Test
    fun `reads them again after twelve hours, or if the clock went back`() {
        val listings = Listings(address, now, emptyMap())
        assertTrue(listings.isFresh(now + 11 * 3_600_000))
        assertFalse(listings.isFresh(now + 12 * 3_600_000))
        assertFalse(listings.isFresh(now - 1))
    }

    @Test
    fun `an address is https, and nothing else`() {
        assertEquals(address, ListedGuide.address("  $address "))
        for (bad in listOf("", "example.com/epg.xml", "http://example.com/epg.xml", "https://", "https://a b/", "https://me:secret@example.com/", "file:///sdcard/epg.xml")) {
            assertNull(bad, ListedGuide.address(bad))
        }
    }
}
