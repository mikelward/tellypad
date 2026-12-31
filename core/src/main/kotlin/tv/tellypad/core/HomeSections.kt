package tv.tellypad.core

import kotlinx.serialization.Serializable

/** A section on the Home screen. */
@Serializable
enum class HomeSection {
    CONTINUE_WATCHING,
    FOLLOWING,
    DOCK,
    APPS,

    /** Legacy value kept so saved layouts still read; merged into [FOLLOWING]. */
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
        (order.filter { it in ACTIVE_SECTIONS } + ACTIVE_SECTIONS).distinct()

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
        if (section in ALWAYS_SHOWN) return copy(hidden = hidden - ALWAYS_SHOWN)
        return copy(hidden = if (visible) hidden - section else hidden + section)
    }

    companion object {
        /** Active Home sections in default display order. */
        val ACTIVE_SECTIONS: List<HomeSection> = listOf(
            HomeSection.CONTINUE_WATCHING,
            HomeSection.FOLLOWING,
            HomeSection.DOCK,
            HomeSection.APPS,
        )

        /** Never hidden: [HomeSection.APPS], and those that are no longer sections of their own. */
        val ALWAYS_SHOWN: Set<HomeSection> = HomeSection.entries.toSet() - ACTIVE_SECTIONS + HomeSection.APPS
    }
}
