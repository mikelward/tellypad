package tv.tellypad.apps

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import androidx.annotation.WorkerThread
import tv.tellypad.SearchActivity
import tv.tellypad.core.TellypadLog

/**
 * Optional TV digital assistant. When the user selects Tellypad as the TV's default digital
 * assistant in Android TV settings, pressing the remote's mic / Assistant button launches
 * Tellypad's voice search instead of Google Assistant / Gemini.
 */
class AssistantService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        // Disable assist text and screenshot collection before the first session is requested.
        setDisabledShowContext(
            VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT,
        )
    }

    companion object {
        @WorkerThread
        fun isDefault(context: Context): Boolean {
            val service = ComponentName(context, AssistantService::class.java)
            if (isActiveService(context, service)) return true
            val configured = Settings.Secure.getString(context.contentResolver, "assistant")
                ?.let(ComponentName::unflattenFromString)
            return configured?.packageName == context.packageName
        }
    }
}

class AssistantSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AssistantSession(this)
}

open class AssistantSession(context: Context) : VoiceInteractionSession(context) {
    override fun onCreate() {
        super.onCreate()
        // Tellypad only opens voice search and never reads screen text or screenshots.
        setDisabledShowContext(SHOW_WITH_ASSIST or SHOW_WITH_SCREENSHOT)
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val intent = SearchActivity.intent(context, byVoice = true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startAssistantActivity(intent)
            TellypadLog.event("assistant: opened voice search")
        } catch (e: RuntimeException) {
            TellypadLog.failure(e, "assistant: startAssistantActivity failed, trying startActivity")
            try {
                context.startActivity(intent)
            } catch (fallback: ActivityNotFoundException) {
                TellypadLog.failure(fallback, "assistant: couldn't open voice search")
            } catch (fallback: SecurityException) {
                TellypadLog.failure(fallback, "assistant: not allowed to open voice search")
            }
        }
        hide()
    }
}

/**
 * Minimal [android.speech.RecognitionService] required by Android 12's `VoiceInteractionServiceInfo`
 * validator. It intentionally has no `android.speech.RecognitionService` intent filter in the
 * manifest so Android never lists or selects it as a system speech recognizer; voice recognition
 * runs inside [SearchActivity] using the TV's own speech service.
 */
class AssistantRecognitionService : android.speech.RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent, listener: Callback) {
        try {
            listener.error(android.speech.SpeechRecognizer.ERROR_CLIENT)
        } catch (e: android.os.RemoteException) {
            TellypadLog.failure(e, "assistant: couldn't report recognition callback")
        }
    }

    override fun onCancel(listener: Callback) = Unit

    override fun onStopListening(listener: Callback) = Unit
}
