package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteButtonsTest {
    @Test
    fun `matches by keyCode when known, or scanCode when keyCode is unknown`() {
        val byKey = RemoteButton(keyCode = 183, scanCode = 398)
        assertTrue(byKey.isValid)
        assertTrue(byKey.matches(eventKeyCode = 183, eventScanCode = 0))
        assertFalse(byKey.matches(eventKeyCode = 184, eventScanCode = 398))

        val byScan = RemoteButton(keyCode = 0, scanCode = 240)
        assertTrue(byScan.isValid)
        assertTrue(byScan.matches(eventKeyCode = 0, eventScanCode = 240))
        assertFalse(byScan.matches(eventKeyCode = 0, eventScanCode = 241))
        assertFalse(byScan.matches(eventKeyCode = 0, eventScanCode = 0))

        val empty = RemoteButton(keyCode = 0, scanCode = 0)
        assertFalse(empty.isValid)
        assertFalse(empty.matches(eventKeyCode = 0, eventScanCode = 0))
    }

    @Test
    fun `rejects reserved and empty keys, accepts shortcut and scanCode keys`() {
        assertFalse(RemoteButtons.isAssignable(0, 0))
        assertFalse(RemoteButtons.isAssignable(3, 102)) // HOME
        assertFalse(RemoteButtons.isAssignable(4, 158)) // BACK
        assertFalse(RemoteButtons.isAssignable(23, 28)) // DPAD_CENTER
        assertFalse(RemoteButtons.isAssignable(24, 115)) // VOLUME_UP
        assertFalse(RemoteButtons.isAssignable(231, 0)) // VOICE_ASSIST

        assertTrue(RemoteButtons.isAssignable(183, 398)) // PROG_RED
        assertTrue(RemoteButtons.isAssignable(0, 240)) // unknown keyCode with scanCode
    }

    @Test
    fun `formats friendly labels for standard keys and scan codes`() {
        assertEquals("Red", RemoteButtons.label(RemoteButton(183), "KEYCODE_PROG_RED"))
        assertEquals("Bookmark", RemoteButtons.label(RemoteButton(174), "KEYCODE_BOOKMARK"))
        assertEquals("Button 1", RemoteButtons.label(RemoteButton(188), "KEYCODE_BUTTON_1"))
        assertEquals("F1", RemoteButtons.label(RemoteButton(131), "KEYCODE_F1"))
        assertEquals("TV media context menu", RemoteButtons.label(RemoteButton(257), "KEYCODE_TV_MEDIA_CONTEXT_MENU"))
        assertEquals("Button #240", RemoteButtons.label(RemoteButton(0, 240), "KEYCODE_UNKNOWN"))
        assertEquals("Button #300", RemoteButtons.label(RemoteButton(300, 0), null))
        assertEquals("", RemoteButtons.label(RemoteButton(0, 0), null))
    }

    @Test
    fun `nextProfile cycles through profiles and wraps around`() {
        val p1 = UserProfile(id = "p1", name = "Alex")
        val p2 = UserProfile(id = "p2", name = "Sam")
        val p3 = UserProfile(id = "p3", name = "Kid")
        assertEquals(null, Profiles.nextProfile(emptyList(), null))
        assertEquals(null, Profiles.nextProfile(listOf(p1), "p1"))
        assertEquals(p2, Profiles.nextProfile(listOf(p1, p2, p3), "p1"))
        assertEquals(p3, Profiles.nextProfile(listOf(p1, p2, p3), "p2"))
        assertEquals(p1, Profiles.nextProfile(listOf(p1, p2, p3), "p3"))
        assertEquals(p2, Profiles.nextProfile(listOf(p1, p2, p3), "missing"))
    }

    @Test
    fun `put, find, and remove manage button shortcuts cleanly`() {
        val red = RemoteButton(keyCode = 183, scanCode = 398)
        val custom = RemoteButton(keyCode = 0, scanCode = 240)
        var list = emptyList<ButtonShortcut>()

        list = RemoteButtons.put(list, ButtonShortcut(RemoteButton(0, 0), ButtonAction.CycleProfile))
        assertEquals(emptyList<ButtonShortcut>(), list)

        list = RemoteButtons.put(list, ButtonShortcut(red, ButtonAction.CycleProfile))
        list = RemoteButtons.put(list, ButtonShortcut(custom, ButtonAction.AddToWatchLater))
        assertEquals(ButtonAction.CycleProfile, RemoteButtons.find(list, 183, 0)?.press)
        assertEquals(ButtonAction.AddToWatchLater, RemoteButtons.find(list, 0, 240)?.press)

        // Replacing an existing button preserves its position.
        list = RemoteButtons.put(list, ButtonShortcut(red, press = ButtonAction.AddToWatchLater))
        assertEquals(2, list.size)
        assertEquals(ButtonAction.AddToWatchLater, list[0].press)

        // Updating press and hold independently keeps the entry until both are cleared.
        list = RemoteButtons.setAction(list, red, isHold = true, action = ButtonAction.CycleProfile)
        assertEquals(ButtonAction.AddToWatchLater, list[0].press)
        assertEquals(ButtonAction.CycleProfile, list[0].hold)

        list = RemoteButtons.setAction(list, red, isHold = false, action = null)
        assertEquals(null, list[0].press)
        assertEquals(ButtonAction.CycleProfile, list[0].hold)

        list = RemoteButtons.setAction(list, red, isHold = true, action = null)
        assertEquals(1, list.size)
        assertEquals(null, RemoteButtons.find(list, 183, 398))
    }

    @Test
    fun `legacy single-action ButtonShortcut JSON decodes as short press`() {
        val legacyJson = """{"button":{"keyCode":183,"scanCode":398},"action":{"type":"cycle_profile"}}"""
        val decoded = kotlinx.serialization.json.Json.decodeFromString(ButtonShortcut.serializer(), legacyJson)
        assertEquals(RemoteButton(183, 398), decoded.button)
        assertEquals(ButtonAction.CycleProfile, decoded.press)
        assertEquals(null, decoded.hold)
    }

    @Test
    fun `filterAppChoices preserves order when blank and fuzzy-matches app names and regions`() {
        val choices = listOf(
            AppChoice(TvApp("com.google.android.youtube.tv", "YouTube")),
            AppChoice(TvApp("com.plexapp.android", "Plex")),
            AppChoice(TvApp("com.netflix.ninja", "Netflix"), profileId = "uk", regionName = "London"),
            AppChoice(TvApp("com.netflix.ninja", "Netflix"), profileId = "us", regionName = "New York"),
        )
        assertEquals(choices, RemoteButtons.filterAppChoices("", choices))
        assertEquals(listOf("com.plexapp.android"), RemoteButtons.filterAppChoices("pl", choices).map { it.app.packageName })
        assertEquals(listOf("com.google.android.youtube.tv"), RemoteButtons.filterAppChoices("yt", choices).map { it.app.packageName })
        assertEquals(listOf("us"), RemoteButtons.filterAppChoices("netflix new york", choices).map { it.profileId })
    }

    @Test
    fun `preserveActiveSession keeps a mid-playback Watch later save through updates from the same session`() {
        val playing = WatchItem("com.netflix.ninja", "The Matrix", 300_000L, 7_200_000L, at = 1_000L)
        val saved = WatchLater.save(emptyList(), WatchLater.from(playing), nowMillis = 1_500L)

        // Same session pauses at 2_000L: preserveActiveSession advances savedAt so finishStarted won't clear it.
        val pausedSameSession = playing.copy(positionMillis = 320_000L, at = 2_000L)
        val preserved = WatchLater.preserveActiveSession(saved, pausedSameSession)
        val afterHome = WatchLater.finishStarted(preserved, listOf(pausedSameSession))
        assertFalse(afterHome.single().done)

        // A later session at 5_000L clears it normally.
        val resumedLater = playing.copy(positionMillis = 400_000L, at = 5_000L)
        val afterLaterStart = WatchLater.finishStarted(afterHome, listOf(resumedLater))
        assertTrue(afterLaterStart.single().done)
    }
}
