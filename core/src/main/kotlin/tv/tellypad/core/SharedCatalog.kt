package tv.tellypad.core

/** Raw columns from Android TV's `TvContract.PreviewPrograms` table for one shared row item. */
data class PreviewRow(
    val packageName: String?,
    val title: String?,
    val browsable: Long?,
    val poster: String?,
    val thumbnail: String?,
    val link: String?,
    val releaseDate: String? = null,
    /** `TvContract.PreviewPrograms.COLUMN_AVAILABILITY`, if reported by the app. */
    val availability: Long? = null,
    /** `TvContract.PreviewPrograms.COLUMN_OFFER_PRICE`, if reported by the app. */
    val offerPrice: String? = null,
    /** `TvContract.PreviewPrograms.COLUMN_TYPE`, required to keep only films and shows. */
    val type: Long? = null,
    /** Display name of the app's Android TV preview channel (`TvContract.Channels.COLUMN_DISPLAY_NAME`). */
    val rowName: String? = null,
    /** Creator or channel name (`TvContract.PreviewPrograms.COLUMN_AUTHOR`), when reported. */
    val author: String? = null,
    /** Playback length in milliseconds (`TvContract.PreviewPrograms.COLUMN_DURATION_MILLIS`), when reported. */
    val durationMillis: Long? = null,
    /** `TvContract.PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO`, when reported. */
    val posterAspectRatio: Long? = null,
    /** `TvContract.PreviewPrograms.COLUMN_THUMBNAIL_ASPECT_RATIO`, when reported. */
    val thumbnailAspectRatio: Long? = null,
)

/** One film or show an installed app already shares on this TV's home screen rows. */
data class SharedProgram(
    val packageName: String,
    val title: String,
    val art: String? = null,
    val link: String? = null,
    val year: String? = null,
    /** Full ISO release date (`YYYY-MM-DD`), when the app supplied one. */
    val releaseDate: String? = null,
    /** False when the app marks the row as paid/rental/purchase (`AVAILABILITY_PAID_CONTENT` or an offer price) without `AVAILABILITY_PURCHASED`. */
    val included: Boolean = true,
    /** True when the app marks the row as already purchased (`AVAILABILITY_PURCHASED`). */
    val owned: Boolean = false,
    /** True for films (`TYPE_MOVIE`), false for TV series/seasons/episodes. */
    val isMovie: Boolean = true,
    /** True when the row is a single TV episode (`TYPE_TV_EPISODE`), so a series/season link is preferred. */
    val isEpisode: Boolean = false,
    /** True when the row is a video clip (`TYPE_CLIP`) from an allowed video app, surfaced in Home's Videos row. */
    val isClip: Boolean = false,
    /** Name of the app's Android TV preview row, when the app published one. */
    val rowName: String? = null,
    /** Creator or channel name (`COLUMN_AUTHOR`), when the app published one. */
    val author: String? = null,
    /** True when a clip is a Short (vertical aspect ratio, `/shorts/` URL, ≤ 150 s, or TikTok). */
    val isShort: Boolean = false,
)

/** Pure-Kotlin parser, deduplicator, and search result merger for on-TV shared app rows. */
object SharedCatalog {
    const val MAX_RESULTS = 20

    /** Matches `TvContract.PreviewPrograms.AVAILABILITY_PAID_CONTENT`. */
    const val AVAILABILITY_PAID_CONTENT = 2L

    /** Matches `TvContractCompat.PreviewProgramColumns.AVAILABILITY_PURCHASED`. */
    const val AVAILABILITY_PURCHASED = 3L

    /** Matches `TvContract.PreviewPrograms` film, TV, and clip types. */
    const val TYPE_MOVIE = 0L
    const val TYPE_TV_SERIES = 1L
    const val TYPE_TV_SEASON = 2L
    const val TYPE_TV_EPISODE = 3L
    const val TYPE_CLIP = 4L

    /** Matches `TvContract.PreviewPrograms` vertical portrait aspect ratios. */
    const val ASPECT_RATIO_2_3 = 4L
    const val ASPECT_RATIO_MOVIE_POSTER = 5L

    /** Clips with a known duration at or under 150 seconds are treated as Shorts. */
    const val SHORT_MAX_DURATION_MILLIS = 150_000L

    private val YEAR = Regex("^(\\d{4})\\b")

    private val verticalAspectRatios = setOf(ASPECT_RATIO_2_3, ASPECT_RATIO_MOVIE_POSTER)

    private val shortFormPackages = setOf(
        "com.tiktok.tv",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
    )

    /**
     * Standalone video apps whose Android TV `TYPE_CLIP` preview rows are real videos for Home's
     * Videos row, rather than trailers or promos from movie/TV streaming services.
     */
    private val extraVideoClipPackages = setOf(
        "tv.standard.nebula",
        "com.curiosity.curiositystream.androidtv",
        "com.curiosity.curiositystream",
        "tv.twitch.android.app",
        "com.fgl27.twitch",
        "com.vimeo.android.videoapp",
        "com.dailymotion.dailymotion",
        "com.ted.android.tv",
        "com.ted.android",
    ) + shortFormPackages

    /** True when [packageName] is a video-first app whose `TYPE_CLIP` preview rows belong in Videos. */
    fun isVideoClipPackage(packageName: String): Boolean =
        YouTubeVideos.isYouTubePackage(packageName) || packageName in extraVideoClipPackages

    /** True when a clip from [packageName] looks like a Short (vertical, `/shorts/`, ≤ 150 s, or short-form app). */
    fun isShortClip(
        packageName: String,
        link: String?,
        durationMillis: Long?,
        posterAspectRatio: Long?,
        thumbnailAspectRatio: Long?,
    ): Boolean =
        packageName in shortFormPackages ||
            YouTubeVideos.isShortUrl(link) ||
            (durationMillis != null && durationMillis in 1L..SHORT_MAX_DURATION_MILLIS) ||
            posterAspectRatio in verticalAspectRatios ||
            thumbnailAspectRatio in verticalAspectRatios

    /**
     * Stable identifier for a video clip: YouTube's 11-character video ID for YouTube apps, or a
     * short SHA-256 hash of the playback link for other video apps so distinct clips with the same
     * title stay separate across deduplication, hiding, and Watch later.
     */
    fun clipIdentity(packageName: String, link: String?, art: String?): String? {
        if (YouTubeVideos.isYouTubePackage(packageName)) {
            return YouTubeVideos.extractVideoId(link) ?: YouTubeVideos.extractVideoId(art)
        }
        val cleanLink = link?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(cleanLink.toByteArray(Charsets.UTF_8))
        return buildString(16) {
            for (i in 0 until 8) {
                val byte = digest[i].toInt() and 0xff
                append("0123456789abcdef"[byte ushr 4])
                append("0123456789abcdef"[byte and 0x0f])
            }
        }
    }

    /** Reads a [PreviewRow] into a [SharedProgram], or null if hidden, unsupported type, or missing required fields. */
    fun read(row: PreviewRow): SharedProgram? {
        if (row.browsable == 0L) return null
        val pkg = row.packageName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val isClip = row.type == TYPE_CLIP && isVideoClipPackage(pkg)
        val isMovie = when {
            isClip -> false
            row.type == TYPE_MOVIE -> true
            row.type == TYPE_TV_SERIES || row.type == TYPE_TV_SEASON || row.type == TYPE_TV_EPISODE -> false
            else -> return null
        }
        val title = row.title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val art = row.thumbnail?.trim()?.takeIf { it.isNotEmpty() }
            ?: row.poster?.trim()?.takeIf { it.isNotEmpty() }
        val link = row.link?.trim()?.takeIf { it.isNotEmpty() }
        val releaseDate = ReleaseDates.normalizeIsoDate(row.releaseDate)
        val year = releaseDate?.take(4) ?: row.releaseDate?.trim()?.let { YEAR.find(it)?.groupValues?.get(1) }
        val isOwned = row.availability == AVAILABILITY_PURCHASED
        val isPaid = !isOwned && (row.availability == AVAILABILITY_PAID_CONTENT || !row.offerPrice.isNullOrBlank())
        val rowName = row.rowName?.trim()?.takeIf { it.isNotEmpty() }
        val author = row.author?.trim()?.takeIf { it.isNotEmpty() }
        val isShort = isClip && isShortClip(
            packageName = pkg,
            link = link,
            durationMillis = row.durationMillis,
            posterAspectRatio = row.posterAspectRatio,
            thumbnailAspectRatio = row.thumbnailAspectRatio,
        )
        return SharedProgram(
            packageName = pkg,
            title = title,
            art = art,
            link = link,
            year = year,
            releaseDate = releaseDate,
            included = !isPaid,
            owned = isOwned,
            isMovie = isMovie,
            isEpisode = row.type == TYPE_TV_EPISODE,
            isClip = isClip,
            rowName = rowName,
            author = author,
            isShort = isShort,
        )
    }

    /**
     * Collapses duplicate preview rows for the same app, title, kind, and year (apps often repeat
     * a show across multiple home screen rows), preferring series/season links over episode links
     * and entries with artwork.
     */
    fun deduplicate(programs: List<SharedProgram>): List<SharedProgram> {
        val byKey = LinkedHashMap<List<Any?>, SharedProgram>()
        for (program in programs) {
            val words = Search.words(program.title)
            if (words.isEmpty()) continue
            val clipId = if (program.isClip) {
                clipIdentity(program.packageName, program.link, program.art)
            } else {
                null
            }
            val key = if (clipId != null) {
                listOf(program.packageName, "video", clipId)
            } else {
                listOf(program.packageName, words, program.year, program.isMovie, program.isClip)
            }
            val existing = byKey[key]
            if (existing == null) {
                byKey[key] = program
            } else {
                val takeNewLink = program.link != null && (existing.link == null || (existing.isEpisode && !program.isEpisode))
                val owned = existing.owned || program.owned
                byKey[key] = existing.copy(
                    link = if (takeNewLink) program.link else existing.link,
                    art = existing.art ?: program.art,
                    releaseDate = existing.releaseDate ?: program.releaseDate,
                    included = if (owned) true else existing.included && program.included,
                    owned = owned,
                    isEpisode = if (takeNewLink) program.isEpisode else existing.isEpisode,
                    rowName = existing.rowName ?: program.rowName,
                    author = existing.author ?: program.author,
                    isShort = existing.isShort || program.isShort,
                )
            }
        }
        return byKey.values.toList()
    }

    /**
     * Merges on-TV [shared] matches into [existing] merged titles:
     * - If an existing title has the same name, compatible media kind, and compatible release year,
     *   enriches its matching app option with `directLink` (or adds the app as an option if missing).
     * - Otherwise appends a new on-TV title so Search works even without a TMDB key or for services
     *   TMDB doesn't list.
     */
    fun merge(
        shared: List<SharedProgram>,
        existing: List<PersonalLibrary.MergedTitle>,
        appNames: Map<String, String>,
        appRegions: Map<String, List<AppRegion>> = emptyMap(),
        allowedServicePackages: Set<String>? = null,
        currentCountry: String? = null,
        currentProfileId: String? = null,
        rank: (packageName: String) -> Int = { 0 },
    ): List<PersonalLibrary.MergedTitle> {
        if (shared.isEmpty()) return existing
        val result = existing.toMutableList()
        for (program in shared.asSequence().filterNot { it.isClip }.take(MAX_RESULTS)) {
            val appName = appNames[program.packageName] ?: continue
            if (allowedServicePackages != null &&
                Services.forPackage(program.packageName) != null &&
                program.packageName !in allowedServicePackages
            ) {
                continue
            }
            val region = appRegions[program.packageName]?.singleOrNull()
            val slug = Search.words(program.title).joinToString("-")
            val kind = if (program.isMovie) "movie" else "tv"
            val sharedId = if (program.year != null) {
                "shared/$kind/${program.packageName}/$slug/${program.year}"
            } else {
                "shared/$kind/${program.packageName}/$slug"
            }
            val option = WatchOption(
                serviceName = appName,
                packageName = program.packageName,
                country = region?.country.orEmpty(),
                included = program.included,
                regionName = region?.name?.ifBlank { null },
                profileId = region?.profileId,
                directLink = program.link,
                regionIcon = region?.icon?.trim()?.ifEmpty { null },
                owned = program.owned,
            )
            val optionOrder = compareBy<WatchOption>(
                { !it.owned },
                { !it.included },
                { currentCountry != null && it.country.isNotEmpty() && it.country != currentCountry },
                { currentProfileId != null && it.profileId != currentProfileId },
                { rank(it.packageName) },
            )
            val candidates = result.indices.filter { idx ->
                val title = result[idx].title
                Titles.sameName(title.name, program.title) && compatibleKind(title.id, program.isMovie)
            }
            val index = when {
                candidates.isEmpty() -> -1
                program.year != null -> {
                    val exactYear = candidates.filter { result[it].title.year == program.year }
                    when {
                        exactYear.size == 1 -> exactYear.single()
                        exactYear.isEmpty() && candidates.size == 1 && result[candidates.single()].title.year == null -> candidates.single()
                        else -> -1
                    }
                }
                candidates.size == 1 -> candidates.single()
                else -> -1
            }
            if (index >= 0) {
                val current = result[index]
                val optionIndex = current.options.indexOfFirst { it.packageName == program.packageName }
                val updatedOptions = if (optionIndex >= 0) {
                    val upgraded = current.options.mapIndexed { i, opt ->
                        if (i == optionIndex) {
                            val nextOwned = opt.owned || program.owned
                            val nextIncluded = if (nextOwned) true else opt.included
                            val nextLink = opt.directLink ?: program.link
                            if (nextOwned != opt.owned || nextIncluded != opt.included || nextLink != opt.directLink) {
                                opt.copy(owned = nextOwned, included = nextIncluded, directLink = nextLink)
                            } else {
                                opt
                            }
                        } else {
                            opt
                        }
                    }
                    if (program.owned) upgraded.sortedWith(optionOrder) else upgraded
                } else {
                    (current.options + option).sortedWith(optionOrder)
                }
                val updatedArt = current.title.art ?: program.art
                val updatedYear = current.title.year ?: program.year
                val updatedReleaseDate = current.title.releaseDate ?: program.releaseDate
                result[index] = current.copy(
                    title = if (
                        updatedArt != current.title.art ||
                        updatedYear != current.title.year ||
                        updatedReleaseDate != current.title.releaseDate
                    ) {
                        current.title.copy(art = updatedArt, year = updatedYear, releaseDate = updatedReleaseDate)
                    } else {
                        current.title
                    },
                    options = updatedOptions,
                    ids = current.ids + sharedId,
                )
            } else {
                result += PersonalLibrary.MergedTitle(
                    title = Title(
                        id = sharedId,
                        name = program.title,
                        year = program.year,
                        art = program.art,
                        releaseDate = program.releaseDate,
                    ),
                    age = null,
                    options = listOf(option),
                    locating = false,
                )
            }
        }
        return result
    }

    private fun compatibleKind(id: String, isMovie: Boolean): Boolean = when {
        id.startsWith("movie/") || id.startsWith("shared/movie/") -> isMovie
        id.startsWith("tv/") || id.startsWith("shared/tv/") -> !isMovie
        else -> true
    }
}
