package tv.tellypad.core

/** What, if anything, Home should prompt the user to set up or repair. */
enum class SetupPrompt {
    /** The Home or mic button is on and allowed, but Android isn't running Tellypad's accessibility service. */
    REBIND_BUTTONS,
    /** Key setup steps (Home button or Continue watching) aren't on yet and the banner wasn't dismissed. */
    FINISH_SETUP,
}

/** Pure-Kotlin rules for the Home setup banner. */
object Setup {
    /**
     * [buttonsLost] is that Android was given time to start the accessibility service and didn't.
     * With the service not allowed, that's the user's choice, so there's nothing to warn about.
     */
    fun banner(
        homeButton: Boolean,
        micButton: Boolean,
        buttonsAllowed: Boolean,
        buttonsLost: Boolean,
        sharesWatching: Boolean,
        setupBannerDismissed: Boolean,
    ): SetupPrompt? = when {
        (homeButton || micButton) && buttonsAllowed && buttonsLost -> SetupPrompt.REBIND_BUTTONS
        !setupBannerDismissed && (!(homeButton && buttonsAllowed) || !sharesWatching) -> SetupPrompt.FINISH_SETUP
        else -> null
    }
}
