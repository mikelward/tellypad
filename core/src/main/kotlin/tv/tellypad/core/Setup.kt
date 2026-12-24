package tv.tellypad.core

/** What, if anything, Home should prompt the user to set up or repair. */
enum class SetupPrompt {
    /** The user turned the Home or mic button on, but Android unbound Tellypad's accessibility service. */
    REBIND_BUTTONS,
    /** Key setup steps (Home button or Continue watching) aren't on yet and the banner wasn't dismissed. */
    FINISH_SETUP,
}

/** Pure-Kotlin rules for the Home setup banner. */
object Setup {
    fun banner(
        homeButton: Boolean,
        micButton: Boolean,
        buttonsAllowed: Boolean,
        buttonsConnected: Boolean,
        sharesWatching: Boolean,
        setupBannerDismissed: Boolean,
    ): SetupPrompt? = when {
        (homeButton || micButton) && (!buttonsAllowed || !buttonsConnected) -> SetupPrompt.REBIND_BUTTONS
        !setupBannerDismissed && (!(homeButton && buttonsAllowed) || !sharesWatching) -> SetupPrompt.FINISH_SETUP
        else -> null
    }
}
