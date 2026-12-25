package tv.tellypad.core

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * Parses and formats release/publish dates for search result cards:
 * items from the past 6 months show day and month (such as `14 Nov` or `Nov 14`),
 * while older or future items show their 4-digit year.
 */
object ReleaseDates {
    private val ISO_DATE_PREFIX = Regex("^(\\d{4}-\\d{2}-\\d{2})(?:$|[T\\s].*)")
    private val MONTH_FIRST_COUNTRIES = setOf("US", "CA", "PH", "BZ", "FM", "PW")
    private const val RECENT_MONTHS = 6L

    /** Extracts a valid canonical `YYYY-MM-DD` string from [raw] (including ISO-8601 timestamps), or null. */
    fun normalizeIsoDate(raw: String?): String? = parseIsoDate(raw)?.toString()

    /** Parses a leading `YYYY-MM-DD` date from [raw], or null when absent, year-only, or invalid. */
    fun parseIsoDate(raw: String?): LocalDate? {
        val trimmed = raw?.trim().orEmpty()
        val match = ISO_DATE_PREFIX.matchEntire(trimmed) ?: return null
        return try {
            LocalDate.parse(match.groupValues[1])
        } catch (e: DateTimeParseException) {
            // Invalid calendar dates (for example 2026-02-30 from an upstream catalog) are ignored.
            TellypadLog.failure(e, "dates: invalid date")
            null
        }
    }

    /** True when [date] falls within the past [RECENT_MONTHS] months up through [today] (inclusive). */
    fun isRecent(date: LocalDate, today: LocalDate): Boolean =
        !date.isAfter(today) && !date.isBefore(today.minusMonths(RECENT_MONTHS))

    /**
     * Formats a single [releaseDate] (or [yearFallback] when only a year is known) relative to [today].
     */
    fun format(
        releaseDate: String?,
        yearFallback: String? = null,
        today: LocalDate = LocalDate.now(),
        recentFormatter: (LocalDate) -> String = { d -> formatRecent(d, Locale.getDefault()) },
    ): String? {
        val parsed = parseIsoDate(releaseDate)
        if (parsed != null) {
            return if (isRecent(parsed, today)) recentFormatter(parsed) else parsed.year.toString()
        }
        return yearFallback?.trim()?.ifEmpty { null }
    }

    /**
     * Formats a film or TV series date: uses [lastAirDate] when an ongoing/recent TV series aired
     * within the past 6 months, and otherwise falls back to [releaseDate] / [year].
     */
    fun formatTitle(
        releaseDate: String?,
        lastAirDate: String? = null,
        year: String? = null,
        today: LocalDate = LocalDate.now(),
        recentFormatter: (LocalDate) -> String = { d -> formatRecent(d, Locale.getDefault()) },
    ): String? {
        val latest = parseIsoDate(lastAirDate)
        if (latest != null && isRecent(latest, today)) {
            return recentFormatter(latest)
        }
        return format(releaseDate, yearFallback = year, today = today, recentFormatter = recentFormatter)
    }

    /** Locale-aware fallback formatter for JVM tests (Android UI supplies `DateFormat.getBestDateTimePattern`). */
    fun formatRecent(date: LocalDate, locale: Locale = Locale.getDefault()): String {
        val pattern = if (locale.country in MONTH_FIRST_COUNTRIES) "MMM d" else "d MMM"
        return date.format(DateTimeFormatter.ofPattern(pattern, locale))
    }
}
