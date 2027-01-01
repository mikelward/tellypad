package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetupTest {
    @Test
    fun `shows finish setup banner on a fresh install until configured or dismissed`() {
        assertEquals(
            SetupPrompt.FINISH_SETUP,
            Setup.banner(
                homeButton = false,
                micButton = false,
                buttonsAllowed = false,
                buttonsLost = false,
                sharesWatching = false,
                setupBannerDismissed = false,
            ),
        )
        // Still shows if accessibility was granted via setup script, until Home button is turned on.
        assertEquals(
            SetupPrompt.FINISH_SETUP,
            Setup.banner(
                homeButton = false,
                micButton = false,
                buttonsAllowed = true,
                buttonsLost = false,
                sharesWatching = true,
                setupBannerDismissed = false,
            ),
        )
        // Dismissing hides FINISH_SETUP.
        assertNull(
            Setup.banner(
                homeButton = false,
                micButton = false,
                buttonsAllowed = false,
                buttonsLost = false,
                sharesWatching = false,
                setupBannerDismissed = true,
            ),
        )
        // Everything configured and connected needs no banner.
        assertNull(
            Setup.banner(
                homeButton = true,
                micButton = false,
                buttonsAllowed = true,
                buttonsLost = false,
                sharesWatching = true,
                setupBannerDismissed = false,
            ),
        )
    }

    @Test
    fun `warns when Android isn't running the service for a button that's on, even if setup was dismissed`() {
        for ((home, mic) in listOf(true to false, false to true)) {
            assertEquals(SetupPrompt.REBIND_BUTTONS, banner(home, mic, allowed = true, lost = true))
        }
        assertEquals(
            SetupPrompt.REBIND_BUTTONS,
            Setup.banner(
                homeButton = false,
                micButton = false,
                buttonsAllowed = true,
                buttonsLost = true,
                sharesWatching = true,
                setupBannerDismissed = true,
                buttonShortcuts = true,
            ),
        )
        assertNull(banner(home = false, mic = false, allowed = true, lost = true))
    }

    @Test
    fun `turning the service off on purpose isn't warned about`() {
        assertNull(banner(home = true, mic = false, allowed = false, lost = true))
    }

    @Test
    fun `lists only missing runtime permissions including Tellyport when installed`() {
        assertEquals(
            listOf(
                Setup.PERMISSION_WATCHING,
                Setup.PERMISSION_BLUETOOTH,
                Setup.PERMISSION_VOICE,
                "tv.tellyport.permission.OPEN_APPS",
            ),
            Setup.missingRuntimePermissions(
                sharesWatching = false,
                showsBattery = false,
                usesVoice = false,
                tellyportPermission = "tv.tellyport.permission.OPEN_APPS",
                tellyportAllowed = false,
            ),
        )
        assertEquals(
            listOf(Setup.PERMISSION_VOICE),
            Setup.missingRuntimePermissions(
                sharesWatching = true,
                showsBattery = true,
                usesVoice = false,
                tellyportPermission = "tv.tellyport.permission.OPEN_APPS",
                tellyportAllowed = true,
            ),
        )
        assertEquals(
            emptyList<String>(),
            Setup.missingRuntimePermissions(
                sharesWatching = true,
                showsBattery = true,
                usesVoice = true,
                tellyportPermission = null,
                tellyportAllowed = false,
            ),
        )
    }

    @Test
    fun `picks recovery hint when returning from TV settings with access still off`() {
        assertNull(Setup.accessStillOffHint(null, allowed = false, fromGithub = false))
        assertNull(Setup.accessStillOffHint(SetupAccess.ACCESSIBILITY, allowed = true, fromGithub = true))
        assertEquals(
            SetupHint.ACCESSIBILITY_STILL_OFF,
            Setup.accessStillOffHint(SetupAccess.ACCESSIBILITY, allowed = false, fromGithub = false),
        )
        assertEquals(
            SetupHint.ACCESSIBILITY_STILL_OFF_SIDELOAD,
            Setup.accessStillOffHint(SetupAccess.ACCESSIBILITY, allowed = false, fromGithub = true),
        )
        assertEquals(
            SetupHint.NOTIFICATION_STILL_OFF,
            Setup.accessStillOffHint(SetupAccess.NOTIFICATION, allowed = false, fromGithub = false),
        )
        assertEquals(
            SetupHint.NOTIFICATION_STILL_OFF_SIDELOAD,
            Setup.accessStillOffHint(SetupAccess.NOTIFICATION, allowed = false, fromGithub = true),
        )
    }

    @Test
    fun `advances focus to the first unfinished step or falls back to Done`() {
        assertEquals(0, Setup.nextFocusIndex(listOf(false, false, true), fallback = 3))
        assertEquals(2, Setup.nextFocusIndex(listOf(true, true, false), fallback = 3))
        assertEquals(3, Setup.nextFocusIndex(listOf(true, true, true), fallback = 3))
    }

    @Test
    fun `counts remaining essential and optional setup steps`() {
        val initial = Setup.progress(
            essentialsDone = listOf(false, false, true, false),
            optionalsDone = listOf(false, true, false, false, false),
        )
        assertEquals(3, initial.essentialLeft)
        assertEquals(4, initial.optionalLeft)
        assertEquals(false, initial.isFinished)

        val done = Setup.progress(
            essentialsDone = listOf(true, true),
            optionalsDone = listOf(true, true),
        )
        assertEquals(0, done.essentialLeft)
        assertEquals(0, done.optionalLeft)
        assertEquals(true, done.isFinished)
    }

    private fun banner(home: Boolean, mic: Boolean, allowed: Boolean, lost: Boolean) = Setup.banner(
        homeButton = home,
        micButton = mic,
        buttonsAllowed = allowed,
        buttonsLost = lost,
        sharesWatching = true,
        setupBannerDismissed = true,
    )
}
