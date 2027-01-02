package tv.tellypad.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A remapped physical remote button, matched by Android [keyCode] when standard or by hardware
 * [scanCode] when the remote sends `KEYCODE_UNKNOWN` (0).
 */
@Serializable
data class RemoteButton(
    val keyCode: Int = 0,
    val scanCode: Int = 0,
) {
    /** True when either a standard key code or a hardware scan code is recorded. */
    val isValid: Boolean get() = keyCode > 0 || scanCode > 0

    /** True when an incoming key event matches this assigned button. */
    fun matches(eventKeyCode: Int, eventScanCode: Int): Boolean = when {
        !isValid -> false
        keyCode > 0 -> eventKeyCode == keyCode
        else -> eventScanCode > 0 && eventScanCode == scanCode
    }

    /** True when [other] refers to the same physical remote button. */
    fun sameAs(other: RemoteButton): Boolean = matches(other.keyCode, other.scanCode)
}

/** What a remapped remote button does when pressed or held from any screen. */
@Serializable
sealed interface ButtonAction {
    /** Cycles to the next household profile on this TV (or opens Profiles settings if only one exists). */
    @Serializable
    @SerialName("cycle_profile")
    data object CycleProfile : ButtonAction

    /** Adds the focused item on Home, or what's currently playing in another app, to Watch later. */
    @Serializable
    @SerialName("add_to_watch_later")
    data object AddToWatchLater : ButtonAction

    /** Opens an installed app (or Tellypad's built-in Live TV), optionally in a specific Tellyport [profileId]. */
    @Serializable
    @SerialName("open_app")
    data class OpenApp(
        val packageName: String,
        val profileId: String? = null,
    ) : ButtonAction
}

/** One remapped remote button and the actions it runs on short [press] and press-and-[hold]. */
@Serializable
data class ButtonShortcut(
    val button: RemoteButton,
    /** Action on short press (serialized as `action` for backward compatibility with single-action shortcuts). */
    @SerialName("action") val press: ButtonAction? = null,
    /** Optional action on press-and-hold. */
    val hold: ButtonAction? = null,
) {
    val hasAnyAction: Boolean get() = press != null || hold != null
}

/** One selectable app (or specific Tellyport region of an app) in the button-shortcut app picker. */
data class AppChoice(
    val app: TvApp,
    val profileId: String? = null,
    val regionName: String? = null,
    val regionBadge: String? = null,
) {
    val key: String get() = if (profileId == null) app.packageName else "${app.packageName}#$profileId"
}

/** Pure-Kotlin rules, lookup, app filtering, and friendly labels for remappable remote buttons. */
object RemoteButtons {
    /**
     * Navigation, Home, Back, Power, Volume, and Mic keys that must never be remapped to avoid
     * trapping the user or breaking core TV controls.
     */
    val RESERVED_KEYCODES: Set<Int> = setOf(
        3,   // KEYCODE_HOME
        4,   // KEYCODE_BACK
        19,  // KEYCODE_DPAD_UP
        20,  // KEYCODE_DPAD_DOWN
        21,  // KEYCODE_DPAD_LEFT
        22,  // KEYCODE_DPAD_RIGHT
        23,  // KEYCODE_DPAD_CENTER
        24,  // KEYCODE_VOLUME_UP
        25,  // KEYCODE_VOLUME_DOWN
        26,  // KEYCODE_POWER
        66,  // KEYCODE_ENTER
        84,  // KEYCODE_SEARCH
        91,  // KEYCODE_MUTE
        111, // KEYCODE_ESCAPE
        160, // KEYCODE_NUMPAD_ENTER
        164, // KEYCODE_VOLUME_MUTE
        219, // KEYCODE_ASSIST
        223, // KEYCODE_SLEEP
        224, // KEYCODE_WAKEUP
        231, // KEYCODE_VOICE_ASSIST
    )

    private val KNOWN_KEYCODES: Map<Int, String> = mapOf(
        82 to "Menu",
        85 to "Play / Pause",
        165 to "Info",
        166 to "Channel up",
        167 to "Channel down",
        172 to "Guide",
        174 to "Bookmark",
        176 to "Settings",
        178 to "Input",
        183 to "Red",
        184 to "Green",
        185 to "Yellow",
        186 to "Blue",
    ) + (1..16).associate { n -> (187 + n) to "Button $n" }

    private val FRIENDLY_NAMES: Map<String, String> = mapOf(
        "PROG_RED" to "Red",
        "PROG_GREEN" to "Green",
        "PROG_YELLOW" to "Yellow",
        "PROG_BLUE" to "Blue",
        "BOOKMARK" to "Bookmark",
        "TV_INPUT" to "Input",
        "GUIDE" to "Guide",
        "INFO" to "Info",
        "MENU" to "Menu",
        "SETTINGS" to "Settings",
        "MEDIA_PLAY_PAUSE" to "Play / Pause",
        "CHANNEL_UP" to "Channel up",
        "CHANNEL_DOWN" to "Channel down",
    )

    private val UPPERCASE_WORDS: Set<String> = setOf("TV", "AV", "HDMI", "DVR", "VOD", "STB", "AVR")

    fun isReserved(keyCode: Int): Boolean = keyCode in RESERVED_KEYCODES

    fun isAssignable(keyCode: Int, scanCode: Int): Boolean =
        (keyCode > 0 || scanCode > 0) && !isReserved(keyCode)

    /** Returns the shortcut assigned to an incoming key event, or null. */
    fun find(shortcuts: List<ButtonShortcut>, keyCode: Int, scanCode: Int): ButtonShortcut? =
        shortcuts.firstOrNull { it.hasAnyAction && it.button.matches(keyCode, scanCode) }

    /** Adds or replaces the shortcut for [shortcut.button], removing it if neither press nor hold is set. */
    fun put(shortcuts: List<ButtonShortcut>, shortcut: ButtonShortcut): List<ButtonShortcut> {
        if (!shortcut.button.isValid) return shortcuts
        if (!shortcut.hasAnyAction) return remove(shortcuts, shortcut.button)
        val index = shortcuts.indexOfFirst { it.button.sameAs(shortcut.button) }
        return if (index >= 0) {
            shortcuts.toMutableList().apply { this[index] = shortcut }
        } else {
            shortcuts + shortcut
        }
    }

    /** Updates either the short-press or press-and-hold action for [button], removing the entry when both are null. */
    fun setAction(
        shortcuts: List<ButtonShortcut>,
        button: RemoteButton,
        isHold: Boolean,
        action: ButtonAction?,
    ): List<ButtonShortcut> {
        if (!button.isValid) return shortcuts
        val current = shortcuts.firstOrNull { it.button.sameAs(button) } ?: ButtonShortcut(button)
        val updated = if (isHold) current.copy(hold = action) else current.copy(press = action)
        return put(shortcuts, updated)
    }

    /** Removes any shortcut assigned to [button]. */
    fun remove(shortcuts: List<ButtonShortcut>, button: RemoteButton): List<ButtonShortcut> =
        shortcuts.filterNot { it.button.sameAs(button) }

    /** Filters and ranks [choices] with Tellypad's fuzzy app matcher, preserving input order when [query] is blank. */
    fun filterAppChoices(query: String, choices: List<AppChoice>): List<AppChoice> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return choices
        return choices.mapIndexedNotNull { index, choice ->
            val appMatch = Search.matchApp(trimmed, choice.app)
            val regionMatch = choice.regionName?.let { Search.match(trimmed, "${choice.app.label} $it") }
            val best = listOfNotNull(appMatch, regionMatch).minByOrNull { it.ordinal } ?: return@mapIndexedNotNull null
            Triple(best.ordinal, index, choice)
        }.sortedWith(compareBy<Triple<Int, Int, AppChoice>>({ it.first }, { it.second })).map { it.third }
    }

    /** Human-readable label for a recorded [button], using Android's `KeyEvent.keyCodeToString` when known. */
    fun label(button: RemoteButton, androidKeyName: String? = null): String {
        KNOWN_KEYCODES[button.keyCode]?.let { return it }
        val raw = androidKeyName?.trim().orEmpty()
        if (button.keyCode > 0 && raw.startsWith("KEYCODE_") && raw != "KEYCODE_UNKNOWN") {
            val stem = raw.removePrefix("KEYCODE_")
            FRIENDLY_NAMES[stem]?.let { return it }
            val parts = stem.split('_').filter { it.isNotEmpty() }
            if (parts.isNotEmpty()) {
                return parts.mapIndexed { index, word ->
                    when {
                        word in UPPERCASE_WORDS -> word
                        word.length <= 3 && word.first().isLetter() && word.drop(1).all { it.isDigit() } -> word.uppercase()
                        index == 0 -> word.lowercase().replaceFirstChar { it.uppercase() }
                        else -> word.lowercase()
                    }
                }.joinToString(" ")
            }
        }
        return when {
            button.scanCode > 0 -> "Button #${button.scanCode}"
            button.keyCode > 0 -> "Button #${button.keyCode}"
            else -> ""
        }
    }
}
