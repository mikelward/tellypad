package tv.tellypad.apps

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ProviderInfo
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
import tv.tellypad.core.TvSetting

@RunWith(RobolectricTestRunner::class)
class TvSettingsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val packages = shadowOf(context.packageManager)

    private val installedPackages = mutableSetOf<String>()

    private fun registerActivity(
        packageName: String,
        className: String,
        action: String,
        system: Boolean = true,
        exported: Boolean = true,
        permission: String? = null,
    ) {
        val component = ComponentName(packageName, className)
        if (installedPackages.add(packageName)) {
            packages.installPackage(
                PackageInfo().apply {
                    this.packageName = packageName
                    applicationInfo = ApplicationInfo().apply {
                        this.packageName = packageName
                        flags = ApplicationInfo.FLAG_INSTALLED or if (system) ApplicationInfo.FLAG_SYSTEM else 0
                    }
                },
            )
        }
        packages.addActivityIfNotPresent(component)
        val info = ActivityInfo().apply {
            this.packageName = packageName
            this.name = className
            this.exported = exported
            this.permission = permission
            this.applicationInfo = ApplicationInfo().apply {
                this.packageName = packageName
                flags = ApplicationInfo.FLAG_INSTALLED or if (system) ApplicationInfo.FLAG_SYSTEM else 0
            }
        }
        packages.addOrUpdateActivity(info)
        packages.addIntentFilterForActivity(
            component,
            IntentFilter(action).apply { addCategory(Intent.CATEGORY_DEFAULT) },
        )
    }

    private fun registerTopLevelSettings() {
        registerActivity(TV_SETTINGS_PACKAGE, "$TV_SETTINGS_PACKAGE.MainSettings", Settings.ACTION_SETTINGS)
    }

    private fun registerDefaultSliceProvider() {
        packages.addOrUpdateProvider(
            ProviderInfo().apply {
                packageName = TV_SETTINGS_PACKAGE
                name = "$TV_SETTINGS_PACKAGE.accessories.ConnectedDevicesSliceProvider"
                authority = DEFAULT_CONNECTED_DEVICES_SLICE_AUTHORITY
                exported = true
            },
        )
    }

    @Test
    fun `prefers TvSettings DEVICES over other Bluetooth intents`() = runTest {
        shadowOf(context).checkActivities(true)
        registerActivity(TV_SETTINGS_PACKAGE, "$TV_SETTINGS_PACKAGE.DevicesActivity", ACTION_TV_DEVICES)
        registerActivity("com.vendor.bt", "com.vendor.bt.ConnectedDevices", ACTION_TV_CONNECTED_DEVICES)
        registerActivity(TV_SETTINGS_PACKAGE, "$TV_SETTINGS_PACKAGE.Bluetooth", Settings.ACTION_BLUETOOTH_SETTINGS)
        registerTopLevelSettings()

        assertTrue(Opener(context).open(TvSetting.BLUETOOTH))
        val started = shadowOf(context).nextStartedActivity
        assertEquals(ACTION_TV_DEVICES, started.action)
        assertEquals(TV_SETTINGS_PACKAGE, started.`package`)
    }

    @Test
    fun `opens system CONNECTED_DEVICES and ignores non-system handlers`() = runTest {
        shadowOf(context).checkActivities(true)
        registerActivity("com.untrusted.app", "com.untrusted.app.Spoof", ACTION_TV_CONNECTED_DEVICES, system = false)
        registerTopLevelSettings()

        assertTrue(Opener(context).open(TvSetting.BLUETOOTH))
        assertEquals(Settings.ACTION_SETTINGS, shadowOf(context).nextStartedActivity.action)

        registerActivity("com.vendor.bt", "com.vendor.bt.ConnectedDevices", ACTION_TV_CONNECTED_DEVICES, system = true)
        assertTrue(Opener(context).open(TvSetting.BLUETOOTH))
        val started = shadowOf(context).nextStartedActivity
        assertEquals(ACTION_TV_CONNECTED_DEVICES, started.action)
        assertEquals("com.vendor.bt", started.component?.packageName)
    }

    @Test
    fun `opens Remotes and Accessories slice only when WRITE_SECURE_SETTINGS and provider exist`() = runTest {
        shadowOf(context).checkActivities(true)
        registerActivity(TV_SETTINGS_PACKAGE, "$TV_SETTINGS_PACKAGE.slice.SliceActivity", ACTION_SLICE_SETTINGS)
        registerDefaultSliceProvider()
        registerTopLevelSettings()

        // Without WRITE_SECURE_SETTINGS, SliceActivity isn't tried.
        assertNull(connectedDevicesSliceIntent(context))
        assertTrue(Opener(context).open(TvSetting.BLUETOOTH))
        assertEquals(Settings.ACTION_SETTINGS, shadowOf(context).nextStartedActivity.action)

        // With WRITE_SECURE_SETTINGS + provider, opens the Remotes & Accessories slice directly.
        shadowOf(context).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        assertTrue(Opener(context).open(TvSetting.BLUETOOTH))
        val started = shadowOf(context).nextStartedActivity
        assertEquals(ACTION_SLICE_SETTINGS, started.action)
        assertEquals(TV_SETTINGS_PACKAGE, started.`package`)
        assertEquals(DEFAULT_CONNECTED_DEVICES_SLICE_URI, started.getStringExtra(EXTRA_SLICE_URI))
        assertFalse(started.getBooleanExtra(EXTRA_STARTUP_VERIFICATION_REQUIRED, true))
    }

    @Test
    fun `skips SliceActivity when WRITE_SECURE_SETTINGS is granted but slice provider is absent`() = runTest {
        shadowOf(context).checkActivities(true)
        shadowOf(context).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        registerActivity(TV_SETTINGS_PACKAGE, "$TV_SETTINGS_PACKAGE.slice.SliceActivity", ACTION_SLICE_SETTINGS)
        registerTopLevelSettings()

        assertNull(connectedDevicesSliceIntent(context))
        assertTrue(Opener(context).open(TvSetting.BLUETOOTH))
        assertEquals(Settings.ACTION_SETTINGS, shadowOf(context).nextStartedActivity.action)
    }

    @Test
    fun `opens standard Bluetooth settings on phones and OEM TVs`() = runTest {
        shadowOf(context).checkActivities(true)
        registerActivity("com.android.settings", "com.android.settings.BluetoothSettings", Settings.ACTION_BLUETOOTH_SETTINGS)
        registerActivity(TV_SETTINGS_PACKAGE, "$TV_SETTINGS_PACKAGE.accessories.AddAccessoryActivity", ACTION_CONNECT_INPUT)
        registerTopLevelSettings()

        assertTrue(Opener(context).open(TvSetting.BLUETOOTH))
        assertEquals(Settings.ACTION_BLUETOOTH_SETTINGS, shadowOf(context).nextStartedActivity.action)
    }

    @Test
    fun `falls back to Pair accessory in TvSettings before top-level TV settings`() = runTest {
        shadowOf(context).checkActivities(true)
        registerActivity(TV_SETTINGS_PACKAGE, "$TV_SETTINGS_PACKAGE.accessories.AddAccessoryActivity", ACTION_CONNECT_INPUT)
        registerTopLevelSettings()

        assertTrue(Opener(context).open(TvSetting.BLUETOOTH))
        val started = shadowOf(context).nextStartedActivity
        assertEquals(ACTION_CONNECT_INPUT, started.action)
        assertEquals(TV_SETTINGS_PACKAGE, started.`package`)
    }

    @Test
    fun `PAIR prefers CONNECT_INPUT over Bluetooth list screens`() = runTest {
        shadowOf(context).checkActivities(true)
        registerActivity("com.android.settings", "com.android.settings.BluetoothSettings", Settings.ACTION_BLUETOOTH_SETTINGS)
        registerActivity(TV_SETTINGS_PACKAGE, "$TV_SETTINGS_PACKAGE.accessories.AddAccessoryActivity", ACTION_CONNECT_INPUT)
        registerTopLevelSettings()

        assertTrue(Opener(context).open(TvSetting.PAIR))
        val started = shadowOf(context).nextStartedActivity
        assertEquals(ACTION_CONNECT_INPUT, started.action)
        assertEquals(TV_SETTINGS_PACKAGE, started.`package`)
    }

    @Test
    fun `quickTvSettings includes only resolvable pages and collapses shared Display and Sound`() {
        assertEquals(emptyList<tv.tellypad.core.QuickTvSetting>(), quickTvSettings(context))

        registerActivity(TV_SETTINGS_PACKAGE, "$TV_SETTINGS_PACKAGE.NetworkActivity", Settings.ACTION_WIFI_SETTINGS)
        registerActivity(TV_SETTINGS_PACKAGE, "$TV_SETTINGS_PACKAGE.DisplayActivity", Settings.ACTION_DISPLAY_SETTINGS)
        registerActivity(TV_SETTINGS_PACKAGE, "$TV_SETTINGS_PACKAGE.SoundActivity", Settings.ACTION_SOUND_SETTINGS)
        registerActivity(TV_SETTINGS_PACKAGE, "$TV_SETTINGS_PACKAGE.AppsActivity", Settings.ACTION_APPLICATION_SETTINGS)

        assertEquals(
            listOf(
                tv.tellypad.core.QuickTvSetting.NETWORK,
                tv.tellypad.core.QuickTvSetting.DISPLAY,
                tv.tellypad.core.QuickTvSetting.SOUND,
                tv.tellypad.core.QuickTvSetting.APPS,
            ),
            quickTvSettings(context),
        )
    }

    @Test
    fun `quickTvSettings collapses Display and Sound when both resolve to the same activity`() {
        registerActivity(TV_SETTINGS_PACKAGE, "$TV_SETTINGS_PACKAGE.DisplaySoundActivity", Settings.ACTION_DISPLAY_SETTINGS)
        registerActivity(TV_SETTINGS_PACKAGE, "$TV_SETTINGS_PACKAGE.DisplaySoundActivity", Settings.ACTION_SOUND_SETTINGS)

        assertEquals(
            listOf(tv.tellypad.core.QuickTvSetting.DISPLAY_AND_SOUND),
            quickTvSettings(context),
        )
    }

    @Test
    fun `tvMediaOutputDialogIntent resolves only exported SystemUI dialog`() {
        assertNull(tvMediaOutputDialogIntent(context))

        registerActivity("com.untrusted.app", "com.untrusted.app.FakeOutput", ACTION_TV_MEDIA_OUTPUT_DIALOG, system = false)
        assertNull(tvMediaOutputDialogIntent(context))

        registerActivity(
            SYSTEM_UI_PACKAGE,
            "$SYSTEM_UI_PACKAGE.tv.media.TvMediaOutputDialogActivity",
            ACTION_TV_MEDIA_OUTPUT_DIALOG,
            system = true,
            exported = false,
        )
        assertNull(tvMediaOutputDialogIntent(context))

        registerActivity(
            SYSTEM_UI_PACKAGE,
            "$SYSTEM_UI_PACKAGE.tv.media.TvMediaOutputDialogActivity",
            ACTION_TV_MEDIA_OUTPUT_DIALOG,
            system = true,
            exported = true,
        )
        val resolved = tvMediaOutputDialogIntent(context)
        assertEquals(ACTION_TV_MEDIA_OUTPUT_DIALOG, resolved?.action)
        assertEquals(SYSTEM_UI_PACKAGE, resolved?.component?.packageName)
    }
}
