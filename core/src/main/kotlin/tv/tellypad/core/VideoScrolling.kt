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

/** When to hide un-saved titles and videos that have scrolled off screen. */
@kotlinx.serialization.Serializable
enum class HideScrolledMode {
    /** Never auto-hide scrolled-off items. */
    OFF,
    /** Persist hides as items scroll off screen, removing them visually when you leave or revisit. */
    WHEN_YOU_LEAVE,
    /** Remove scrolled-off items from the live list immediately, anchoring scroll and columns. */
    RIGHT_AWAY,
    ;

    val isEnabled: Boolean get() = this != OFF

    fun next(): HideScrolledMode = entries[(ordinal + 1) % entries.size]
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

    /** Only un-saved items (followed uploads with a valid ID and recommendations) are hidden when scrolled off screen. */
    fun isHideable(card: UpNext, laterKeys: Set<String> = emptySet()): Boolean = when (card) {
        is UpNext.Upload -> YouTubeVideos.isValidVideoId(card.update.video.id) &&
            WatchLater.videoKey(card.update.video.id) !in laterKeys
        is UpNext.Recommendation -> WatchLater.key(card.title) !in laterKeys
        else -> false
    }

    /**
     * Scans [cards] forward from [startIndex] and stops at the first card that is still visible
     * (`trailingEdgePx > 0f`) or not yet placed (`null`). Because cards are laid out monotonically
     * left-to-right or top-to-bottom, each scroll update checks only the leading boundary (`O(1)`
     * amortized) instead of rescanning the entire list. When [keepKey] is set, that card is never
     * included in [ScrolledOffResult.toHide] even if scrolled off screen, without halting the scan
     * for subsequent off-screen cards.
     */
    fun scrolledOffScreen(
        cards: List<UpNext>,
        startIndex: Int = 0,
        alreadyHidden: Set<String> = emptySet(),
        keepKey: String? = null,
        laterKeys: Set<String> = emptySet(),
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
            if (isHideable(card, laterKeys) && card.key !in alreadyHidden && card.key != keepKey) {
                toHide += card
            }
            index++
        }
        return ScrolledOffResult(toHide, index)
    }

    /** Result of scanning the visible boundary for partially scrolled-off cards. */
    data class PartialScrollResult(
        val keys: Set<String>,
        val nextHintIndex: Int,
    )

    /**
     * Returns the keys of hideable cards that are partially scrolled past the leading edge
     * (`leadingEdgePx < 0f && trailingEdgePx > 0f`), excluding [keepKey]. Starts from [hintIndex]
     * and adjusts bidirectionally so each scroll update inspects only the boundary (`O(1)`
     * amortized) even when previously scrolled-off cards stay in [cards].
     */
    fun partiallyScrolledOff(
        cards: List<UpNext>,
        hintIndex: Int = 0,
        keepKey: String? = null,
        laterKeys: Set<String> = emptySet(),
        boundsPx: (UpNext) -> Pair<Float, Float>?,
    ): PartialScrollResult {
        if (cards.isEmpty()) return PartialScrollResult(emptySet(), 0)
        var idx = hintIndex.coerceIn(0, cards.lastIndex)
        while (idx > 0) {
            val prev = boundsPx(cards[idx - 1]) ?: break
            if (prev.second <= 0f) break
            idx--
        }
        while (idx < cards.size) {
            val cur = boundsPx(cards[idx]) ?: break
            if (cur.second > 0f) break
            idx++
        }
        val nextHint = idx
        val result = LinkedHashSet<String>()
        while (idx < cards.size) {
            val card = cards[idx]
            val (leading, trailing) = boundsPx(card) ?: break
            if (leading >= 0f) break
            if (trailing > 0f && isHideable(card, laterKeys) && card.key != keepKey) {
                result += card.key
            }
            idx++
        }
        return PartialScrollResult(result, nextHint)
    }

    /**
     * Splits [cards] into rows of up to [perLine] items. When [anchorKey] is present in [cards],
     * items before it are collapsed into rows of [perLine] with the last row left sparse so
     * [anchorKey] and every card after it keep their original columns.
     */
    fun <T> gridRows(
        cards: List<T>,
        perLine: Int,
        anchorKey: String? = null,
        keyOf: (T) -> String,
    ): List<List<T>> {
        if (cards.isEmpty() || perLine <= 0) return emptyList()
        val splitIndex = anchorKey?.let { anchor -> cards.indexOfFirst { keyOf(it) == anchor } } ?: -1
        if (splitIndex <= 0) return cards.chunked(perLine)
        return cards.subList(0, splitIndex).chunked(perLine) + cards.subList(splitIndex, cards.size).chunked(perLine)
    }

    /**
     * Returns the first item's key of the grid row containing [index] (or null if [index] is out
     * of bounds), so sparse-row packing anchors always land on a true row boundary rather than
     * mid-row when a shorter card in a partially visible row scrolls off before its taller neighbors.
     */
    fun <T> gridRowStartKey(
        cards: List<T>,
        index: Int,
        perLine: Int,
        anchorKey: String? = null,
        keyOf: (T) -> String,
    ): String? {
        if (index < 0 || index >= cards.size || perLine <= 0) return null
        val rows = gridRows(cards, perLine, anchorKey, keyOf)
        var cursor = 0
        for (row in rows) {
            val end = cursor + row.size
            if (index < end) return keyOf(row.first())
            cursor = end
        }
        return null
    }

    /**
     * Target scroll offset after hiding scrolled-off items so the anchor card stays at the same
     * screen position, using its actual content-space displacement ([anchorPosBefore] -> [anchorPosAfter]).
     * Preserves intervening user scrolling ([scrollNow] != [scrollBefore]) while avoiding double
     * subtraction when [scrollNow] was only clamped by [maxScrollNow] shrinking below [scrollBefore].
     */
    fun scrollTargetPx(
        scrollBefore: Int,
        scrollNow: Int,
        maxScrollNow: Int,
        anchorPosBefore: Float,
        anchorPosAfter: Float,
    ): Int {
        val baseScroll = if (scrollNow < scrollBefore && maxScrollNow < scrollBefore) scrollBefore else scrollNow
        return (baseScroll - kotlin.math.round(anchorPosBefore - anchorPosAfter).toInt()).coerceAtLeast(0)
    }
}


