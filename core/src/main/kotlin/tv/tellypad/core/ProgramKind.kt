package tv.tellypad.core

/** What a program is, where its listings say so. */
enum class ProgramKind {
    FILM,
    SPORT,
    NEWS,
    ;

    companion object {
        private val films = setOf("film", "films", "movie", "movies", "spielfilm", "spielfilme", "telefilm")
        private val sports = setOf(
            "sport", "sports", "motorsport", "motorsports", "racing", "fußball", "football", "soccer", "cricket", "rugby",
            "tennis", "golf", "basketball", "baseball", "boxing", "hockey",
        )
        private val news = setOf("news", "weather", "nachrichten", "wetter", "aktuelles", "nouvelles", "actualités", "météo")
        private val newsPhrases = listOf("current affairs")

        /** What a category has when it's about films or sport, rather than being one. */
        private val about = setOf("talk", "stage", "short", "transport")
        private val aboutParts = listOf("doku", "docu", "magaz", "seri", "sitcom", "kurz", "reihe", "porträt")

        private val notLetters = Regex("[^\\p{L}]+")

        /**
         * From listings' own [categories], which are in several languages. Null where they don't say, or
         * could mean a program about films or sport.
         */
        fun of(categories: List<String>): ProgramKind? {
            val kinds = categories.map { category ->
                val lower = category.lowercase()
                val words = lower.split(notLetters)
                when {
                    words.any { it in news } || newsPhrases.any { it in lower } -> NEWS
                    words.any { word -> word in about || aboutParts.any { it in word } } -> null
                    // German puts the kind of film first, such as "Actionfilm".
                    words.any { it in films || it.endsWith("film") } -> FILM
                    words.any { it in sports || it.endsWith("sport") } -> SPORT
                    else -> null
                }
            }
            return kinds.firstOrNull { it == FILM } ?: kinds.firstOrNull { it != null }
        }
    }
}

/** Which channels the guide shows. */
enum class GuideFilter(
    /** What a channel has to have on, if it's by that. */
    val kind: ProgramKind? = null,
) {
    ALL,
    FAVORITES,
    FILMS(ProgramKind.FILM),
    SPORT(ProgramKind.SPORT),
}
