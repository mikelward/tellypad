package tv.tellypad.core

/** Something to watch next, in one of Home's [HomeLayout.KINDS] rows. [key] tells it from everything else on Home. */
sealed class UpNext(val key: String) {
    /** The dice for one row. */
    data class Pick(val section: HomeSection) : UpNext("pick:$section")
    data class Game(val game: FollowedGame) : UpNext(game.key)
    data class Episode(val update: FollowedUpdate) : UpNext(update.key)
    data class Upload(val update: FollowedYouTubeUpdate) : UpNext(update.key)
    data class Later(val item: LaterItem) : UpNext(item.focusKey)

    /** The way to the rest of what's saved for later in one row. */
    data class SeeAll(val section: HomeSection) : UpNext("later:all:$section")
    data class Recommendation(val title: RecommendedTitle) : UpNext(title.key)

    companion object {
        /**
         * The rows that have anything in them. Each goes in order: the dice, what's new, the latest of
         * what's been saved, what's coming, then recommendations.
         */
        fun rows(
            /** Whether shows and films can be picked from the user's services. */
            searchesTitles: Boolean = false,
            /** Whether there's a choice of games to watch. See [gamesToPick]. */
            picksGames: Boolean = false,
            games: List<FollowedGame> = emptyList(),
            episodes: List<FollowedUpdate> = emptyList(),
            uploads: List<FollowedYouTubeUpdate> = emptyList(),
            later: List<LaterItem> = emptyList(),
            recommendations: List<RecommendedTitle> = emptyList(),
            /** TMDB IDs already looked up for Continue watching, by [Recommendations.watchingSeedKey]. */
            watchingIds: Map<String, String> = emptyMap(),
            /** How many things saved for later a row has, before the way to the rest. */
            maxLater: Int = WatchLater.MAX_UP_NEXT,
        ): Map<HomeSection, List<UpNext>> {
            val (out, soon) = episodes.partition { it.kind == FollowedUpdate.Kind.NEW }
            val laterBySection = later.groupBy { section(WatchLater.kind(it, watchingIds)) }
            val recommendedBySection = recommendations.groupBy { section(WatchLater.kind(WatchLater.from(it))) }
            return HomeLayout.KINDS.associateWith { section ->
                val new = when (section) {
                    HomeSection.SPORTS -> games.map(::Game)
                    HomeSection.SHOWS -> out.map(::Episode)
                    HomeSection.VIDEOS -> uploads.map(::Upload)
                    else -> emptyList()
                }
                val saved = laterBySection[section].orEmpty()
                val recommended = recommendedBySection[section].orEmpty()
                val canPick = when (section) {
                    HomeSection.SPORTS -> picksGames
                    HomeSection.OTHER -> false
                    HomeSection.VIDEOS -> new.isNotEmpty() || saved.isNotEmpty() || recommended.isNotEmpty()
                    else -> searchesTitles || new.isNotEmpty() || saved.isNotEmpty() || recommended.isNotEmpty()
                }
                buildList {
                    if (canPick) add(Pick(section))
                    addAll(new)
                    saved.take(maxLater).mapTo(this, ::Later)
                    if (saved.size > maxLater) add(SeeAll(section))
                    if (section == HomeSection.SHOWS) soon.mapTo(this, ::Episode)
                    recommended.mapTo(this, ::Recommendation)
                }
            }.filterValues { it.isNotEmpty() }
        }

        /** The games being played now that something can open. With fewer than two there's no choice to make. */
        fun gamesToPick(games: List<FollowedGame>): List<FollowedGame> =
            games.filter { it.event.isLive && (it.liveChannel != null || it.watchOption != null) }

        private fun section(kind: PickKind?): HomeSection = when (kind) {
            PickKind.VIDEO -> HomeSection.VIDEOS
            PickKind.SHOW -> HomeSection.SHOWS
            PickKind.MOVIE -> HomeSection.MOVIES
            null -> HomeSection.OTHER
        }

        /** What [section] has, or null if it isn't one kind of thing that's saved or picked. */
        fun kind(section: HomeSection): PickKind? = PickKind.entries.firstOrNull { section(it) == section }
    }
}
