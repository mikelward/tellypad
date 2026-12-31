package tv.tellypad.core

import kotlinx.serialization.Serializable

/** A section on the Home screen. */
@Serializable
enum class HomeSection {
    CONTINUE_WATCHING,
    FOLLOWING,
    DOCK,
    APPS,

    /**
     * What's been saved for later. Its place and whether it's hidden stay on this TV: an older
     * version can't read synced settings that name a section it doesn't know.
     */
    WATCH_LATER,

    /** Legacy value kept for JSON backwards compatibility; merged into [FOLLOWING]. */
    RECOMMENDATIONS,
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
        (order.filter { it != HomeSection.RECOMMENDATIONS }.distinct() + (ACTIVE_SECTIONS - HomeSection.WATCH_LATER)).distinct()
            .let { if (HomeSection.WATCH_LATER in it) it else withWatchLater(it, before = HomeSection.DOCK) }

    /** The sections to show on Home, in order. */
    val visible: List<HomeSection> = normalizedOrder.filter { it == HomeSection.APPS || it !in hidden }

    fun isVisible(section: HomeSection): Boolean = section == HomeSection.APPS || section !in hidden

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
    fun setVisible(section: HomeSection, visible: Boolean): HomeLayout {
        if (section == HomeSection.APPS || section == HomeSection.RECOMMENDATIONS) {
            return copy(hidden = hidden - setOf(HomeSection.APPS, HomeSection.RECOMMENDATIONS))
        }
        return copy(hidden = if (visible) hidden - section else hidden + section)
    }

    /** This layout with the order and hidden sections from another TV, keeping Watch later as it is here. */
    fun withSynced(order: List<HomeSection>?, hidden: Set<HomeSection>?): HomeLayout {
        val here = normalizedOrder
        val before = here.getOrNull(here.indexOf(HomeSection.WATCH_LATER) + 1)
        return HomeLayout(
            order = order?.let { withWatchLater(HomeLayout(it).normalizedOrder - HomeSection.WATCH_LATER, before) } ?: this.order,
            hidden = hidden?.let { (it - HomeSection.WATCH_LATER) + (this.hidden intersect setOf(HomeSection.WATCH_LATER)) } ?: this.hidden,
        )
    }

    companion object {
        /** [sections] with Watch later put in above [before], or last if that's null. */
        private fun withWatchLater(sections: List<HomeSection>, before: HomeSection?): List<HomeSection> =
            sections.toMutableList().apply { add(indexOf(before).takeIf { it >= 0 } ?: size, HomeSection.WATCH_LATER) }

        /** Active Home sections in default display order. */
        val ACTIVE_SECTIONS: List<HomeSection> = listOf(
            HomeSection.CONTINUE_WATCHING,
            HomeSection.FOLLOWING,
            HomeSection.WATCH_LATER,
            HomeSection.DOCK,
            HomeSection.APPS,
        )

        /** The sections other TVs hear about. */
        val SYNCED_SECTIONS: List<HomeSection> = ACTIVE_SECTIONS - HomeSection.WATCH_LATER
    }
}
