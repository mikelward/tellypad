package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** What every guide the user can add has in common, and those for New Zealand and PBS. */
class ListedGuidesTest {
    private val now = Instant.parse("2026-12-25T18:10:00Z").toEpochMilli()

    private fun ListedGuide.read(address: String, vararg programs: Pair<String, String>) = read(
        programs.joinToString("", "<tv>", "</tv>") { (channel, title) ->
            """<programme channel="$channel" start="20261225180000 +0000" stop="20261225190000 +0000"><title>$title</title></programme>"""
        }.byteInputStream(),
        address,
        now,
    )

    private fun ListedGuide.on(listings: Listings?) = guide(listings, now, reading = false)

    @Test
    fun `no two channels are mistaken for each other, and each has an app`() {
        val channels = ListedGuide.all.flatMap { it.on(null) }
        assertEquals(channels.size, channels.map { it.channel.id }.toSet().size)
        assertEquals(channels.size, channels.map { it.key }.toSet().size)
        assertTrue(channels.all { it.channel.packageName in Services.names && it.channel.isFromListings })
        assertEquals(ListedGuide.all.size, ListedGuide.all.map { it.id }.toSet().size)
    }

    @Test
    fun `every place has its own address, that can be read from`() {
        for (guide in ListedGuide.all) {
            assertEquals(guide.places.size, guide.places.map { it.address }.toSet().size)
            assertTrue(guide.places.all { ListedGuide.address(it.address) == it.address })
        }
    }

    @Test
    fun `New Zealand's channels show what's on, and open live where a link is known`() {
        val guide = NewZealandGuide.on(NewZealandGuide.read("https://example.com/nz.xml", "mjh-three" to "Coast Road"))
        assertEquals(listOf("TVNZ 1", "TVNZ 2", "Three", "Bravo", "Whakaata Māori"), guide.take(5).map { it.channel.name })
        val three = guide.first { it.channel.name == "Three" }
        assertEquals("Coast Road", three.programs?.single()?.title)
        assertNull(three.channel.link)
        assertEquals("https://www.maoriplus.co.nz/live/te-reo/play", guide.first { it.channel.name == "Te Reo" }.channel.link)
    }

    @Test
    fun `Germany's channels open live in ZDF and RTL+, and Austria's in their own apps`() {
        val german = GermanGuide.on(null).associate { it.channel.name to it.channel }
        assertEquals("https://www.zdf.de/live-tv/zdfneo-live-beitrag-100", german.getValue("ZDFneo").link)
        assertEquals("https://plus.rtl.de/rtl/live", german.getValue("RTL").link)
        assertNull(german.getValue("Das Erste").link)
        val austrian = AustrianGuide.on(null).associate { it.channel.name to it.channel }
        assertEquals("com.nousguide.android.orftvthek", austrian.getValue("ORF 1").packageName)
        assertEquals("at.zappn", austrian.getValue("PULS 4").packageName)
    }

    @Test
    fun `line breaks written out in a description are read as such`() {
        val file = """<tv><programme channel="ZDF.de" start="20261225180000 +0000" stop="20261225190000 +0000"><title>Coast Road</title><desc>One.\nTwo.</desc></programme></tv>"""
        val listings = GermanGuide.read(file.byteInputStream(), "https://example.com/de.xml", now)
        assertEquals("One.\nTwo.", listings.programs.getValue("ZDF.de").single().description)
    }

    @Test
    fun `PBS has the chosen station's programs, wherever it is in the file`() {
        val file = arrayOf("KAET" to "Coast Road", "WNET" to "The Harbour", "KQED" to "Fish")
        fun title(address: String) = PbsGuide.on(PbsGuide.read(address, *file)).single().programs?.single()?.title
        assertEquals("The Harbour", title("https://example.com/all.xml#WNET"))
        assertEquals("Fish", title("https://example.com/all.xml#KQED"))
        // With no station chosen, or one it doesn't know, it's the file's first.
        assertEquals("Coast Road", title("https://example.com/all.xml"))
        assertEquals("Coast Road", title("https://example.com/all.xml#XXXX"))
    }

    @Test
    fun `each PBS station is found under its state`() {
        assertEquals(146, PbsGuide.places.size)
        assertEquals(ListedGuide.Place("New York City (WNET)", "https://i.mjh.nz/PBS/all.xml#WNET", "New York"), PbsGuide.places.first { "WNET" in it.name })
        val states = PbsGuide.places.mapNotNull { it.group }.distinct()
        assertEquals(states.sorted(), states)
    }

    @Test
    fun `listings say what's a film`() {
        fun programme(start: Int, categories: String) =
            """<programme channel="ZDF.de" start="202612251${start}0000 +0000" stop="202612251${start + 1}0000 +0000"><title>T$start</title>$categories</programme>"""
        val file = "<tv>${programme(5, "<category>Thriller</category><category lang='de'>Spielfilm</category>")}${programme(6, "<category>Sport</category>")}${programme(7, "")}</tv>"
        val read = GermanGuide.read(file.byteInputStream(), "https://example.com/de.xml", java.time.Instant.parse("2026-12-25T15:00:00Z").toEpochMilli())
        assertEquals(listOf(ProgramKind.FILM, ProgramKind.SPORT, null), read.programs.getValue("ZDF.de").map { it.kind })
    }
}
