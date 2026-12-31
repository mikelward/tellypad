package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSectionsTest {
    private val kinds = HomeLayout.KINDS.toSet()

    @Test
    fun `sections can be moved and hidden, except Apps`() {
        val layout = HomeLayout()
        assertEquals(
            listOf(
                HomeSection.CONTINUE_WATCHING, HomeSection.VIDEOS, HomeSection.SHOWS, HomeSection.SPORTS,
                HomeSection.MOVIES, HomeSection.OTHER, HomeSection.DOCK, HomeSection.APPS,
            ),
            layout.visible,
        )
        val moved = layout.move(HomeSection.SPORTS, -1).setVisible(HomeSection.SHOWS, false).setVisible(HomeSection.APPS, false)
        assertEquals(
            listOf(
                HomeSection.CONTINUE_WATCHING, HomeSection.VIDEOS, HomeSection.SPORTS,
                HomeSection.MOVIES, HomeSection.OTHER, HomeSection.DOCK, HomeSection.APPS,
            ),
            moved.visible,
        )
        assertTrue(moved.isVisible(HomeSection.APPS))
        assertFalse(moved.isVisible(HomeSection.SHOWS))
    }

    @Test
    fun `a layout saved with Up next has the rows that replaced it in its place, hidden if it was`() {
        val order = listOf(HomeSection.DOCK, HomeSection.WATCH_LATER, HomeSection.FOLLOWING, HomeSection.RECOMMENDATIONS, HomeSection.CONTINUE_WATCHING, HomeSection.APPS)
        val shown = HomeLayout(order, setOf(HomeSection.WATCH_LATER, HomeSection.RECOMMENDATIONS))
        assertEquals(listOf(HomeSection.DOCK) + HomeLayout.KINDS + HomeSection.CONTINUE_WATCHING + HomeSection.APPS, shown.visible)
        val hidden = HomeLayout(order, setOf(HomeSection.FOLLOWING))
        assertEquals(listOf(HomeSection.DOCK, HomeSection.CONTINUE_WATCHING, HomeSection.APPS), hidden.visible)
        // One can then be shown without the others.
        assertEquals(kinds - HomeSection.SHOWS, hidden.setVisible(HomeSection.SHOWS, true).hidden)
    }

    @Test
    fun `other TVs hear only of sections that older versions know`() {
        val layout = HomeLayout().move(HomeSection.DOCK, -3).setVisible(HomeSection.SHOWS, false)
        val sent = SettingsBundle.encodeCompact(SettingsBundle(homeOrder = layout.order, hiddenSections = layout.hidden))
        HomeLayout.KINDS.forEach { assertFalse("\"$it\"" in sent) }
        assertEquals(listOf(HomeSection.CONTINUE_WATCHING, HomeSection.FOLLOWING, HomeSection.DOCK, HomeSection.APPS), layout.synced().order)
        assertEquals(emptySet<HomeSection>(), layout.synced().hidden)
        assertEquals(setOf(HomeSection.FOLLOWING), HomeLayout(hidden = kinds).synced().hidden)
    }

    @Test
    fun `a layout from another TV keeps this one's order of rows, and which of them are hidden`() {
        val here = HomeLayout().move(HomeSection.MOVIES, -3).setVisible(HomeSection.OTHER, false)
        assertEquals(here, here.withSynced(here.synced().order, here.synced().hidden))
        assertEquals(here, here.withSynced(null, null))

        val dockFirst = here.withSynced(
            listOf(HomeSection.DOCK, HomeSection.CONTINUE_WATCHING, HomeSection.FOLLOWING, HomeSection.APPS),
            setOf(HomeSection.CONTINUE_WATCHING),
        )
        assertEquals(listOf(HomeSection.DOCK, HomeSection.MOVIES, HomeSection.VIDEOS, HomeSection.SHOWS, HomeSection.SPORTS, HomeSection.APPS), dockFirst.visible)

        val allHidden = here.withSynced(null, setOf(HomeSection.FOLLOWING))
        assertEquals(kinds, allHidden.hidden)
        assertEquals(emptySet<HomeSection>(), allHidden.withSynced(null, emptySet()).hidden)
    }
}
