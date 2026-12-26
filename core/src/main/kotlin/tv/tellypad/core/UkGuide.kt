package tv.tellypad.core

import kotlinx.serialization.Serializable
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.net.URI
import java.net.URISyntaxException
import java.text.Normalizer
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import javax.xml.parsers.ParserConfigurationException
import javax.xml.parsers.SAXParserFactory

/** What was last read from [address], by the listings' own names for the channels. */
@Serializable
data class UkListings(val address: String, val readAtMillis: Long, val programs: Map<String, List<GuideProgram>>) {
    /** False once it's time to read them again, or if the clock has gone back since. */
    fun isFresh(now: Long): Boolean = now - readAtMillis in 0 until UkGuide.FRESH
}

/**
 * The UK channels that can be watched in their own apps, with listings from an XMLTV file the user
 * chose. The channels are Tellypad's, as a file doesn't say which app has each one.
 */
object UkGuide {
    /** How far ahead listings are kept, so the guide still has some when they can't be read. */
    const val KEPT = 3 * 24 * 60 * 60_000L

    /** How long until they're read again, as often as Freeview-EPG makes new ones. */
    internal const val FRESH = 12 * 60 * 60_000L

    private class Channel(val name: String, val listing: String, val service: String, val link: String? = null)

    private fun bbc(name: String, listing: String, id: String) =
        Channel(name, listing, "iplayer", "https://www.live.bbctvapps.co.uk/tap/iplayer/ait/launch/iplayer.aitx?deeplink=tv/playback/$id")

    private fun itv(name: String, listing: String, id: String) = Channel(name, listing, "itvx", "https://www.itv.com/watch?channel=$id")

    private fun four(name: String, listing: String, id: String) = Channel(name, listing, "channel4", "https://www.channel4.com/now/$id")

    private fun five(name: String, listing: String, id: String) = Channel(name, listing, "channel5", "https://www.channel5.com/channels/$id")

    /** Regional channels are London's. A channel's place here is its ID, so new ones go last. */
    private val channels = listOf(
        bbc("BBC One", "BBCOneLondonHD.uk", "bbc_one_london"),
        bbc("BBC Two", "BBCTwoHD.uk", "bbc_two_england"),
        itv("ITV1", "ITV1London.uk", "itv"),
        four("Channel 4", "Channel4London.uk", "C4"),
        five("5", "5.uk", "5"),
        itv("ITV2", "ITV2.uk", "itv2"),
        bbc("BBC Three", "BBCThreeHD.uk", "bbc_three"),
        bbc("BBC Four", "BBCFourHD.uk", "bbc_four"),
        itv("ITV3", "ITV3.uk", "itv3"),
        itv("ITV4", "ITV4.uk", "itv4"),
        four("E4", "E4.uk", "E4"),
        four("Film4", "Film4.uk", "F4"),
        four("More4", "More4.uk", "M4"),
        four("E4 Extra", "E4Extra.uk", "E4X"),
        four("4seven", "4seven.uk", "4S"),
        five("5STAR", "5Star.uk", "5star"),
        five("5USA", "5USA.uk", "5usa"),
        five("5ACTION", "5Action.uk", "5action"),
        Channel("U&Dave", "UAndDave.uk", "u"),
        Channel("U&Drama", "UAndDrama.uk", "u"),
        Channel("U&W", "UAndW.uk", "u"),
        Channel("U&Yesterday", "UAndYesterday.uk", "u"),
        bbc("BBC News", "BBCNews.uk", "bbc_news24"),
        bbc("BBC Parliament", "BBCParliament.uk", "bbc_parliament"),
        bbc("CBBC", "CBBC.uk", "cbbc"),
        bbc("CBeebies", "CBeebies.uk", "cbeebies"),
        bbc("BBC Scotland", "BBCScotland.uk", "bbc_scotland"),
        bbc("BBC ALBA", "BBCAlba.uk", "bbc_alba"),
    )

    private val listed = channels.mapTo(HashSet()) { it.listing }

    /** Below zero, so none is ever one of the TV's own. */
    private val rows = channels.mapIndexed { index, channel ->
        val app = Services.all.first { it.id == channel.service }.packages.first()
        ChannelRow(-1L - index, number = null, channel.name, browsable = null, LiveTv.TYPE_OTHER, app, channel.link)
    }

    /** [raw] as an address to read listings from, or null if it isn't one. Only https, so nobody on the way can change them. */
    fun address(raw: String): String? {
        val trimmed = raw.trim()
        return try {
            trimmed.takeIf { URI(it).run { scheme.equals("https", ignoreCase = true) && !host.isNullOrEmpty() && userInfo == null } }
        } catch (e: URISyntaxException) {
            // Its message quotes what was typed.
            TellypadLog.warning("listings: not an address")
            null
        }
    }

    /** The guide's rows from [now]. While [reading], a channel with nothing known isn't said to have nothing listed. */
    fun guide(listings: UkListings?, now: Long, reading: Boolean): List<GuideChannel> {
        val start = Guide.startAt(now)
        return channels.zip(rows) { channel, row ->
            val programs = listings?.programs?.get(channel.listing).orEmpty().filter { it.endMillis > start && it.startMillis < start + Guide.LENGTH }
            Guide.channel(row, null).copy(programs = programs.takeUnless { it.isEmpty() && reading })
        }
    }

    /**
     * What opens [channel] in its app: the channel live or, as U's apps no longer have theirs live, U's page
     * for the show called [title]. Null if neither is known.
     */
    fun link(channel: LiveChannel, title: String?): String? = channel.link
        ?: title?.takeIf { channel.isFromUkGuide && channel.packageName?.let(Services::forPackage)?.id == "u" }?.let(::showOnU)

    /** U names a show's page after it. Of what its channels had listed in December 2026, about 80% was there under this name. */
    private fun showOnU(title: String): String? {
        val plain = Normalizer.normalize(title.trim().removePrefix("New: "), Normalizer.Form.NFKD).filter { it.code < 128 }
        val name = plain.lowercase(Locale.ROOT).replace("&", " and ").replace("'", "").replace(Regex("[^a-z0-9]+"), "-").trim('-')
        return if (name.isEmpty()) null else "https://u.co.uk/shows/$name/watch-online"
    }

    /** The channels with what's on [now], as search has them. */
    fun live(listings: UkListings?, now: Long): List<LiveChannel> {
        val programs = channels.zip(rows).flatMap { (channel, row) ->
            listings?.programs?.get(channel.listing).orEmpty().filter { it.endMillis > now }.take(2).map { ProgramRow(row.id, it.title, it.startMillis, it.endMillis) }
        }
        return LiveTv.build(rows, programs, now)
    }

    /**
     * Reads an XMLTV file from [input], keeping only these channels' programs, from [now] on.
     * @throws IOException if it isn't one, or has none of these channels.
     */
    fun read(input: InputStream, address: String, now: Long): UkListings {
        val reader = Reader(from = Guide.startAt(now), until = now + KEPT)
        try {
            SAXParserFactory.newInstance().newSAXParser().parse(input, reader)
        } catch (e: SAXException) {
            // Its message can quote the file, so only its type goes any further.
            throw IOException("Not XMLTV: ${e.javaClass.simpleName}")
        } catch (e: ParserConfigurationException) {
            throw IOException("Can't read XML", e)
        }
        if (reader.programs.isEmpty()) throw IOException("No UK channels in the listings")
        return UkListings(address, now, reader.programs.mapValues { (_, programs) -> programs.sortedBy { it.startMillis } })
    }

    private class Reader(private val from: Long, private val until: Long) : DefaultHandler() {
        val programs = HashMap<String, MutableList<GuideProgram>>()
        private var channel: String? = null
        private var start = 0L
        private var end = 0L
        private var title: String? = null
        private var description: String? = null

        /** What's being read, while it's a title or description that's wanted. */
        private var text: StringBuilder? = null

        /** Never fetches what a file refers to. */
        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))

        override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
            when (qName) {
                "programme" -> {
                    channel = null
                    title = null
                    description = null
                    val id = attributes.getValue("channel")?.takeIf { it in listed } ?: return
                    start = time(attributes.getValue("start")) ?: return
                    end = time(attributes.getValue("stop")) ?: return
                    if (end > maxOf(start, from) && start < until) channel = id
                }
                // The first of each, where there are several languages.
                "title" -> if (channel != null && title == null) text = StringBuilder()
                "desc" -> if (channel != null && description == null) text = StringBuilder()
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            text?.let { if (it.length < LONGEST) it.append(ch, start, length) }
        }

        override fun endElement(uri: String?, localName: String?, qName: String) {
            when (qName) {
                "title" -> text?.let { title = it.toString().orNull() }
                "desc" -> text?.let { description = it.toString().orNull() }
                "programme" -> {
                    val name = title
                    channel?.let { if (name != null) programs.getOrPut(it) { mutableListOf() } += GuideProgram(name, start, end, description) }
                    channel = null
                }
                else -> return
            }
            text = null
        }
    }

    /** About how much of a title or description is kept. */
    private const val LONGEST = 2_000

    private val withZone = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")
    private val withoutZone = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

    /** XMLTV's "20261225180000 +0000". Without a zone, it's UTC. */
    private fun time(raw: String?): Long? {
        val value = raw?.trim() ?: return null
        return try {
            if (' ' in value) OffsetDateTime.parse(value, withZone).toInstant().toEpochMilli()
            else LocalDateTime.parse(value, withoutZone).toInstant(ZoneOffset.UTC).toEpochMilli()
        } catch (e: DateTimeParseException) {
            TellypadLog.failure(e, "listings: unreadable time")
            null
        }
    }
}
