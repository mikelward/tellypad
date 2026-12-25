package tv.tellypad.core

import kotlinx.serialization.Serializable
import java.util.Locale

/** How Tellypad labels a Tellyport region on chips, cards, and subtitles. */
@Serializable
enum class RegionBadgeStyle {
    ICON,
    ICON_AND_NAME,
    NAME,
}

/** A configured Tellyport profile parsed from Tellyport's `/profiles` provider rows. */
data class TellyportProfile(
    val country: String,
    val name: String,
    val profileId: String,
    val icon: String? = null,
)

/** Raw column values from one row of Tellyport's `/profiles` cursor. */
data class RawTellyportProfile(
    val country: String?,
    val name: String?,
    val profileId: String?,
    val icon: String? = null,
)

/** Normalizes, filters malformed rows, and deduplicates Tellyport profiles by profile ID. */
fun parseTellyportProfiles(rows: Iterable<RawTellyportProfile>): List<TellyportProfile> {
    val seen = mutableSetOf<String>()
    val out = mutableListOf<TellyportProfile>()
    for (row in rows) {
        val country = row.country?.trim()?.uppercase(Locale.US)?.ifEmpty { null } ?: continue
        val name = row.name?.trim()?.ifEmpty { null } ?: continue
        val profileId = row.profileId?.trim()?.ifEmpty { null } ?: continue
        val icon = row.icon?.trim()?.ifEmpty { null }
        if (seen.add(profileId)) out += TellyportProfile(country, name, profileId, icon)
    }
    return out
}

/**
 * The flag emoji for a two-letter country code, or null for anything else. "UK" maps to "GB".
 */
fun countryFlag(code: String?): String? {
    val upper = code?.trim()?.uppercase(Locale.US) ?: return null
    if (upper.length != 2 || upper.any { it !in 'A'..'Z' }) return null
    val iso = if (upper == "UK") "GB" else upper
    return iso.map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("")
}

/** The profile's custom icon, or else the flag emoji for [country]. */
fun resolveRegionIcon(icon: String?, country: String?): String? =
    icon?.trim()?.ifEmpty { null } ?: countryFlag(country)

/** Formats a single Tellyport region according to [style], falling back cleanly when a piece is missing. */
fun formatRegionBadge(
    icon: String?,
    country: String?,
    name: String?,
    style: RegionBadgeStyle = RegionBadgeStyle.ICON,
): String? {
    val resolvedIcon = resolveRegionIcon(icon, country)
    val cleanName = name?.trim()?.ifEmpty { null }
    val cleanCountry = country?.trim()?.uppercase(Locale.US)?.ifEmpty { null }
    return when (style) {
        RegionBadgeStyle.ICON -> resolvedIcon ?: cleanName ?: cleanCountry
        RegionBadgeStyle.ICON_AND_NAME -> listOfNotNull(resolvedIcon, cleanName).joinToString(" ").ifEmpty { cleanCountry }
        RegionBadgeStyle.NAME -> cleanName ?: resolvedIcon ?: cleanCountry
    }
}

/** Formats one or more Tellyport regions for a tile or card badge according to [style]. */
fun formatRegionBadges(
    regions: Iterable<AppRegion>,
    style: RegionBadgeStyle = RegionBadgeStyle.ICON,
): String? {
    val badges = regions.mapNotNull { formatRegionBadge(it.icon, it.country, it.name, style) }.distinct()
    if (badges.isEmpty()) return null
    val separator = if (style == RegionBadgeStyle.ICON) " " else " · "
    return badges.joinToString(separator)
}

/** Formats a Tellyport region for menus where multiple profiles in one country must stay distinct. */
fun formatRegionMenuLabel(icon: String?, country: String?, name: String?): String? =
    formatRegionBadge(icon, country, name, RegionBadgeStyle.ICON_AND_NAME)
