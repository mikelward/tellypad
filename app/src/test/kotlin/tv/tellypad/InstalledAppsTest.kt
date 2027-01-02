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
import kotlinx.coroutines.launch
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
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.apps.InstalledApps
import tv.tellypad.apps.Opener
import tv.tellypad.apps.kindOf
import tv.tellypad.core.AudioDevice
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.ui.AppArtLoader

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InstalledAppsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val packages = shadowOf(context.packageManager)

    private fun install(
        name: String,
        category: String,
        system: Boolean = false,
        label: String = name.uppercase(),
        appCategory: Int = ApplicationInfo.CATEGORY_UNDEFINED,
        bannerRes: Int = 0,
    ) {
        packages.installPackage(
            PackageInfo().apply {
                packageName = name
                applicationInfo = ApplicationInfo().apply {
                    packageName = name
                    nonLocalizedLabel = label
                    this.category = appCategory
                    this.banner = bannerRes
                    flags = ApplicationInfo.FLAG_INSTALLED or if (system) ApplicationInfo.FLAG_SYSTEM else 0
                }
            },
        )
        val component = ComponentName(name, "$name.Main")
        packages.addActivityIfNotPresent(component)
        packages.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(category) })
    }

    @Test
    fun `unifies TV and phone app loading and tags TV icons, banners, and media manifests`() {
        install("tv", Intent.CATEGORY_LEANBACK_LAUNCHER, system = true)
        install("bannered", Intent.CATEGORY_LAUNCHER, bannerRes = 1)
        install("video", Intent.CATEGORY_LAUNCHER, appCategory = ApplicationInfo.CATEGORY_VIDEO)
        install("audio", Intent.CATEGORY_LAUNCHER, appCategory = ApplicationInfo.CATEGORY_AUDIO)
        install("media.svc", Intent.CATEGORY_LAUNCHER)
        val svc = ComponentName("media.svc", "media.svc.MediaSvc")
        packages.addServiceIfNotPresent(svc)
        packages.addIntentFilterForService(svc, IntentFilter("android.media.browse.MediaBrowserService"))
        install("phone", Intent.CATEGORY_LAUNCHER)
        install("system.phone", Intent.CATEGORY_LAUNCHER, system = true)

        val loaded = InstalledApps(context).load().associateBy(TvApp::packageName)
        assertEquals(setOf("tv", "bannered", "video", "audio", "media.svc", "phone", "system.phone"), loaded.keys)
        assertTrue(loaded.getValue("tv").hasTvIcon)
        assertTrue(loaded.getValue("bannered").hasTvIcon)
        assertFalse(loaded.getValue("video").hasTvIcon)
        assertTrue(loaded.getValue("video").isMediaApp)
        assertTrue(loaded.getValue("audio").isMediaApp)
        assertTrue(loaded.getValue("media.svc").isMediaApp)
        assertFalse(loaded.getValue("phone").hasTvIcon)
        assertFalse(loaded.getValue("phone").isMediaApp)
        assertFalse(loaded.getValue("system.phone").hasTvIcon)
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `on a phone, uses the same unified loading and tagging rules as TV`() {
        install("tv", Intent.CATEGORY_LEANBACK_LAUNCHER, system = true)
        install("youtube", Intent.CATEGORY_LAUNCHER, system = true)
        val loaded = InstalledApps(context).load().associateBy(TvApp::packageName)
        assertEquals(setOf("tv", "youtube"), loaded.keys)
        assertTrue(loaded.getValue("tv").hasTvIcon)
        assertFalse(loaded.getValue("youtube").hasTvIcon)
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
        val legacy = loader.load("tv")!!
        assertFalse(legacy.isBanner)
        assertFalse(legacy.fillsTile)
        val banner = loader.load(context.packageName)!!
        assertTrue(banner.isBanner)
        assertTrue(banner.fillsTile)
        assertNull(loader.load("gone"))
    }

    @Test
    fun `adaptive non-TV icons fill a 16 by 9 rectangular tile`() = runTest {
        install("adaptive", Intent.CATEGORY_LAUNCHER)
        val bg = ColorDrawable(android.graphics.Color.rgb(0x10, 0x40, 0x80))
        val fg = object : android.graphics.drawable.Drawable() {
            private val paint = android.graphics.Paint().apply { color = android.graphics.Color.rgb(0xF0, 0xC0, 0x20) }
            override fun draw(canvas: android.graphics.Canvas) {
                val r = bounds
                // Draw a centered emblem inside the 66dp safe zone.
                val insetX = r.width() / 4
                val insetY = r.height() / 4
                canvas.drawRect(
                    (r.left + insetX).toFloat(),
                    (r.top + insetY).toFloat(),
                    (r.right - insetX).toFloat(),
                    (r.bottom - insetY).toFloat(),
                    paint,
                )
            }
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
        }
        packages.setApplicationIcon("adaptive", android.graphics.drawable.AdaptiveIconDrawable(bg, fg))
        val art = AppArtLoader(context).load("adaptive")!!
        assertFalse(art.isBanner)
        assertTrue(art.fillsTile)
        assertEquals(AppArtLoader.BANNER_WIDTH, art.image.width)
        assertEquals(AppArtLoader.BANNER_HEIGHT, art.image.height)
        val pixels = IntArray(art.image.width * art.image.height)
        art.image.readPixels(pixels)
        // Outer corners receive the adaptive background fill.
        assertEquals(android.graphics.Color.rgb(0x10, 0x40, 0x80), pixels[0])
        assertEquals(android.graphics.Color.rgb(0x10, 0x40, 0x80), pixels[art.image.width - 1])
        // Center receives the adaptive foreground emblem.
        val center = pixels[(art.image.height / 2) * art.image.width + (art.image.width / 2)]
        assertEquals(android.graphics.Color.rgb(0xF0, 0xC0, 0x20), center)
    }

    @Test
    fun `sound outputs are told apart`() {
        assertEquals(AudioDevice.Kind.BLUETOOTH, kindOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
        assertEquals(AudioDevice.Kind.WIRED, kindOf(AudioDeviceInfo.TYPE_USB_HEADSET))
        assertEquals(AudioDevice.Kind.WIRED, kindOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES))
        assertEquals(AudioDevice.Kind.SOUNDBAR, kindOf(AudioDeviceInfo.TYPE_HDMI_ARC))
        assertEquals(AudioDevice.Kind.BUILT_IN, kindOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
    }

    @Test
    fun `notifies onPackageChanged on package broadcasts even when app metadata is unchanged`() = runTest {
        install("tv", Intent.CATEGORY_LEANBACK_LAUNCHER, label = "Netflix")
        var changes = 0
        val installed = InstalledApps(
            context,
            dispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            onPackageChanged = { changes++ },
        )
        val emitted = mutableListOf<List<TvApp>>()
        val job = backgroundScope.launch(kotlinx.coroutines.Dispatchers.Unconfined) {
            installed.apps.collect { emitted += it }
        }
        try {
            assertEquals(1, emitted.size)
            assertEquals(0, changes)

            // Same metadata (e.g. only an icon/banner changed): list is deduplicated, but onPackageChanged still fires.
            context.sendBroadcast(
                Intent(Intent.ACTION_PACKAGE_CHANGED).setData(android.net.Uri.parse("package:tv")),
            )
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            assertEquals(1, changes)
            assertEquals(1, emitted.size)
        } finally {
            job.cancel()
        }
    }
}
