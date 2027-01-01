package tv.tellypad.core

/** What, if anything, Home should prompt the user to set up or repair. */
enum class SetupPrompt {
    /** The Home or mic button is on and allowed, but Android isn't running Tellypad's accessibility service. */
    REBIND_BUTTONS,
    /** Key setup steps (Home button or Continue watching) aren't on yet and the banner wasn't dismissed. */
    FINISH_SETUP,
}

/** Special TV settings page Tellypad sent the user to during setup. */
enum class SetupAccess { ACCESSIBILITY, NOTIFICATION }

/** Guidance shown when the user returns from TV Settings and access is still off. */
enum class SetupHint {
    ACCESSIBILITY_STILL_OFF,
    ACCESSIBILITY_STILL_OFF_SIDELOAD,
    NOTIFICATION_STILL_OFF,
    NOTIFICATION_STILL_OFF_SIDELOAD,
}

/** Pure-Kotlin rules for the Home setup banner and Setup checklist. */
object Setup {
    const val PERMISSION_WATCHING = "android.permission.READ_TV_LISTINGS"
    const val PERMISSION_BLUETOOTH = "android.permission.BLUETOOTH_CONNECT"
    const val PERMISSION_VOICE = "android.permission.RECORD_AUDIO"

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
        buttonShortcuts: Boolean = false,
    ): SetupPrompt? = when {
        (homeButton || micButton || buttonShortcuts) && buttonsAllowed && buttonsLost -> SetupPrompt.REBIND_BUTTONS
        !setupBannerDismissed && (!(homeButton && buttonsAllowed) || !sharesWatching) -> SetupPrompt.FINISH_SETUP
        else -> null
    }

    /** Runtime permissions still not granted, in the order Android should prompt for them. */
    fun missingRuntimePermissions(
        sharesWatching: Boolean,
        showsBattery: Boolean,
        usesVoice: Boolean,
        tellyportPermission: String? = null,
        tellyportAllowed: Boolean = false,
    ): List<String> = buildList {
        if (!sharesWatching) add(PERMISSION_WATCHING)
        if (!showsBattery) add(PERMISSION_BLUETOOTH)
        if (!usesVoice) add(PERMISSION_VOICE)
        if (tellyportPermission != null && !tellyportAllowed) add(tellyportPermission)
    }

    /** Guidance when returning from TV Settings with access still off; GitHub builds also note possible sideload blocking. */
    fun accessStillOffHint(pending: SetupAccess?, allowed: Boolean, fromGithub: Boolean): SetupHint? {
        if (pending == null || allowed) return null
        return when (pending) {
            SetupAccess.ACCESSIBILITY -> if (fromGithub) SetupHint.ACCESSIBILITY_STILL_OFF_SIDELOAD else SetupHint.ACCESSIBILITY_STILL_OFF
            SetupAccess.NOTIFICATION -> if (fromGithub) SetupHint.NOTIFICATION_STILL_OFF_SIDELOAD else SetupHint.NOTIFICATION_STILL_OFF
        }
    }

    /** First unfinished setup step, or [fallback] (such as Done) once every step is complete. */
    fun nextFocusIndex(completed: List<Boolean>, fallback: Int): Int =
        completed.indexOfFirst { !it }.takeIf { it >= 0 } ?: fallback

    /** Counts how many essential and optional setup steps remain. */
    fun progress(
        essentialsDone: List<Boolean>,
        optionalsDone: List<Boolean>,
    ): SetupProgress = SetupProgress(
        essentialLeft = essentialsDone.count { !it },
        optionalLeft = optionalsDone.count { !it },
    )
}

/** Remaining setup steps, split into essential (permissions/Home button) and optional add-ons. */
data class SetupProgress(
    val essentialLeft: Int,
    val optionalLeft: Int,
) {
    val isFinished: Boolean get() = essentialLeft == 0 && optionalLeft == 0
}
