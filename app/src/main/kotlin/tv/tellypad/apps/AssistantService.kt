package tv.tellypad.apps

import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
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

        /**
         * Safe diagnostic summary of assistant and home default-app state on this TV.
         * Non-system third-party package names are withheld so installed user apps never enter off-device logs.
         */
        @WorkerThread
        fun describeState(context: Context): String {
            val service = ComponentName(context, AssistantService::class.java)
            val active = isActiveService(context, service)
            val configured = describeComponent(context, Settings.Secure.getString(context.contentResolver, "assistant"))
            val roles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val roleManager = context.getSystemService(RoleManager::class.java)
                if (roleManager != null) {
                    val assistantAvail = roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)
                    val assistantHeld = roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)
                    val homeAvail = roleManager.isRoleAvailable(RoleManager.ROLE_HOME)
                    val homeHeld = roleManager.isRoleHeld(RoleManager.ROLE_HOME)
                    "assistantRole=$assistantAvail/$assistantHeld homeRole=$homeAvail/$homeHeld"
                } else {
                    "roles=unavailable"
                }
            } else {
                "roles=preQ"
            }
            return "active=$active secure=$configured $roles"
        }

        private fun describeComponent(context: Context, raw: String?): String {
            if (raw.isNullOrBlank()) return "none"
            val component = ComponentName.unflattenFromString(raw) ?: return "invalid"
            if (component.packageName == context.packageName) return "tellypad"
            val isSystem = try {
                val flags = context.packageManager.getApplicationInfo(component.packageName, 0).flags
                (flags and ApplicationInfo.FLAG_SYSTEM) != 0
            } catch (e: PackageManager.NameNotFoundException) {
                TellypadLog.failure(e, "assistant: configured package not found")
                false
            }
            return if (isSystem) component.flattenToShortString() else "other"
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
