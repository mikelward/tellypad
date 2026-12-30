package tv.tellypad.core

import kotlinx.serialization.Serializable

/** A section on the Home screen. */
@Serializable
enum class HomeSection {
    CONTINUE_WATCHING,
    DOCK,
    FOLLOWING,
    RECOMMENDATIONS,
    APPS,
}

/**
 * The order and visibility of sections on Home. [HomeSection.APPS] is always shown so the user
 * can always reach their apps and settings.
 */
data class HomeLayout(
    val order: List<HomeSection> = HomeSection.entries,
    val hidden: Set<HomeSection> = emptySet(),
) {
    /** Every section once, in the user's order, filling in any missing ones in default order. */
    val normalizedOrder: List<HomeSection> = (order.distinct() + HomeSection.entries).distinct()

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
        if (section == HomeSection.APPS) return copy(hidden = hidden - HomeSection.APPS)
        return copy(hidden = if (visible) hidden - section else hidden + section)
    }
}
