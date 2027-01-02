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
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import javax.xml.parsers.ParserConfigurationException
import javax.xml.parsers.SAXParserFactory

/** What was last read from [address], by the listings' own names for the channels. */
@Serializable
data class Listings(val address: String, val readAtMillis: Long, val programs: Map<String, List<GuideProgram>>) {
    /** False once it's time to read them again, or if the clock has gone back since. */
    fun isFresh(now: Long): Boolean = now - readAtMillis in 0 until ListedGuide.FRESH

    /** Only what [ListedGuide.live] needs until [until], from [now]: a week of listings is a lot to keep in memory. */
    fun between(now: Long, until: Long): Listings = copy(
        programs = programs.mapValues { (_, programs) ->
            val left = programs.filter { it.endMillis > now }
            // Up to two that end after it, as live says what's on and what's next.
            val during = left.count { it.endMillis <= until }
            left.take(during + 2).map { it.copy(description = null, art = null) }
        },
    )

    companion object {
        /** Before any are read from [address], which can still say which channels its place has. */
        fun none(address: String) = Listings(address, readAtMillis = 0, programs = emptyMap())
    }
}

/**
 * [channels] that can be watched in their own apps, with listings from an XMLTV file the user chose.
 * The channels are Tellypad's, as a file doesn't say which app has each one. They get IDs from
 * [firstId] down, below zero so none is ever one of the TV's own. A channel's place is its ID.
 */
abstract class ListedGuide internal constructor(
    /** What the setting for it is saved under, so it never changes. */
    val id: String,
    private val firstId: Long,
    private val channels: List<Channel>,
    /** Where its listings can come from, without the user finding an address. */
    val places: List<Place>,
) {
    /** Somewhere with listings of its own, at [address], in the [group] it's found under, if there are too many for one list. */
    data class Place(val name: String, val address: String, val group: String? = null)

    /**
     * A channel in the app of [service]. [listings] has each name a file can have for it, one for each
     * place it differs in, with the link that opens it live there, if it's known. [local] has those that
     * are another channel in its place, with a name and an app of their own.
     */
    internal class Channel(val name: String, val service: String, val listings: Map<String, String?>, val local: Map<String, Local> = emptyMap()) {
        constructor(name: String, service: String, listing: String, link: String?) : this(name, service, mapOf(listing to link))
    }

    /** What a channel is called, and the app that has it, in one place. */
    internal class Local(val name: String, val service: String)

    /** The names its file has for the channels in [place], which is what an address has after "#", or nothing. */
    protected open fun listingsIn(place: String): Set<String> = setOf(place)

    private fun wanted(address: String) = listingsIn(address.substringAfter('#', ""))

    private val known = channels.flatMap { channel -> channel.listings.keys.map { it to channel } }.toMap()

    /** Each channel, with what [listings] call it, if they have it, or else what they'd call it in their place. */
    private fun rows(listings: Listings?): List<Pair<ChannelRow, String?>> {
        val wanted = wanted(listings?.address.orEmpty())
        return channels.mapIndexed { index, channel ->
            val names = channel.listings.keys
            val listing = names.singleOrNull() ?: names.firstOrNull { it in listings?.programs.orEmpty() } ?: names.firstOrNull { it in wanted }
            val local = channel.local[listing] ?: Local(channel.name, channel.service)
            val app = Services.all.first { it.id == local.service }.packages.first()
            ChannelRow(firstId - index, number = null, local.name, browsable = null, LiveTv.TYPE_OTHER, app, channel.listings[listing]) to listing
        }
    }

    /** The guide's rows from [now]. While [reading], a channel with nothing known isn't said to have nothing listed. */
    fun guide(listings: Listings?, now: Long, reading: Boolean): List<GuideChannel> {
        val start = Guide.startAt(now)
        return rows(listings).map { (row, listing) ->
            val programs = listings?.programs?.get(listing).orEmpty().filter { it.endMillis > start && it.startMillis < start + Guide.LENGTH }
            Guide.channel(row, null).copy(programs = programs.takeUnless { it.isEmpty() && reading })
        }
    }

    /** The channels with what's on [now], as search has them. */
    fun live(listings: Listings?, now: Long): List<LiveChannel> {
        val rows = rows(listings)
        val programs = rows.flatMap { (row, listing) ->
            listings?.programs?.get(listing).orEmpty().filter { it.endMillis > now }.take(2).map {
                ProgramRow(row.id, it.title, it.startMillis, it.endMillis, kind = it.kind)
            }
        }
        return LiveTv.build(rows.map { it.first }, programs, now)
    }

    /**
     * Reads an XMLTV file from [input], keeping only these channels' programs, from [now] on. Where a file has
     * a channel for several places, [address] can end in "#" and the one wanted. That part is never sent.
     * @throws IOException if it isn't one, or has none of these channels.
     */
    fun read(input: InputStream, address: String, now: Long): Listings {
        val reader = Reader(from = Guide.startAt(now), until = now + KEPT, wanted(address))
        try {
            SAXParserFactory.newInstance().newSAXParser().parse(input, reader)
        } catch (e: SAXException) {
            // Its message can quote the file, so only its type goes any further.
            throw IOException("Not XMLTV: ${e.javaClass.simpleName}")
        } catch (e: ParserConfigurationException) {
            throw IOException("Can't read XML", e)
        }
        if (reader.programs.isEmpty()) throw IOException("None of the guide's channels in the listings")
        return Listings(address, now, reader.programs.mapValues { (_, programs) -> programs.sortedBy { it.startMillis } })
    }

    private inner class Reader(private val from: Long, private val until: Long, wanted: Set<String>) : DefaultHandler() {
        val programs = HashMap<String, MutableList<GuideProgram>>()
        private val kept = HashMap<Channel, String>().apply { wanted.forEach { name -> known[name]?.let { put(it, name) } } }
        private var channel: String? = null
        private var start = 0L
        private var end = 0L
        private var title: String? = null
        private var description: String? = null
        private val categories = ArrayList<String>()

        /** What's being read, while it's something that's wanted. */
        private var text: StringBuilder? = null

        /** Never fetches what a file refers to. */
        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))

        override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
            when (qName) {
                "programme" -> {
                    channel = null
                    title = null
                    description = null
                    categories.clear()
                    val id = attributes.getValue("channel")?.takeIf { it in known } ?: return
                    start = time(attributes.getValue("start")) ?: return
                    end = time(attributes.getValue("stop")) ?: return
                    if (end <= maxOf(start, from) || start >= until) return
                    // A file can have a channel for several places. The first one is kept.
                    if (kept.getOrPut(known.getValue(id)) { id } == id) channel = id
                }
                // The first of each, where there are several languages.
                "title" -> if (channel != null && title == null) text = StringBuilder()
                "desc" -> if (channel != null && description == null) text = StringBuilder()
                "category" -> if (channel != null) text = StringBuilder()
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            text?.let { if (it.length < LONGEST) it.append(ch, start, length) }
        }

        override fun endElement(uri: String?, localName: String?, qName: String) {
            when (qName) {
                "title" -> text?.let { title = it.toString().orNull() }
                "desc" -> text?.let { description = it.toString().replace("\\n", "\n").orNull() }
                "category" -> text?.let { categories += it.toString() }
                "programme" -> {
                    val name = title
                    channel?.let { if (name != null) programs.getOrPut(it) { mutableListOf() } += GuideProgram(name, start, end, description, kind = ProgramKind.of(categories)) }
                    channel = null
                }
                else -> return
            }
            text = null
        }
    }

    companion object {
        /** Every guide the user can add, in the order Live TV has them. */
        val all: List<ListedGuide> get() = listOf(UkGuide, AustralianGuide, AustrianGuide, GermanGuide, NewZealandGuide, PbsGuide)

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

        /** How far ahead listings are kept, so the guide still has some when they can't be read. */
        internal const val KEPT = 3 * 24 * 60 * 60_000L

        /** How long until they're read again, as often as Freeview-EPG makes new ones. */
        internal const val FRESH = 12 * 60 * 60_000L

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
}
