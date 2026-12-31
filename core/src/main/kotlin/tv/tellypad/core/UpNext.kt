package tv.tellypad.core

/** Something in Home's Up next row. [key] tells it from everything else on Home. */
sealed class UpNext(val key: String) {
    data object Pick : UpNext("pick")
    data class Game(val game: FollowedGame) : UpNext(game.key)
    data class Episode(val update: FollowedUpdate) : UpNext(update.key)
    data class Upload(val update: FollowedYouTubeUpdate) : UpNext(update.key)
    data class Later(val item: LaterItem) : UpNext(item.focusKey)

    /** The way to the rest of Watch later. */
    data object SeeAll : UpNext("later:all")
    data class Recommendation(val title: RecommendedTitle) : UpNext(title.key)

    companion object {
        /** The row in order: what's new, the latest of what's been saved, what's coming, then recommendations. */
        fun row(
            canPick: Boolean = false,
            games: List<FollowedGame> = emptyList(),
            episodes: List<FollowedUpdate> = emptyList(),
            uploads: List<FollowedYouTubeUpdate> = emptyList(),
            later: List<LaterItem> = emptyList(),
            recommendations: List<RecommendedTitle> = emptyList(),
        ): List<UpNext> = buildList {
            val (out, soon) = episodes.partition { it.kind == FollowedUpdate.Kind.NEW }
            if (canPick) add(Pick)
            games.mapTo(this, ::Game)
            out.mapTo(this, ::Episode)
            uploads.mapTo(this, ::Upload)
            later.take(WatchLater.MAX_UP_NEXT).mapTo(this, ::Later)
            if (later.size > WatchLater.MAX_UP_NEXT) add(SeeAll)
            soon.mapTo(this, ::Episode)
            recommendations.mapTo(this, ::Recommendation)
        }
    }
}
