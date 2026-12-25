package tv.tellypad

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.drawable.ColorDrawable
import android.media.AudioDeviceInfo
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.tellypad.apps.InstalledApps
import tv.tellypad.apps.Opener
import tv.tellypad.apps.kindOf
import tv.tellypad.core.AudioDevice
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.ui.AppArtLoader

@RunWith(RobolectricTestRunner::class)
class InstalledAppsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val packages = shadowOf(context.packageManager)

    private fun install(name: String, category: String, system: Boolean = false, label: String = name.uppercase()) {
        packages.installPackage(
            PackageInfo().apply {
                packageName = name
                applicationInfo = ApplicationInfo().apply {
                    packageName = name
                    nonLocalizedLabel = label
                    flags = ApplicationInfo.FLAG_INSTALLED or if (system) ApplicationInfo.FLAG_SYSTEM else 0
                }
            },
        )
        val component = ComponentName(name, "$name.Main")
        packages.addActivityIfNotPresent(component)
        packages.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(category) })
    }

    @Test
    fun `lists TV apps and phone apps the user added, but not the TV's hidden ones or itself`() {
        install("tv", Intent.CATEGORY_LEANBACK_LAUNCHER, system = true)
        install("phone", Intent.CATEGORY_LAUNCHER)
        install("hidden", Intent.CATEGORY_LAUNCHER, system = true)
        assertEquals(listOf("tv", "phone"), InstalledApps(context).load().map(TvApp::packageName))
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `on a phone, lists the apps it came with`() {
        install("youtube", Intent.CATEGORY_LAUNCHER, system = true)
        assertEquals(listOf("youtube"), InstalledApps(context).load().map(TvApp::packageName))
    }

    @Test
    fun `says which is the phone version when a TV app has the same name`() {
        install("tv", Intent.CATEGORY_LEANBACK_LAUNCHER, label = "Netflix")
        install("phone", Intent.CATEGORY_LAUNCHER, label = "Netflix")
        assertEquals(listOf("Netflix", "Netflix (phone)"), InstalledApps(context).load().map(TvApp::label))
    }

    @Test
    fun `opens an app, and says when it can't`() = runTest {
        install("tv", Intent.CATEGORY_LEANBACK_LAUNCHER)
        assertTrue(Opener(context).openApp("tv"))
        assertEquals("tv", shadowOf(context).nextStartedActivity.component?.packageName)
        assertFalse(Opener(context).openApp("gone"))
    }

    @Test
    fun `falls back to the TV's settings where there's no Bluetooth page`() = runTest {
        shadowOf(context).checkActivities(true)
        val component = ComponentName("settings", "settings.Main")
        packages.addActivityIfNotPresent(component)
        packages.addIntentFilterForActivity(component, IntentFilter(Settings.ACTION_SETTINGS).apply { addCategory(Intent.CATEGORY_DEFAULT) })
        assertTrue(Opener(context).open(TvSetting.BLUETOOTH))
        assertEquals(Settings.ACTION_SETTINGS, shadowOf(context).nextStartedActivity.action)
        assertFalse(Opener(context).openAppInfo("tv"))
    }

    @Test
    fun `opens an app's Play Store page and falls back to the web URL`() = runTest {
        shadowOf(context).checkActivities(true)
        assertFalse(Opener(context).openPlayStore("com.example.app"))

        // Browser only -> falls back to Play Store web URL.
        val browser = ComponentName("browser", "browser.Main")
        packages.addActivityIfNotPresent(browser)
        packages.addIntentFilterForActivity(
            browser,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("https")
            },
        )
        assertTrue(Opener(context).openPlayStore("com.example.app"))
        assertEquals(
            "https://play.google.com/store/apps/details?id=com.example.app",
            shadowOf(context).nextStartedActivity.dataString,
        )

        // Play Store present -> uses market:// directly.
        val store = ComponentName("com.android.vending", "com.android.vending.Main")
        packages.addActivityIfNotPresent(store)
        packages.addIntentFilterForActivity(
            store,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("market")
            },
        )
        assertTrue(Opener(context).openPlayStore("com.example.app"))
        assertEquals(
            "market://details?id=com.example.app",
            shadowOf(context).nextStartedActivity.dataString,
        )
    }

    @Test
    fun `an app's banner is its picture, or its icon without one`() = runTest {
        install("tv", Intent.CATEGORY_LEANBACK_LAUNCHER)
        packages.setApplicationIcon("tv", ColorDrawable(0))
        val loader = AppArtLoader(context)
        assertFalse(loader.load("tv")!!.isBanner)
        assertTrue(loader.load(context.packageName)!!.isBanner)
        assertNull(loader.load("gone"))
    }

    @Test
    fun `sound outputs are told apart`() {
        assertEquals(AudioDevice.Kind.BLUETOOTH, kindOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
        assertEquals(AudioDevice.Kind.WIRED, kindOf(AudioDeviceInfo.TYPE_USB_HEADSET))
        assertEquals(AudioDevice.Kind.WIRED, kindOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES))
        assertEquals(AudioDevice.Kind.SOUNDBAR, kindOf(AudioDeviceInfo.TYPE_HDMI_ARC))
        assertEquals(AudioDevice.Kind.BUILT_IN, kindOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
    }
}
