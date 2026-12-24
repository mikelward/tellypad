package tv.tellypad.core

// Ported from mikelward/tellyport's and mikelward/typelauncher's AppDisambiguation.kt, which tell
// regional variants of one app apart. Keep them in step when one learns a new case.

private val ETLD_PREFIXES: List<List<String>> = listOf(
    "co.uk", "com.au", "co.jp", "co.kr", "co.nz", "com.br", "com.mx", "com.cn",
    "com.tr", "com.sg", "com.hk", "com.tw",
    "com.ie", "com.konylabs",
    "com", "org", "net", "io", "app", "dev", "co",
    "de", "fr", "jp", "ru", "uk", "us",
).map { it.split('.') }
    .sortedByDescending { it.size }

// ISO 3166-1 alpha-2 country codes plus "uk" ("tv" and "cd" omitted to avoid English collisions).
private val COUNTRY_CODES: Set<String> = buildSet {
    addAll(
        listOf(
            "ad", "ae", "af", "ag", "ai", "al", "am", "ao", "aq", "ar", "as", "at", "au", "aw", "ax", "az",
            "ba", "bb", "bd", "be", "bf", "bg", "bh", "bi", "bj", "bl", "bm", "bn", "bo", "bq", "br", "bs",
            "bt", "bv", "bw", "by", "bz",
            "ca", "cc", "cf", "cg", "ch", "ci", "ck", "cl", "cm", "cn", "co", "cr", "cu", "cv", "cw", "cx",
            "cy", "cz",
            "de", "dj", "dk", "dm", "do", "dz",
            "ec", "ee", "eg", "eh", "er", "es", "et",
            "fi", "fj", "fk", "fm", "fo", "fr",
            "ga", "gb", "gd", "ge", "gf", "gg", "gh", "gi", "gl", "gm", "gn", "gp", "gq", "gr", "gs", "gt",
            "gu", "gw", "gy",
            "hk", "hm", "hn", "hr", "ht", "hu",
            "id", "ie", "il", "im", "in", "io", "iq", "ir", "is", "it",
            "je", "jm", "jo", "jp",
            "ke", "kg", "kh", "ki", "km", "kn", "kp", "kr", "kw", "ky", "kz",
            "la", "lb", "lc", "li", "lk", "lr", "ls", "lt", "lu", "lv", "ly",
            "ma", "mc", "md", "me", "mf", "mg", "mh", "mk", "ml", "mm", "mn", "mo", "mp", "mq", "mr", "ms",
            "mt", "mu", "mv", "mw", "mx", "my", "mz",
            "na", "nc", "ne", "nf", "ng", "ni", "nl", "no", "np", "nr", "nu", "nz",
            "om",
            "pa", "pe", "pf", "pg", "ph", "pk", "pl", "pm", "pn", "pr", "ps", "pt", "pw", "py",
            "qa",
            "re", "ro", "rs", "ru", "rw",
            "sa", "sb", "sc", "sd", "se", "sg", "sh", "si", "sj", "sk", "sl", "sm", "sn", "so", "sr", "ss",
            "st", "sv", "sx", "sy", "sz",
            "tc", "td", "tf", "tg", "th", "tj", "tk", "tl", "tm", "tn", "to", "tr", "tt", "tw", "tz",
            "ua", "ug", "um", "us", "uy", "uz",
            "va", "vc", "ve", "vg", "vi", "vn", "vu",
            "wf", "ws",
            "ye", "yt",
            "za", "zm", "zw",
        ),
    )
    add("uk")
}

private val REGIONAL_MARKERS: Set<String> = setOf("intl")

// Known regional splits whose package suffix would otherwise be missing or misleading
// (e.g. com.cbs.ott is US Paramount+ and com.cbs.ca is international, not Canada-only).
private val KNOWN_REGIONAL_TAGS: Map<String, String> = mapOf(
    "com.cbs.ott" to "US",
    "com.cbs.app" to "US",
    "com.cbs.ca" to "International",
)

private val WHITESPACE_REGEX = Regex("""[\s\p{Z}]+""")

internal fun brandKey(packageName: String): String? {
    val components = packageName.split('.').filter { it.isNotEmpty() }
    if (components.isEmpty()) return null
    for (parts in ETLD_PREFIXES) {
        if (components.size > parts.size && components.subList(0, parts.size) == parts) {
            return components[parts.size]
        }
    }
    return components.firstOrNull()
}

private data class AmbiguityKey(val brand: String, val firstWord: String)

private fun ambiguityKey(packageName: String, name: String): AmbiguityKey? {
    val brand = brandKey(packageName) ?: return null
    val word = firstWord(name)
    if (word.isEmpty()) return null
    return AmbiguityKey(brand, word.lowercase())
}

private fun firstWord(name: String): String =
    name.trim().split(WHITESPACE_REGEX).firstOrNull().orEmpty()

private fun nameSuffix(name: String): String {
    val parts = name.trim().split(WHITESPACE_REGEX, limit = 2)
    return parts.getOrNull(1).orEmpty()
}

private fun cleanedSuffix(suffix: String): String =
    suffix.trim().trim('(', ')', '[', ']', '-', '–', '—').trim()

private fun isCountryCodeSuffix(suffix: String): Boolean {
    val cleaned = cleanedSuffix(suffix)
    if (cleaned.isEmpty()) return false
    return cleaned.lowercase() in COUNTRY_CODES
}

/**
 * A short tag for each app whose name could be mistaken for another app's: apps from the same
 * brand whose names start with the same word, where one name ends in a country code or the names
 * are identical. Keyed by package name.
 */
fun computeDisambiguators(apps: List<TvApp>): Map<String, String> {
    val groups = apps.distinctBy { it.packageName }.groupBy { ambiguityKey(it.packageName, it.label) }
    val result = mutableMapOf<String, String>()
    for ((key, group) in groups) {
        if (key == null || group.size < 2) continue
        val suffixes = group.map { nameSuffix(it.label) }
        val anyCountryCode = suffixes.any { isCountryCodeSuffix(it) }
        val allSameSuffix = suffixes.map { cleanedSuffix(it).lowercase() }.toSet().size == 1
        if (!anyCountryCode && !allSameSuffix) continue
        val tails = group.map { app ->
            val components = app.packageName.split('.').filter { it.isNotEmpty() }
            val brandIndex = components.indexOf(key.brand)
            val tail = if (brandIndex in 0 until (components.size - 1)) {
                components.subList(brandIndex + 1, components.size)
            } else {
                emptyList()
            }
            app to tail
        }
        val commonPrefixLen = longestCommonPrefixLength(tails.map { it.second })
        for ((app, tail) in tails) {
            val badge = KNOWN_REGIONAL_TAGS[app.packageName] ?: pickDisambiguator(tail.drop(commonPrefixLen))
            if (badge.isNotEmpty()) result[app.packageName] = badge
        }
    }
    return result
}

/**
 * Packages whose label is the same as another app's and that [computeDisambiguators] found no
 * distinguishing tag for: for these, only the package name tells them apart.
 */
fun indistinguishablePackages(apps: List<TvApp>, tags: Map<String, String>): Set<String> =
    apps.distinctBy { it.packageName }
        .groupBy { it.label.trim().lowercase() }
        .values
        .filter { it.size > 1 }
        .flatMap { group ->
            val tagCounts = group.groupingBy { tags[it.packageName] }.eachCount()
            group.filter { tagCounts.getValue(tags[it.packageName]) > 1 }
        }
        .map { it.packageName }
        .toSet()

/**
 * Labels any app whose name collides with another installed app's: with a short regional tag (for
 * example, `Paramount+ (US)` and `Paramount+ (International)` when both are installed), as the phone
 * version when it's one of [phoneApps] and the other is for TVs, or else with its package name.
 */
fun disambiguateApps(apps: List<TvApp>, phoneApps: Set<String> = emptySet()): List<TvApp> {
    if (apps.size < 2) return apps
    val tags = computeDisambiguators(apps)
    val packageOnly = indistinguishablePackages(apps, tags)
    if (tags.isEmpty() && packageOnly.isEmpty()) return apps
    return apps.map { app ->
        val label = app.label.trim().ifEmpty { app.packageName }
        val tag = tags[app.packageName]?.takeUnless { alreadyCarriesTag(label, it) }
        val isPhone = app.packageName in phoneApps
        val ambiguous = app.packageName in packageOnly
        val onlyOneOfItsKind = ambiguous && apps.none {
            it.packageName != app.packageName && it.packageName in packageOnly && (it.packageName in phoneApps) == isPhone &&
                it.label.trim().equals(app.label.trim(), ignoreCase = true) && tags[it.packageName] == tags[app.packageName]
        }
        val details = when {
            ambiguous && !onlyOneOfItsKind -> app.packageName.takeIf { it != label }
            ambiguous && isPhone -> listOfNotNull(tag, "phone").joinToString(", ")
            else -> tag
        }
        val updated = if (details == null) label else "$label ($details)"
        if (updated == app.label) app else app.copy(label = updated)
    }
}

private fun alreadyCarriesTag(label: String, tag: String): Boolean {
    val tokens = label.split(WHITESPACE_REGEX).map { cleanedSuffix(it) }
    return tokens.any { it.equals(tag, ignoreCase = true) }
}

private fun longestCommonPrefixLength(lists: List<List<String>>): Int {
    if (lists.isEmpty()) return 0
    val minLen = lists.minOf { it.size }
    for (i in 0 until minLen) {
        val first = lists[0][i]
        if (lists.any { it[i] != first }) return i
    }
    return minLen
}

private fun pickDisambiguator(remainingTail: List<String>): String {
    val countryCode = remainingTail.firstOrNull { it.lowercase() in COUNTRY_CODES }
    if (countryCode != null) return countryCode.uppercase()
    val regional = remainingTail.firstOrNull { it.lowercase() in REGIONAL_MARKERS }
    return regional?.uppercase().orEmpty()
}
