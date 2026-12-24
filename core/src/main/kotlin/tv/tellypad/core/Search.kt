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
    NETWORK("wifi", "wi-fi", "network", "internet", "ethernet"),
    APPS("apps", "uninstall", "permissions", "storage", "clear cache"),
    SCREEN_SAVER("screen saver", "screensaver", "ambient", "sleep"),
    LANGUAGE("language", "region", "locale"),
    DATE("date", "time", "clock", "time zone"),
    ABOUT("about", "update", "version", "restart", "system", "device name"),
    TELLYPAD("tellypad settings", "home screen", "launcher", "dock"),
    TV("tv settings", "all settings", "preferences"),
}

object Search {
    const val MAX_RESULTS = 12

    /**
     * How well [text] answers [query], best first from 0, or null if it doesn't. Every word asked
     * for has to begin a word of it, or the whole query has to appear somewhere in it.
     */
    fun rank(query: String, text: String): Int? {
        val asked = words(query)
        val there = words(text)
        if (asked.isEmpty() || there.isEmpty()) return null
        val askedTogether = asked.joinToString("")
        val together = there.joinToString("")
        return when {
            askedTogether == together -> 0
            together.startsWith(askedTogether) -> 1
            asked.all { word -> there.any { it.startsWith(word) } } -> 2
            askedTogether.length >= 3 && askedTogether in together -> 3
            else -> null
        }
    }

    /** The [items] that answer [query], best first. The order they come in breaks ties. */
    fun <T> find(query: String, items: List<T>, text: (T) -> String): List<T> =
        items.mapNotNull { item -> rank(query, text(item))?.let { item to it } }.sortedBy { it.second }.map { it.first }.take(MAX_RESULTS)

    /** Settings by [name], as the TV shows it, or by any other word for them. */
    fun findSettings(query: String, settings: List<TvSetting>, name: (TvSetting) -> String): List<TvSetting> =
        // "audio settings" and "settings for headphones" are about the audio and the headphones.
        listOf(query, words(query).filter { it !in Filler }.joinToString(" ")).distinct().flatMap { asked ->
            settings.mapNotNull { setting ->
                (setting.keywords.toList() + name(setting)).mapNotNull { rank(asked, it) }.minOrNull()?.let { setting to it }
            }.sortedBy { it.second }
        }.map { it.first }.distinct()

    private val Filler = setOf("setting", "settings", "open", "the", "my", "for", "to")

    /** Lower case, without accents or punctuation, so "Disney plus" finds "Disney+". */
    internal fun words(text: String): List<String> = Normalizer.normalize(text, Normalizer.Form.NFD)
        .replace(Marks, "")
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
