package tv.tellypad.apps

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.mikelward.androidlog.safe
import tv.tellypad.core.TellypadLog

/** Listens for one thing said, with the TV's own speech service. Call it on the main thread. */
class Voice(private val context: Context, private val listener: Listener) {
    interface Listener {
        /** What's been heard so far. */
        fun onHearing(text: String)
        fun onHeard(text: String)
        /** Nothing was said or understood, or the speech service failed. */
        fun onNothingHeard()
    }

    private var recognizer: SpeechRecognizer? = null

    /** False if the TV has no speech service for apps. */
    fun start(): Boolean {
        stop()
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            TellypadLog.warning("voice: this TV has no speech service")
            return false
        }
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(Events(this))
            startListening(speechIntent().putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
        }
        TellypadLog.event("voice: listening")
        return true
    }

    fun stop() {
        recognizer?.destroy()
        recognizer = null
    }

    /** What [from] hears. Anything that arrives once it's been stopped is dropped. */
    private inner class Events(private val from: SpeechRecognizer) : RecognitionListener {
        private val stopped get() = recognizer !== from

        override fun onPartialResults(partial: Bundle?) {
            if (stopped) return
            best(partial)?.let(listener::onHearing)
        }

        override fun onResults(results: Bundle?) {
            if (stopped) return
            stop()
            val text = best(results)
            TellypadLog.event("voice: heard %s characters", safe(text?.length ?: 0))
            if (text == null) listener.onNothingHeard() else listener.onHeard(text)
        }

        override fun onError(error: Int) {
            if (stopped) return
            stop()
            TellypadLog.warning("voice: stopped with error %s", safe(error))
            listener.onNothingHeard()
        }

        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    companion object {
        fun speechIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)

        internal fun best(results: Bundle?): String? =
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }
}
