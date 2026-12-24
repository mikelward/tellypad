package tv.tellypad.apps

import android.view.KeyEvent

/** What the Home and mic buttons do. Told every button press, it takes only those two, and only when they're on. */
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
    }

    /** Off until the saved settings are read, so a button then does what it always did. */
    var homeOn = false
    var micOn = false

    /** True after the user asked for Google's home screen, until they're back in Tellypad. */
    var visitingGoogle = false

    private val taken = mutableSetOf<Int>()
    private var stopWaiting: (() -> Unit)? = null
    private var held = false
    private var lastBroughtUp: Long? = null

    /** True if the press was Tellypad's, and nothing else should act on it. */
    fun key(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_UP) {
            // Whatever was taken going down is taken coming up, even if the setting changed between.
            if (!taken.remove(code)) return false
            if (code == KeyEvent.KEYCODE_HOME) {
                stopWaiting?.invoke()
                stopWaiting = null
                if (!held && !event.isCanceled) actions.openHome()
            }
            return true
        }
        if (event.repeatCount > 0) return code in taken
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
            else -> return false
        }
        taken += code
        return true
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
    }
}
