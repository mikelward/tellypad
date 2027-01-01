package tv.tellypad.core

/**
 * A video the user just opened from Home's Videos row or page, kept visible on the return visit
 * so they can save (or in future share) it before it goes away.
 */
data class OpenedVideo(
    val videoId: String? = null,
    val recommendationKey: String? = null,
    val packageName: String? = null,
    val title: String? = null,
) {
    fun matchesUpload(videoId: String): Boolean = this.videoId != null && this.videoId == videoId

    fun matchesRecommendation(item: RecommendedTitle): Boolean {
        if (recommendationKey != null && item.key == recommendationKey) return true
        if (videoId != null && YouTubeVideos.isYouTubePackage(item.packageName)) {
            val itemVideoId = YouTubeVideos.extractVideoId(item.directLink) ?: YouTubeVideos.extractVideoId(item.art)
            if (itemVideoId == videoId) return true
        }
        return false
    }

    fun matchesWatchItem(item: WatchItem): Boolean {
        if (videoId != null && YouTubeVideos.isYouTubePackage(item.packageName)) {
            val itemVideoId = YouTubeVideos.idOf(item)
            if (itemVideoId != null) return itemVideoId == videoId
            if (title != null && Titles.sameName(item.title, title)) return true
        }
        return packageName != null &&
            title != null &&
            item.packageName == packageName &&
            Titles.sameName(item.title, title)
    }

    fun matchesHidden(
        videoIds: Collection<String>,
        recommendations: Collection<RecommendedTitle>,
    ): Boolean = (videoId != null && videoId in videoIds) || recommendations.any(::matchesRecommendation)

    companion object {
        fun fromUpload(update: FollowedYouTubeUpdate): OpenedVideo = OpenedVideo(
            videoId = update.video.id,
            title = update.video.title,
        )

        fun fromRecommendation(item: RecommendedTitle): OpenedVideo? {
            if (!Recommendations.isVideo(item)) return null
            val videoId = if (YouTubeVideos.isYouTubePackage(item.packageName)) {
                YouTubeVideos.extractVideoId(item.directLink) ?: YouTubeVideos.extractVideoId(item.art)
            } else {
                null
            }
            return OpenedVideo(
                videoId = videoId,
                recommendationKey = item.key,
                packageName = item.packageName,
                title = item.title,
            )
        }
    }
}

/**
 * Pure rules for the optional "Hide when scrolled past" behavior in Home's Videos row and page.
 */
object VideoScrolling {
    /** Only un-saved videos (followed uploads and video recommendations) are hidden when scrolled past. */
    fun isHideable(card: UpNext): Boolean = card is UpNext.Upload || card is UpNext.Recommendation

    /**
     * Returns the videos in [cards] (laid out [perLine] to a row) that were moved past when focus
     * moved from [fromKey] to [toKey]:
     * - Moving right on the same row hides the video(s) left behind on that row.
     * - Moving down to a later row hides every hideable video on the previous row(s).
     * - Moving left, moving up, or moving to/from outside [cards] hides nothing.
     */
    fun scrolledPast(
        cards: List<UpNext>,
        perLine: Int,
        fromKey: String?,
        toKey: String?,
    ): List<UpNext> {
        if (fromKey == null || toKey == null || fromKey == toKey || perLine <= 0 || cards.isEmpty()) {
            return emptyList()
        }
        val fromIndex = cards.indexOfFirst { it.key == fromKey }
        val toIndex = cards.indexOfFirst { it.key == toKey }
        if (fromIndex < 0 || toIndex < 0 || toIndex <= fromIndex) return emptyList()
        val fromLine = fromIndex / perLine
        val toLine = toIndex / perLine
        val range = if (toLine == fromLine) {
            cards.subList(fromIndex, toIndex)
        } else {
            val start = fromLine * perLine
            val end = minOf(toLine * perLine, cards.size)
            cards.subList(start, end)
        }
        return range.filter(::isHideable)
    }
}
