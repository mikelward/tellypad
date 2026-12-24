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
        assertNull(banner(home = false, mic = false, allowed = true, lost = true))
    }

    @Test
    fun `turning the service off on purpose isn't warned about`() {
        assertNull(banner(home = true, mic = false, allowed = false, lost = true))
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
