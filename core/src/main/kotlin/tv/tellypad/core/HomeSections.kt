package tv.tellypad.core

import kotlinx.serialization.Serializable

/** A section on the Home screen. */
@Serializable
enum class HomeSection {
    CONTINUE_WATCHING,

    /** Up next, before it was split into [HomeLayout.KINDS]. Saved and synced layouts still have it. */
    FOLLOWING,
    DOCK,
    APPS,

    /** Legacy value kept so saved layouts still read; merged into [FOLLOWING]. */
    WATCH_LATER,

    /** Legacy value kept for JSON backwards compatibility; merged into [FOLLOWING]. */
    RECOMMENDATIONS,

    VIDEOS,
    SHOWS,
    SPORTS,
    MOVIES,

    /** What isn't known to be any of those. */
    OTHER,
}

/**
 * The order and visibility of sections on Home. [HomeSection.APPS] is always shown so the user
 * can always reach their apps and settings.
 */
data class HomeLayout(
    val order: List<HomeSection> = ACTIVE_SECTIONS,
    val hidden: Set<HomeSection> = emptySet(),
) {
    /** Every active section once, in the user's order, filling in any missing ones in default order. */
    val normalizedOrder: List<HomeSection> =
        (order.flatMap { if (it == HomeSection.FOLLOWING) KINDS - order.toSet() else listOf(it) }.filter { it in ACTIVE_SECTIONS } + ACTIVE_SECTIONS).distinct()

    /** The active sections that are hidden. */
    val normalizedHidden: Set<HomeSection> =
        (if (HomeSection.FOLLOWING in hidden) hidden + KINDS else hidden) intersect (ACTIVE_SECTIONS - HomeSection.APPS).toSet()

    /** The sections to show on Home, in order. */
    val visible: List<HomeSection> = normalizedOrder.filter(::isVisible)

    fun isVisible(section: HomeSection): Boolean = section !in normalizedHidden

    /** Moves [section] up ([by] = -1) or down ([by] = 1). */
    fun move(section: HomeSection, by: Int): HomeLayout {
        val list = normalizedOrder.toMutableList()
        val index = list.indexOf(section)
        val target = (index + by).coerceIn(0, list.lastIndex)
        if (index < 0 || index == target) return this
        list.removeAt(index)
        list.add(target, section)
        return copy(order = list)
    }

    /** Shows or hides [section]. [HomeSection.APPS] cannot be hidden. */
    fun setVisible(section: HomeSection, visible: Boolean): HomeLayout =
        HomeLayout(order, HomeLayout(hidden = if (visible) normalizedHidden - section else normalizedHidden + section).normalizedHidden)

    /**
     * This layout as other TVs hear of it, with [KINDS] as the one section they used to be: an older
     * version can't read synced settings that name a section it doesn't know.
     */
    fun synced(): HomeLayout = HomeLayout(
        order = normalizedOrder.map { if (it in KINDS) HomeSection.FOLLOWING else it }.distinct(),
        hidden = (normalizedHidden - KINDS) + if (normalizedHidden.containsAll(KINDS)) setOf(HomeSection.FOLLOWING) else emptySet(),
    )

    /** This layout with what another TV sent, keeping what [synced] leaves out as it is here. */
    fun withSynced(order: List<HomeSection>?, hidden: Set<HomeSection>?): HomeLayout {
        val here = synced()
        val sentOrder = order?.let { HomeLayout(it).synced().order }
        val sentHidden = hidden?.let { HomeLayout(hidden = it).synced().hidden }
        val kinds = normalizedOrder.filter { it in KINDS }
        return HomeLayout(
            order = if (sentOrder == null || sentOrder == here.order) {
                this.order
            } else {
                sentOrder.flatMap { if (it == HomeSection.FOLLOWING) kinds else listOf(it) }
            },
            hidden = when {
                sentHidden == null -> this.hidden
                HomeSection.FOLLOWING in sentHidden -> HomeLayout(hidden = sentHidden).normalizedHidden
                HomeSection.FOLLOWING in here.hidden -> sentHidden
                else -> sentHidden + (normalizedHidden intersect KINDS.toSet())
            },
        )
    }

    companion object {
        /** The rows of what to watch next, one for each kind of thing. */
        val KINDS: List<HomeSection> = listOf(
            HomeSection.VIDEOS,
            HomeSection.SHOWS,
            HomeSection.SPORTS,
            HomeSection.MOVIES,
            HomeSection.OTHER,
        )

        /** Active Home sections in default display order. */
        val ACTIVE_SECTIONS: List<HomeSection> =
            listOf(HomeSection.CONTINUE_WATCHING) + KINDS + listOf(HomeSection.DOCK, HomeSection.APPS)

        /** [ACTIVE_SECTIONS] as they sync. */
        val SYNCED_SECTIONS: List<HomeSection> = HomeLayout().synced().order
    }
}
