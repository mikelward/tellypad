package tv.tellypad.core

import kotlinx.serialization.Serializable
import kotlin.math.pow

/** An app the TV can open. [label] tells it apart from others with the same [name], its own. */
@Serializable
data class TvApp(val packageName: String, val label: String, val name: String = label)

/** How much an app has been opened from Tellypad: [score] as it stood at [at], fading since. */
@Serializable
data class Usage(val score: Double, val at: Long) {
    fun scoreAt(now: Long): Double = score * 0.5.pow((now - at).coerceAtLeast(0).toDouble() / HALF_LIFE_MILLIS)

    /** After opening the app once more at [now]. */
    fun opened(now: Long) = Usage(scoreAt(now) + 1, now)

    companion object {
        /** An app opened daily last month ranks level with one opened a few times this week. */
        const val HALF_LIFE_MILLIS = 14L * 24 * 60 * 60 * 1000
    }
}

/** How the apps outside the dock are ordered. */
@Serializable
enum class AppSort { MOST_USED, NAME }

/** What Home shows: the dock in the user's order, then every other app, by [AppSort]. */
data class HomeApps(val dock: List<TvApp>, val others: List<TvApp>)

object Home {
    const val DOCK_SIZE = 7

    /** Tellypad's own Live TV, among the apps. No app can have this package name: it has no dot. */
    const val LIVE_TV = "live-tv"

    /**
     * [savedDock] is null until the user changes the dock; until then it holds Live TV and the installed
     * streaming apps, in [Services] order. An app that's gone keeps its place in the saved dock
     * in case it comes back, but isn't shown; past [DOCK_SIZE], the rest are listed with the others.
     */
    fun arrange(apps: List<TvApp>, savedDock: List<String>?, usage: Map<String, Usage>, now: Long, sort: AppSort = AppSort.MOST_USED): HomeApps {
        val byPackage = apps.associateBy { it.packageName }
        val dock = (savedDock ?: defaultDock(byPackage.keys)).mapNotNull { byPackage[it] }.distinct().take(DOCK_SIZE)
        val inDock = dock.mapTo(HashSet()) { it.packageName }
        val byName = compareBy(String.CASE_INSENSITIVE_ORDER, TvApp::label)
        val order = when (sort) {
            AppSort.MOST_USED -> compareByDescending<TvApp> { usage[it.packageName]?.scoreAt(now) ?: 0.0 }.then(byName)
            AppSort.NAME -> byName
        }
        val others = apps.filter { it.packageName !in inDock }.sortedWith(order)
        return HomeApps(dock, others)
    }

    fun defaultDock(installed: Set<String>): List<String> =
        (listOf(LIVE_TV).filter { it in installed } + Services.all.mapNotNull { service -> service.packages.firstOrNull { it in installed } })
            .take(DOCK_SIZE)

    /** [dock] with [packageName] at its end, or null if every one of the [DOCK_SIZE] places is [shown]. */
    fun addToDock(dock: List<String>, shown: Set<String>, packageName: String): List<String>? = when {
        packageName in dock -> dock
        dock.count { it in shown } >= DOCK_SIZE -> null
        else -> dock + packageName
    }

    /** [dock] with [packageName] moved past its neighbor among the apps [shown]; -1 is left, 1 right. */
    fun moveInDock(dock: List<String>, shown: Set<String>, packageName: String, by: Int): List<String> {
        val visible = dock.filter { it in shown }
        val neighbor = visible.getOrNull(visible.indexOf(packageName) + by)
        if (packageName !in visible || neighbor == null) return dock
        return dock.map { if (it == packageName) neighbor else if (it == neighbor) packageName else it }
    }
}
