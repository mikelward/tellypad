package tv.tellypad.core

/** Something to watch next, in one of Home's [HomeLayout.KINDS] rows. [key] tells it from everything else on Home. */
sealed class UpNext(val key: String) {
    /** The Live TV button first in Sports and Live. */
    data object LiveTv : UpNext("up-next:live-tv")

    /** The dice for one row. */
    data class Pick(val section: HomeSection) : UpNext("pick:$section")
    data class Game(val game: FollowedGame) : UpNext(game.key)
    data class Channel(val channel: LiveChannel) : UpNext("live:${channel.id}")
    data class Episode(val update: FollowedUpdate) : UpNext(update.key)
    data class Upload(val update: FollowedYouTubeUpdate) : UpNext(update.key)
    data class Later(val item: LaterItem) : UpNext(item.focusKey)

    /** The way to the rest of what's saved for later in one row. */
    data class SeeAll(val section: HomeSection) : UpNext("later:all:$section")
    data class Recommendation(val title: RecommendedTitle) : UpNext(title.key)

    companion object {
        /**
         * The rows that have anything in them. Each goes in order: the dice, what's new, the latest of
         * what's been saved, what's coming, then recommendations. Sports and Live starts with Live TV,
         * then live games, focused live TV channels, and upcoming games.
         */
        fun rows(
            /** Whether shows and films can be picked from the user's services. */
            searchesTitles: Boolean = false,
            games: List<FollowedGame> = emptyList(),
            /** Focused live TV channels (news, weather, breakfast) for Sports and Live. */
            liveChannels: List<LiveChannel> = emptyList(),
            /** Whether [liveChannels] go after every game, so channels that come late don't move one. */
            channelsLast: Boolean = false,
            /** Keys of games that were live when the visit started, so progress updates never reorder the row. */
            liveGameKeys: Set<String>? = null,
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
                if (section == HomeSection.SPORTS) {
                    val settledLive = liveGameKeys ?: games.filter { it.event.isLive }.mapTo(HashSet()) { it.key }
                    val (liveGames, upcomingGames) = games.partition { it.key in settledLive }
                    val gameChannelIds = liveGames.mapNotNull { it.liveChannel?.id }.toSet()
                    val channels = liveChannels.filter { it.id !in gameChannelIds }
                    if (games.isEmpty() && channels.isEmpty()) {
                        emptyList()
                    } else {
                        buildList {
                            add(LiveTv)
                            liveGames.mapTo(this, ::Game)
                            if (!channelsLast) channels.mapTo(this, ::Channel)
                            upcomingGames.mapTo(this, ::Game)
                            if (channelsLast) channels.mapTo(this, ::Channel)
                        }
                    }
                } else {
                    val new = when (section) {
                        HomeSection.SHOWS -> out.map(::Episode)
                        HomeSection.VIDEOS -> uploads.map(::Upload)
                        else -> emptyList()
                    }
                    val saved = laterBySection[section].orEmpty()
                    val recommended = recommendedBySection[section].orEmpty()
                    val canPick = when (section) {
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
                }
            }.filterValues { it.isNotEmpty() }
        }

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
