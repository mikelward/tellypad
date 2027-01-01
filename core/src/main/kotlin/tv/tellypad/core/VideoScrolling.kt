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
 * Pure rules for the optional "Hide when scrolled past" behavior in Home's media rows and pages.
 */
object VideoScrolling {
    /** Only un-saved videos and recommendations (with a hideable ID) are hidden when scrolled past. */
    fun isHideable(card: UpNext): Boolean = when (card) {
        is UpNext.Upload -> YouTubeVideos.isValidVideoId(card.update.video.id)
        is UpNext.Recommendation -> true
        else -> false
    }

    /**
     * Returns the hideable items in [cards] whose tile has fully disappeared past the leading edge
     * of the viewport (top edge on a vertical page, left edge on a horizontal scroll row), stopping
     * before [focusedKey] so the currently selected item or anything after it is never hidden.
     */
    fun scrolledOffView(
        cards: List<UpNext>,
        focusedKey: String?,
        isOffScreen: (String) -> Boolean,
    ): List<UpNext> {
        if (cards.isEmpty()) return emptyList()
        val limit = focusedKey?.let { key -> cards.indexOfFirst { it.key == key } }?.takeIf { it >= 0 } ?: cards.size
        return cards.subList(0, limit).filter { isHideable(it) && isOffScreen(it.key) }
    }

    /**
     * Pixels to subtract from a vertical grid's scroll offset so the anchor card stays in place
     * after removing earlier items moves it from [anchorIndexBefore] to [anchorIndexAfter].
     */
    fun verticalScrollCompensationPx(
        anchorIndexBefore: Int,
        anchorIndexAfter: Int,
        perLine: Int,
        rowStepPx: Int,
    ): Int {
        if (anchorIndexBefore < 0 || anchorIndexAfter < 0 || perLine <= 0 || rowStepPx <= 0) return 0
        val rowsRemoved = (anchorIndexBefore / perLine) - (anchorIndexAfter / perLine)
        return rowsRemoved.coerceAtLeast(0) * rowStepPx
    }

    /**
     * Pixels to subtract from a horizontal row's scroll offset so visible cards stay anchored
     * after removing cards of [removedWidthsPx], each separated by [gapPx].
     */
    fun horizontalScrollCompensationPx(
        removedWidthsPx: List<Int>,
        gapPx: Int,
    ): Int = removedWidthsPx.sumOf { (it + gapPx).coerceAtLeast(0) }
}
