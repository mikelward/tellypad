package tv.tellypad.core

import java.text.Normalizer

/** A page of the TV's settings that search can open, and the words people look for it by. */
enum class TvSetting(vararg val keywords: String) {
    BLUETOOTH("bluetooth", "headphones", "earphones", "headset", "earbuds", "speaker", "connect", "audio", "remotes", "accessories"),
    PAIR("pair new headphones", "add", "bluetooth", "headset", "earbuds", "speaker", "device", "remote", "controller"),
    SOUND("sound", "audio", "volume", "surround", "dolby", "speaker"),
    DISPLAY("display", "screen", "picture", "resolution", "hdr", "brightness", "4k"),
    CAPTIONS("captions", "subtitles", "closed captions"),
    ACCESSIBILITY("accessibility", "talkback", "text size", "contrast"),
    ASSISTANT("assistant", "voice assistant", "mic", "microphone", "gemini", "default assistant"),
    NETWORK("wifi", "wi-fi", "network", "internet", "ethernet"),
    APPS("apps", "uninstall", "permissions", "storage", "clear cache"),
    SCREEN_SAVER("screen saver", "screensaver", "ambient", "sleep"),
    LANGUAGE("language", "region", "locale"),
    DATE("date", "time", "clock", "time zone"),
    ABOUT("about", "update", "version", "restart", "system", "device name"),
    TELLYPAD("tellypad settings", "home screen", "launcher", "dock"),
    TV("tv settings", "all settings", "preferences"),
}

/** Direct TV settings shortcuts shown in Home's compact Settings menu. */
enum class QuickTvSetting(val setting: TvSetting) {
    NETWORK(TvSetting.NETWORK),
    DISPLAY_AND_SOUND(TvSetting.DISPLAY),
    DISPLAY(TvSetting.DISPLAY),
    SOUND(TvSetting.SOUND),
    APPS(TvSetting.APPS),
    ;

    companion object {
        /**
         * Returns the compact TV shortcuts available on this TV in menu order.
         * Collapses Display and Sound into [DISPLAY_AND_SOUND] when both resolve to the same page.
         */
        fun forTv(available: Set<TvSetting>, displayAndSoundCombined: Boolean = false): List<QuickTvSetting> = buildList {
            if (TvSetting.NETWORK in available) add(NETWORK)
            val hasDisplay = TvSetting.DISPLAY in available
            val hasSound = TvSetting.SOUND in available
            if (hasDisplay && hasSound && displayAndSoundCombined) {
                add(DISPLAY_AND_SOUND)
            } else {
                if (hasDisplay) add(DISPLAY)
                if (hasSound) add(SOUND)
            }
            if (TvSetting.APPS in available) add(APPS)
        }
    }
}


enum class Match {
    /** The same, give or take capitals, accents and punctuation. */
    EXACT,
    PLAIN,

    /** Letters skipped or mistaken. */
    NEAR_MISS,
}

/** A [result] in the order it's on the page. [online] is for films and shows found online, which needn't match. */
data class Candidate<out T>(val result: T, val match: Match?, val online: Boolean = false)

object Search {
    const val MAX_RESULTS = 12

    private const val FUZZY_MIN_QUERY_LENGTH = 2
    private const val TYPO_MIN_QUERY_LENGTH = 4
    private const val WORST_PLAIN_RANK = 4

    /** How [text] answers [query], or null if it doesn't. */
    fun match(query: String, text: String): Match? = rank(query, text)?.let(::matchOf)

    private fun matchOf(rank: Int) = when {
        rank == 0 -> Match.EXACT
        rank <= WORST_PLAIN_RANK -> Match.PLAIN
        else -> Match.NEAR_MISS
    }

    /** The first exact match in [page], whichever section it's in. */
    fun <T> exact(page: List<Candidate<T>>): T? = page.firstOrNull { it.match == Match.EXACT }?.result

    /**
     * The likeliest thing meant in [page]: an exact match, or else something on the TV that fits,
     * or else a film or show from online before something on the TV that's only a near miss.
     */
    fun <T> best(page: List<Candidate<T>>): T? = exact(page)
        ?: (page.firstOrNull { !it.online && it.match == Match.PLAIN } ?: page.firstOrNull { it.online } ?: page.firstOrNull())?.result

    /**
     * How well [text] answers [query], best first from 0, or null if it doesn't:
     * 0 exact, 1 prefix, 2 every query word starts a word of [text], 3 anchored CamelCase /
     * word-boundary subsequence (as in Type Launcher), 4 contiguous substring (≥ 3 chars),
     * 5 anchored fuzzy subsequence (≥ 2 chars), 6 one-typo Damerau-Levenshtein match (≥ 4 chars).
     */
    fun rank(query: String, text: String, allowFuzzy: Boolean = true): Int? {
        val asked = words(query)
        val there = words(text)
        if (asked.isEmpty() || there.isEmpty()) return null
        val askedTogether = asked.joinToString("")
        val together = there.joinToString("")
        val plainText = withoutAccents(text)
        return when {
            askedTogether == together -> 0
            together.startsWith(askedTogether) -> 1
            asked.all { word -> there.any { it.startsWith(word) } } -> 2
            plainText.matchesAnchored(askedTogether) -> 3
            askedTogether.length >= 3 && askedTogether in together -> 4
            allowFuzzy && askedTogether.length >= FUZZY_MIN_QUERY_LENGTH && plainText.matchesFuzzy(askedTogether) -> 5
            allowFuzzy && askedTogether.length >= TYPO_MIN_QUERY_LENGTH && matchesOneTypo(askedTogether, together, there) -> 6
            else -> null
        }
    }

    /** The [items] that answer [query], best first. The order they come in breaks ties. */
    fun <T> find(query: String, items: List<T>, text: (T) -> String): List<T> =
        items.mapNotNull { item -> rank(query, text(item))?.let { item to it } }.sortedBy { it.second }.map { it.first }.take(MAX_RESULTS)

    /**
     * The [apps] that answer [query], best first, by their own name or by the one that tells them apart.
     * Apps in [hidden] stay searchable, but non-exact matches rank after shown apps (and shown apps win
     * exact-match ties).
     */
    fun findApps(query: String, apps: List<TvApp>, hidden: Set<String> = emptySet()): List<TvApp> =
        apps.mapNotNull { app -> rankApp(query, app)?.let { app to it } }
            .sortedWith(
                compareBy<Pair<TvApp, Int>> { it.first.packageName in hidden && it.second > 0 }
                    .thenBy { it.second }
                    .thenBy { it.first.packageName in hidden },
            )
            .map { it.first }
            .take(MAX_RESULTS)

    /** How [app] answers [query]. */
    fun matchApp(query: String, app: TvApp): Match? = rankApp(query, app)?.let(::matchOf)

    private fun rankApp(query: String, app: TvApp): Int? = listOfNotNull(rank(query, app.name), rank(query, app.label)).minOrNull()

    /** Settings by [name], as the TV shows it, or by any other word for them. */
    fun findSettings(query: String, settings: List<TvSetting>, name: (TvSetting) -> String): List<TvSetting> =
        // "audio settings" and "settings for headphones" are about the audio and the headphones.
        wordings(query).flatMap { asked ->
            settings.mapNotNull { setting -> rankSetting(asked, setting, name(setting))?.let { setting to it } }.sortedBy { it.second }
        }.map { it.first }.distinct()

    /** How [setting] answers [query], by [name] or by any other word for it. */
    fun matchSetting(query: String, setting: TvSetting, name: String): Match? =
        wordings(query).mapNotNull { rankSetting(it, setting, name) }.minOrNull()?.let(::matchOf)

    private fun wordings(query: String) = listOf(query, words(query).filter { it !in Filler }.joinToString(" ")).distinct()

    private fun rankSetting(query: String, setting: TvSetting, name: String): Int? =
        (setting.keywords.toList() + name).mapNotNull { rank(query, it, allowFuzzy = false) }.minOrNull()

    private val Filler = setOf("setting", "settings", "open", "the", "my", "for", "to")

    /**
     * Type Launcher's strict anchored matcher: the first character anchors at index 0 or an
     * uppercase letter, and after skipping characters the next match must land on a word boundary
     * (uppercase letter or start of a word after whitespace).
     */
    private fun String.matchesAnchored(query: String): Boolean {
        if (query.isEmpty()) return true
        val first = query[0]
        for (anchor in indices) {
            if (!isAnchorBoundary(anchor)) continue
            if (!this[anchor].equalsIgnoreCase(first)) continue
            if (matchesAnchoredFrom(query, queryStart = 1, nameStart = anchor + 1)) return true
        }
        return false
    }

    /**
     * Type Launcher's loose fuzzy matcher: the first character still anchors on a word boundary
     * (index 0 or uppercase letter), and remaining characters match any later characters in order.
     */
    private fun String.matchesFuzzy(query: String): Boolean {
        if (query.isEmpty()) return true
        val first = query[0]
        for (anchor in indices) {
            if (!isAnchorBoundary(anchor)) continue
            if (!this[anchor].equalsIgnoreCase(first)) continue
            if (isLooseSubsequenceFrom(query, queryStart = 1, nameStart = anchor + 1)) return true
        }
        return false
    }

    private fun String.matchesAnchoredFrom(query: String, queryStart: Int, nameStart: Int): Boolean {
        var nameIndex = nameStart
        var queryIndex = queryStart
        var skipped = false
        while (queryIndex < query.length) {
            if (nameIndex >= length) return false
            val matches = this[nameIndex].equalsIgnoreCase(query[queryIndex])
            if (matches && (!skipped || isSkipBoundary(nameIndex))) {
                queryIndex++
                skipped = false
            } else {
                skipped = true
            }
            nameIndex++
        }
        return true
    }

    private fun String.isLooseSubsequenceFrom(query: String, queryStart: Int, nameStart: Int): Boolean {
        var nameIndex = nameStart
        var queryIndex = queryStart
        while (queryIndex < query.length) {
            if (nameIndex >= length) return false
            if (this[nameIndex].equalsIgnoreCase(query[queryIndex])) {
                queryIndex++
            }
            nameIndex++
        }
        return true
    }

    private fun String.isAnchorBoundary(index: Int): Boolean =
        index == 0 || this[index].isUpperCase()

    private fun String.isSkipBoundary(index: Int): Boolean =
        index == 0 || this[index].isUpperCase() || this[index - 1].isWhitespace()

    private fun matchesOneTypo(query: String, together: String, targetWords: List<String>): Boolean {
        if (matchesCandidateWithOneTypo(query, together)) return true
        return targetWords.any { word -> word.length >= TYPO_MIN_QUERY_LENGTH - 1 && matchesCandidateWithOneTypo(query, word) }
    }

    private fun matchesCandidateWithOneTypo(query: String, target: String): Boolean {
        if (isWithinOneEdit(query, target)) return true
        // Part-way through a name with a letter too many: "netffli" is "netfli".
        if (target.length >= query.length && isWithinOneEdit(query, target.substring(0, query.length - 1))) return true
        if (target.length > query.length) {
            if (isWithinOneEdit(query, target.substring(0, query.length))) return true
            if (isWithinOneEdit(query, target.substring(0, query.length + 1))) return true
        }
        return false
    }

    /** True if [a] and [b] are within 1 substitution, insertion, deletion, or adjacent transposition. */
    internal fun isWithinOneEdit(a: String, b: String): Boolean {
        val lenDiff = a.length - b.length
        if (lenDiff < -1 || lenDiff > 1) return false
        var i = 0
        val minLen = minOf(a.length, b.length)
        while (i < minLen && a[i] == b[i]) i++
        if (i == minLen) return true
        return when (lenDiff) {
            0 -> matchesRemainder(a, i + 1, b, i + 1) ||
                (i + 1 < a.length && a[i] == b[i + 1] && a[i + 1] == b[i] && matchesRemainder(a, i + 2, b, i + 2))
            1 -> matchesRemainder(a, i + 1, b, i)
            else -> matchesRemainder(a, i, b, i + 1)
        }
    }

    private fun matchesRemainder(a: String, aStart: Int, b: String, bStart: Int): Boolean {
        val len = a.length - aStart
        if (len != b.length - bStart) return false
        for (offset in 0 until len) {
            if (a[aStart + offset] != b[bStart + offset]) return false
        }
        return true
    }

    private fun Char.equalsIgnoreCase(other: Char): Boolean =
        this == other || lowercaseChar() == other.lowercaseChar()

    private fun withoutAccents(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(Marks, "")

    /** Lower case, without accents or punctuation, so "Disney plus" finds "Disney+". */
    internal fun words(text: String): List<String> = withoutAccents(text)
        .lowercase()
        .replace("+", " plus ")
        .replace("&", " and ")
        .replace("'", "")
        .replace("’", "")
        .split(NotWords)
        .filter { it.isNotEmpty() }

    private val Marks = Regex("""\p{Mn}+""")
    private val NotWords = Regex("""[^\p{L}\p{N}]+""")
}
