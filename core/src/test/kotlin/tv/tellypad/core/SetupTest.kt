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
                buttonsConnected = false,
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
                buttonsConnected = true,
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
                buttonsConnected = false,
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
                buttonsConnected = true,
                sharesWatching = true,
                setupBannerDismissed = false,
            ),
        )
    }

    @Test
    fun `warns when Home or mic button is enabled but accessibility service is unbound, even if setup was dismissed`() {
        assertEquals(
            SetupPrompt.REBIND_BUTTONS,
            Setup.banner(
                homeButton = true,
                micButton = false,
                buttonsAllowed = true,
                buttonsConnected = false,
                sharesWatching = true,
                setupBannerDismissed = true,
            ),
        )
        assertEquals(
            SetupPrompt.REBIND_BUTTONS,
            Setup.banner(
                homeButton = false,
                micButton = true,
                buttonsAllowed = false,
                buttonsConnected = false,
                sharesWatching = true,
                setupBannerDismissed = true,
            ),
        )
    }
}
