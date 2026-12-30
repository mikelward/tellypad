package tv.tellypad.core

/** One recommended film or show on Home's Recommendations row. */
data class RecommendedTitle(
    /** Stable key for Compose and focus restoration (for example `rec/shared/movie/...`). */
    val key: String,
    val title: String,
    val packageName: String,
    val serviceName: String,
    val art: String? = null,
    val directLink: String? = null,
    val year: String? = null,
    val rowName: String? = null,
    val profileId: String? = null,
    val regionCountry: String? = null,
    val regionName: String? = null,
    val regionIcon: String? = null,
)

/**
 * Pure-Kotlin builder for Home's single scrolling Recommendations row.
 *
 * Phase 1 uses only on-device `PreviewPrograms` rows shared by installed apps (nothing leaves the TV).
 */
object Recommendations {
    const val MAX_ITEMS = 20

    /**
     * Builds Home recommendations from on-device [programs] shared by installed apps:
     * - Keeps only installed apps in [appNames] that are enabled in [allowedServicePackages]
     *   (or outside the known-services list), and only included (non-paid) rows.
     * - Excludes titles already in [watching] (Continue watching).
     * - Deduplicates same-title entries across apps, preferring items with artwork, a direct link,
     *   and a higher-ranked app in [appOrder].
     * - Interleaves round-robin across apps (ordered by [appOrder]) so one app does not dominate
     *   the row, preferring items with artwork within each app.
     */
    fun fromSharedCatalog(
        programs: List<SharedProgram>,
        watching: List<WatchItem>,
        appNames: Map<String, String>,
        allowedServicePackages: Set<String>? = null,
        appOrder: List<String> = emptyList(),
        appRegions: Map<String, List<AppRegion>> = emptyMap(),
        limit: Int = MAX_ITEMS,
    ): List<RecommendedTitle> {
        if (programs.isEmpty() || limit <= 0) return emptyList()
        val rankByPkg = appOrder.withIndex().associate { (index, pkg) -> pkg to index }
        fun rank(pkg: String): Int = rankByPkg[pkg] ?: appOrder.size

        val eligible = programs.filter { program ->
            program.included &&
                program.packageName in appNames &&
                (
                    allowedServicePackages == null ||
                        Services.forPackage(program.packageName) == null ||
                        program.packageName in allowedServicePackages
                    ) &&
                watching.none { Titles.sameName(it.title, program.title) }
        }
        if (eligible.isEmpty()) return emptyList()

        // Deduplicate across apps by normalized title words, media kind, and year.
        val deduped = LinkedHashMap<List<Any?>, SharedProgram>()
        for (program in eligible) {
            val words = Search.words(program.title)
            if (words.isEmpty()) continue
            val dedupKey = listOf(words, program.isMovie, program.year)
            val existing = deduped[dedupKey]
            if (existing == null || isBetterDuplicate(program, existing, ::rank)) {
                deduped[dedupKey] = program
            }
        }

        // Group by app, keeping apps in user order (dock/most-used first) and items with art first.
        val byApp = deduped.values
            .groupBy { it.packageName }
            .entries
            .sortedWith(compareBy<Map.Entry<String, List<SharedProgram>>>({ rank(it.key) }, { appNames[it.key].orEmpty() }))
            .map { (_, items) ->
                items.sortedBy { it.art == null }.toMutableList()
            }

        // Round-robin across apps so one chatty app doesn't crowd out the rest.
        val interleaved = ArrayList<SharedProgram>(minOf(deduped.size, limit))
        var round = 0
        while (interleaved.size < limit) {
            var added = false
            for (bucket in byApp) {
                if (round < bucket.size) {
                    interleaved += bucket[round]
                    added = true
                    if (interleaved.size >= limit) break
                }
            }
            if (!added) break
            round++
        }

        return interleaved.map { program ->
            val slug = Search.words(program.title).joinToString("-")
            val kind = if (program.isMovie) "movie" else "tv"
            val key = if (program.year != null) {
                "rec/shared/$kind/${program.packageName}/$slug/${program.year}"
            } else {
                "rec/shared/$kind/${program.packageName}/$slug"
            }
            val region = appRegions[program.packageName]?.singleOrNull()
            RecommendedTitle(
                key = key,
                title = program.title,
                packageName = program.packageName,
                serviceName = appNames.getValue(program.packageName),
                art = program.art,
                directLink = program.link,
                year = program.year,
                rowName = program.rowName,
                profileId = region?.profileId,
                regionCountry = region?.country?.ifBlank { null },
                regionName = region?.name?.ifBlank { null },
                regionIcon = region?.icon?.trim()?.ifEmpty { null },
            )
        }
    }

    private fun isBetterDuplicate(
        candidate: SharedProgram,
        existing: SharedProgram,
        rank: (String) -> Int,
    ): Boolean {
        val candidateHasArt = candidate.art != null
        val existingHasArt = existing.art != null
        if (candidateHasArt != existingHasArt) return candidateHasArt

        val candidateHasLink = candidate.link != null
        val existingHasLink = existing.link != null
        if (candidateHasLink != existingHasLink) return candidateHasLink

        return rank(candidate.packageName) < rank(existing.packageName)
    }
}
