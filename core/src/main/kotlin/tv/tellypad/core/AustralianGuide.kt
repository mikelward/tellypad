package tv.tellypad.core

private fun iview(id: String) = "https://iview.abc.net.au/video/$id"

private fun abc(name: String, listing: String, id: String) = ListedGuide.Channel(name, "iview", listing, iview(id))

private fun sbs(name: String, listing: String) = ListedGuide.Channel(name, "sbs", listing, link = null)

/** One with its own listings in each of [places], and no known link to it live. */
private fun regional(name: String, service: String, listing: String, places: List<String>) =
    ListedGuide.Channel(name, service, places.associate { "mjh-$listing-$it" to null })

private val cities = listOf("syd", "mel", "bri", "ade", "per", "hob")
private val states = listOf("nsw", "vic", "qld", "sa", "wa")

private fun seven(name: String, listing: String) = regional(name, "7plus", listing, cities)

private fun nine(name: String, listing: String) = regional(name, "9now", listing, states)

private fun ten(name: String, listing: String) = regional(name, "tenplay", listing, states)

/** A channel's place here is its ID, so new ones go last. */
private val australianChannels = listOf(
    ListedGuide.Channel(
        "ABC TV",
        "iview",
        mapOf(
            "act" to "LS1801C001S00",
            "nsw" to "LS1802H001S00",
            "nt" to "LS1803D001S00",
            "qld" to "LS1804Q001S00",
            "sa" to "LS1805S001S00",
            "tas" to "LS1806T001S00",
            "vic" to "LS1807V001S00",
            "wa" to "LS1808V001S00",
        ).entries.associate { (state, id) -> "mjh-abc-$state" to iview(id) },
    ),
    sbs("SBS", "mjh-sbs-sbst"),
    seven("Seven", "seven"),
    nine("Channel 9", "channel-9"),
    ten("10", "10"),
    abc("ABC Kids", "mjh-abc-kids", "LS1604H001S00"),
    abc("ABC Family", "mjh-abc-tv-plus", "LS1602H001S00"),
    abc("ABC Entertains", "mjh-abc-me", "LS1603H001S00"),
    abc("ABC NEWS", "mjh-abc-news", "NS1413V001S00"),
    sbs("SBS2", "mjh-sbs-2syd"),
    sbs("SBS World Movies", "mjh-sbs-4syd"),
    sbs("SBS Food", "mjh-sbs-3syd"),
    sbs("NITV", "mjh-sbs-5nsw"),
    seven("7two", "7two"),
    seven("7mate", "7mate"),
    seven("7flix", "7flix"),
    nine("9Gem", "gem"),
    nine("9Go!", "go"),
    nine("9Life", "life"),
    nine("9Rush", "rush"),
    ten("10 Drama", "10bold"),
    ten("10 Comedy", "10peach"),
    ten("Nickelodeon", "10shake"),
)

/**
 * The Australian free-to-air channels, with i.mjh.nz's listings unless the user has others. Each of its
 * files is for a city, so the one the user chose settles which ABC TV opens. Only ABC iview has known links to
 * its channels; the other apps just open.
 */
object AustralianGuide : ListedGuide(
    id = "au",
    firstId = -1001,
    australianChannels,
    listOf("Adelaide", "Brisbane", "Canberra", "Darwin", "Hobart", "Melbourne", "Perth", "Sydney").map { Place(it, "https://i.mjh.nz/au/$it/epg.xml") },
)
