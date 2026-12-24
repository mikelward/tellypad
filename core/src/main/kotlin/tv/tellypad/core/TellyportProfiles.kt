package tv.tellypad.core

/** A configured Tellyport profile parsed from Tellyport's `/profiles` provider rows. */
data class TellyportProfile(
    val country: String,
    val name: String,
    val profileId: String,
)

/** Raw column values from one row of Tellyport's `/profiles` cursor. */
data class RawTellyportProfile(
    val country: String?,
    val name: String?,
    val profileId: String?,
)

/** Normalizes, filters malformed rows, and deduplicates Tellyport profiles by profile ID. */
fun parseTellyportProfiles(rows: Iterable<RawTellyportProfile>): List<TellyportProfile> {
    val seen = mutableSetOf<String>()
    val out = mutableListOf<TellyportProfile>()
    for (row in rows) {
        val country = row.country?.trim()?.uppercase()?.ifEmpty { null } ?: continue
        val name = row.name?.trim()?.ifEmpty { null } ?: continue
        val profileId = row.profileId?.trim()?.ifEmpty { null } ?: continue
        if (seen.add(profileId)) out += TellyportProfile(country, name, profileId)
    }
    return out
}
