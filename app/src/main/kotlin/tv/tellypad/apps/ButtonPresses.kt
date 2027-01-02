package tv.tellypad.apps

import android.view.KeyEvent
import tv.tellypad.core.ButtonAction
import tv.tellypad.core.ButtonShortcut
import tv.tellypad.core.RemoteButtons

/** What the Home, mic, and assigned shortcut buttons do. Told every button press, it takes only those when on. */
internal class ButtonPresses(
    private val actions: Actions,
    /** Runs something after a while, giving a way to call it off. */
    private val later: (millis: Long, () -> Unit) -> (() -> Unit),
    private val now: () -> Long,
) {
    interface Actions {
        fun openHome()
        fun openTvSettings()
        fun openVoiceSearch()
        fun cycleProfile() {}
        fun addToWatchLater() {}
        fun openApp(packageName: String, profileId: String? = null) {}
    }

    /** Off until the saved settings are read, so a button then does what it always did. */
    var homeOn = false
    var micOn = false
    var shortcuts: List<ButtonShortcut> = emptyList()

    /** Set while Settings is waiting for the user to press a remote button to assign. */
    var capture: ((keyCode: Int, scanCode: Int) -> Boolean)? = null

    /** True after the user asked for Google's home screen, until they're back in Tellypad. */
    var visitingGoogle = false

    private val taken = mutableSetOf<Int>()
    private val pendingHolds = mutableMapOf<Int, () -> Unit>()
    private val pendingShortcuts = mutableMapOf<Int, ButtonShortcut>()
    private val heldTokens = mutableSetOf<Int>()
    private var stopWaiting: (() -> Unit)? = null
    private var held = false
    private var lastBroughtUp: Long? = null

    /** True if the press was Tellypad's, and nothing else should act on it. */
    fun key(event: KeyEvent): Boolean {
        val code = event.keyCode
        val scan = event.scanCode
        val token = keyToken(code, scan)
        if (event.action == KeyEvent.ACTION_UP) {
            // Whatever was taken going down is taken coming up, even if the setting changed between.
            if (token == 0 || !taken.remove(token)) return false
            if (code == KeyEvent.KEYCODE_HOME) {
                stopWaiting?.invoke()
                stopWaiting = null
                if (!held && !event.isCanceled) actions.openHome()
                return true
            }
            pendingHolds.remove(token)?.invoke()
            val wasHeld = heldTokens.remove(token)
            val shortcut = pendingShortcuts.remove(token)
            if (!wasHeld && !event.isCanceled) {
                shortcut?.press?.let(::runAction)
            }
            return true
        }
        if (event.repeatCount > 0) return token != 0 && token in taken
        capture?.let { listener ->
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) return false
            if (listener(code, scan)) {
                if (token != 0) taken += token
                return true
            }
            return false
        }
        val shortcut = RemoteButtons.find(shortcuts, code, scan)
        when {
            code == KeyEvent.KEYCODE_HOME && homeOn -> {
                held = false
                stopWaiting?.invoke()
                stopWaiting = later(HOLD_MILLIS) {
                    held = true
                    actions.openTvSettings()
                }
            }
            code in Mic && micOn -> actions.openVoiceSearch()
            shortcut != null -> {
                val holdAction = shortcut.hold
                if (holdAction == null) {
                    shortcut.press?.let(::runAction)
                } else {
                    pendingHolds.remove(token)?.invoke()
                    heldTokens.remove(token)
                    pendingShortcuts[token] = shortcut
                    pendingHolds[token] = later(HOLD_MILLIS) {
                        pendingHolds.remove(token)
                        heldTokens += token
                        runAction(holdAction)
                    }
                }
            }
            else -> return false
        }
        if (token != 0) taken += token
        return true
    }

    private fun runAction(action: ButtonAction) = when (action) {
        ButtonAction.CycleProfile -> actions.cycleProfile()
        ButtonAction.AddToWatchLater -> actions.addToWatchLater()
        is ButtonAction.OpenApp -> actions.openApp(action.packageName, action.profileId)
    }

    /** Google's home screen came up some other way, such as when the TV starts. */
    fun googleHomeShown() {
        if (!homeOn || visitingGoogle) return
        val time = now()
        // Back so soon means Tellypad didn't stay up, or the user wants it: leave it there.
        val soon = lastBroughtUp?.let { time - it < AGAIN_MILLIS } == true
        lastBroughtUp = time
        if (!soon) actions.openHome()
    }

    companion object {
        const val HOLD_MILLIS = 600L
        const val AGAIN_MILLIS = 3_000L
        private val Mic = setOf(KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_ASSIST, KeyEvent.KEYCODE_VOICE_ASSIST)

        private fun keyToken(keyCode: Int, scanCode: Int): Int = when {
            keyCode > 0 -> keyCode
            scanCode > 0 -> -scanCode
            else -> 0
        }
    }
}
