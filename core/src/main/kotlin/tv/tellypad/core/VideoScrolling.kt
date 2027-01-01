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

        fun fromRecommendation(item: RecommendedTitle): OpenedVideo {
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
 * Pure rules for the optional "Hide when scrolled past" behavior on Home rows and full-screen pages.
 */
object VideoScrolling {
    /** Result of scanning from a monotonic cursor for cards that have scrolled off screen. */
    data class ScrolledOffResult(
        val toHide: List<UpNext>,
        val nextIndex: Int,
    )

    /** Only un-saved items (followed uploads and recommendations) are hidden when scrolled off screen. */
    fun isHideable(card: UpNext): Boolean = card is UpNext.Upload || card is UpNext.Recommendation

    /**
     * Scans [cards] forward from [startIndex] and stops at the first card that is still visible
     * (`trailingEdgePx > 0f`) or not yet placed (`null`). Because cards are laid out monotonically
     * left-to-right or top-to-bottom, each scroll update checks only the leading boundary (`O(1)`
     * amortized) instead of rescanning the entire list.
     */
    fun scrolledOffScreen(
        cards: List<UpNext>,
        startIndex: Int = 0,
        alreadyHidden: Set<String> = emptySet(),
        trailingEdgePx: (UpNext) -> Float?,
    ): ScrolledOffResult {
        if (cards.isEmpty() || startIndex >= cards.size) {
            return ScrolledOffResult(emptyList(), cards.size)
        }
        var index = startIndex.coerceAtLeast(0)
        val toHide = mutableListOf<UpNext>()
        while (index < cards.size) {
            val card = cards[index]
            val trailing = trailingEdgePx(card) ?: break
            if (trailing > 0f) break
            if (isHideable(card) && card.key !in alreadyHidden) {
                toHide += card
            }
            index++
        }
        return ScrolledOffResult(toHide, index)
    }
}


