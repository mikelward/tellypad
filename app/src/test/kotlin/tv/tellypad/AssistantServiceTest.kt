package tv.tellypad

import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.tellypad.apps.AssistantService
import tv.tellypad.apps.intents
import tv.tellypad.core.TvSetting

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AssistantServiceTest {

    @Test
    fun `SearchActivity treats ASSIST and VOICE_COMMAND intents as voice search`() {
        val context = ApplicationProvider.getApplicationContext<TellypadApp>()
        assertTrue(SearchActivity.wantsVoice(Intent(Intent.ACTION_ASSIST)))
        assertTrue(SearchActivity.wantsVoice(Intent(Intent.ACTION_VOICE_COMMAND)))
        assertTrue(SearchActivity.wantsVoice(SearchActivity.intent(context, byVoice = true)))
        assertFalse(SearchActivity.wantsVoice(SearchActivity.intent(context, byVoice = false)))
    }

    @Test
    fun `AssistantService isDefault reflects Settings Secure assistant component`() {
        val context = ApplicationProvider.getApplicationContext<TellypadApp>()
        Settings.Secure.putString(context.contentResolver, "assistant", "com.google.android.katniss/.Service")
        assertFalse(AssistantService.isDefault(context))

        val self = ComponentName(context, AssistantService::class.java).flattenToString()
        Settings.Secure.putString(context.contentResolver, "assistant", self)
        assertTrue(AssistantService.isDefault(context))
    }

    @Test
    fun `TvSetting ASSISTANT resolves voice input settings first`() {
        val context = ApplicationProvider.getApplicationContext<TellypadApp>()
        val actions = TvSetting.ASSISTANT.intents(context).map { it.action }
        assertTrue(actions.first() == Settings.ACTION_VOICE_INPUT_SETTINGS)
        assertTrue(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS in actions)
    }

    @Test
    fun `TvSetting ASSISTANT skips broken Default apps overlay on Android TV`() {
        val context = ApplicationProvider.getApplicationContext<TellypadApp>()
        org.robolectric.Shadows.shadowOf(context.packageManager)
            .setSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK, true)
        val actions = TvSetting.ASSISTANT.intents(context).map { it.action }
        assertTrue(actions.first() == Settings.ACTION_VOICE_INPUT_SETTINGS)
        assertFalse(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS in actions)
        assertTrue(Settings.ACTION_APPLICATION_SETTINGS in actions)
    }

    @Test
    fun `voice_interaction_service xml declares both sessionService and recognitionService`() {
        val context = ApplicationProvider.getApplicationContext<TellypadApp>()
        val parser = context.resources.getXml(R.xml.voice_interaction_service)
        var session: String? = null
        var recognition: String? = null
        while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "voice-interaction-service") {
                session = parser.getAttributeValue("http://schemas.android.com/apk/res/android", "sessionService")
                recognition = parser.getAttributeValue("http://schemas.android.com/apk/res/android", "recognitionService")
            }
        }
        assertTrue(session == tv.tellypad.apps.AssistantSessionService::class.java.name)
        assertTrue(recognition == tv.tellypad.apps.AssistantRecognitionService::class.java.name)
    }

    @Test
    fun `AssistantSession onShow launches voice search via startAssistantActivity and hides`() {
        val context = ApplicationProvider.getApplicationContext<TellypadApp>()
        var launched: Intent? = null
        var hidden = false
        val session = object : tv.tellypad.apps.AssistantSession(context) {
            override fun startAssistantActivity(intent: Intent) {
                launched = intent
            }

            override fun hide() {
                hidden = true
            }
        }
        session.onShow(null, 0)
        assertTrue(launched?.component?.className == SearchActivity::class.java.name)
        assertTrue(SearchActivity.wantsVoice(launched!!))
        assertTrue(hidden)
    }

    @Test
    fun `AssistantSession onShow falls back to context startActivity when startAssistantActivity fails`() {
        val context = ApplicationProvider.getApplicationContext<TellypadApp>()
        var hidden = false
        val session = object : tv.tellypad.apps.AssistantSession(context) {
            override fun startAssistantActivity(intent: Intent) {
                throw IllegalStateException("no voice interaction manager")
            }

            override fun hide() {
                hidden = true
            }
        }
        session.onShow(null, 0)
        val fallback = org.robolectric.Shadows.shadowOf(context).nextStartedActivity
        assertTrue(fallback?.component?.className == SearchActivity::class.java.name)
        assertTrue(SearchActivity.wantsVoice(fallback!!))
        assertTrue(hidden)
    }

    @Test
    fun `AssistantService describeState reports tellypad and system components while withholding third-party packages`() {
        val context = ApplicationProvider.getApplicationContext<TellypadApp>()
        val shadowPm = org.robolectric.Shadows.shadowOf(context.packageManager)

        val systemPkg = android.content.pm.PackageInfo().apply {
            packageName = "com.google.android.katniss"
            applicationInfo = android.content.pm.ApplicationInfo().apply {
                packageName = "com.google.android.katniss"
                flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM
            }
        }
        shadowPm.installPackage(systemPkg)
        Settings.Secure.putString(context.contentResolver, "assistant", "com.google.android.katniss/.Service")
        val systemSummary = AssistantService.describeState(context)
        assertTrue(systemSummary, "secure=com.google.android.katniss/.Service" in systemSummary)
        assertTrue(systemSummary, "assistantRole=" in systemSummary)
        assertTrue(systemSummary, "homeRole=" in systemSummary)

        val thirdPartyPkg = android.content.pm.PackageInfo().apply {
            packageName = "com.example.privateassistant"
            applicationInfo = android.content.pm.ApplicationInfo().apply {
                packageName = "com.example.privateassistant"
                flags = 0
            }
        }
        shadowPm.installPackage(thirdPartyPkg)
        Settings.Secure.putString(context.contentResolver, "assistant", "com.example.privateassistant/.Voice")
        val thirdPartySummary = AssistantService.describeState(context)
        assertTrue(thirdPartySummary, "secure=other" in thirdPartySummary)
        assertFalse(thirdPartySummary, "privateassistant" in thirdPartySummary)

        val self = ComponentName(context, AssistantService::class.java).flattenToString()
        Settings.Secure.putString(context.contentResolver, "assistant", self)
        val selfSummary = AssistantService.describeState(context)
        assertTrue(selfSummary, "secure=tellypad" in selfSummary)
    }

    @Test
    fun `AssistantService describeState logs failure without package name when configured assistant is hidden`() {
        val context = ApplicationProvider.getApplicationContext<TellypadApp>()
        Settings.Secure.putString(context.contentResolver, "assistant", "com.example.hiddenassistant/.Voice")
        val summary = AssistantService.describeState(context)
        assertTrue(summary, "secure=other" in summary)
        val report = context.bugReport(emptyList(), 0)
        assertTrue(report, "assistant: configured package not found" in report)
        assertTrue(report, "NameNotFoundException" in report)
        assertFalse(report, "hiddenassistant" in report)
    }
}
