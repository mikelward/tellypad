package tv.tellypad.apps

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.annotation.WorkerThread
import androidx.core.net.toUri
import com.mikelward.androidlog.safe
import tv.tellypad.R
import tv.tellypad.SettingsActivity
import tv.tellypad.core.QuickTvSetting
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.TvSetting

@get:StringRes
val QuickTvSetting.label: Int
    get() = when (this) {
        QuickTvSetting.NETWORK -> R.string.setting_network
        QuickTvSetting.DISPLAY_AND_SOUND -> R.string.setting_display_and_sound
        QuickTvSetting.DISPLAY -> R.string.setting_display
        QuickTvSetting.SOUND -> R.string.setting_sound
        QuickTvSetting.APPS -> R.string.apps
    }

@get:StringRes
val TvSetting.label: Int
    get() = when (this) {
        TvSetting.BLUETOOTH -> R.string.setting_bluetooth
        TvSetting.PAIR -> R.string.setting_pair
        TvSetting.SOUND -> R.string.setting_sound
        TvSetting.DISPLAY -> R.string.setting_display
        TvSetting.CAPTIONS -> R.string.setting_captions
        TvSetting.ACCESSIBILITY -> R.string.setting_accessibility
        TvSetting.ASSISTANT -> R.string.setting_assistant
        TvSetting.NETWORK -> R.string.setting_network
        TvSetting.APPS -> R.string.apps
        TvSetting.SCREEN_SAVER -> R.string.setting_screen_saver
        TvSetting.LANGUAGE -> R.string.setting_language
        TvSetting.DATE -> R.string.setting_date
        TvSetting.ABOUT -> R.string.setting_about
        TvSetting.TELLYPAD -> R.string.tellypad_settings
        TvSetting.TV -> R.string.tv_settings
    }

/** What opens each setting, best first. TVs differ in which pages they have. */
@WorkerThread
fun TvSetting.intents(context: Context): List<Intent> = when (this) {
    TvSetting.BLUETOOTH -> bluetoothIntents(context) + listOf(
        // Last Bluetooth fallback before top-level TV settings: opens "Pair accessory" when allowed.
        Intent(ACTION_CONNECT_INPUT).setPackage(TV_SETTINGS_PACKAGE),
    )
    // Android TV's own "add accessory" page.
    TvSetting.PAIR -> listOf(
        Intent(ACTION_CONNECT_INPUT).setPackage(TV_SETTINGS_PACKAGE),
        Intent(ACTION_CONNECT_INPUT),
    ) + bluetoothIntents(context)
    TvSetting.SOUND -> listOf(Intent(Settings.ACTION_SOUND_SETTINGS))
    TvSetting.DISPLAY -> listOf(Intent(Settings.ACTION_DISPLAY_SETTINGS))
    TvSetting.CAPTIONS -> listOf(Intent(Settings.ACTION_CAPTIONING_SETTINGS))
    TvSetting.ACCESSIBILITY -> listOf(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    TvSetting.ASSISTANT -> assistantIntents(context)
    TvSetting.NETWORK -> listOf(Intent(Settings.ACTION_WIFI_SETTINGS), Intent(Settings.ACTION_WIRELESS_SETTINGS))
    TvSetting.APPS -> listOf(Intent(Settings.ACTION_APPLICATION_SETTINGS), Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS))
    TvSetting.SCREEN_SAVER -> listOf(Intent(Settings.ACTION_DREAM_SETTINGS))
    TvSetting.LANGUAGE -> listOf(Intent(Settings.ACTION_LOCALE_SETTINGS))
    TvSetting.DATE -> listOf(Intent(Settings.ACTION_DATE_SETTINGS))
    TvSetting.ABOUT -> listOf(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
    TvSetting.TELLYPAD -> listOf(Intent(context, SettingsActivity::class.java))
    TvSetting.TV -> listOf(Intent(Settings.ACTION_SETTINGS))
}

/** The settings this TV has a page for. */
@WorkerThread
fun settingsOnThisTv(context: Context): List<TvSetting> = TvSetting.entries.filter { setting ->
    // Android hides some system pages from other apps, so what must be there is never left out.
    setting in ALWAYS || setting.intents(context).any { it.resolveActivity(context.packageManager) != null }
}.also { TellypadLog.event("search: %s settings pages", safe(it.size)) }

/** The compact TV settings shortcuts this TV has direct pages for. */
@WorkerThread
fun quickTvSettings(context: Context): List<QuickTvSetting> {
    val resolved = QUICK_CANDIDATES.mapNotNull { setting ->
        val component = setting.intents(context).firstNotNullOfOrNull { it.resolveActivity(context.packageManager) }
        component?.let { setting to it }
    }.toMap()
    val display = resolved[TvSetting.DISPLAY]
    val sound = resolved[TvSetting.SOUND]
    return QuickTvSetting.forTv(
        available = resolved.keys,
        displayAndSoundCombined = display != null && display == sound,
    ).also { TellypadLog.event("settings: %s quick TV shortcuts", safe(it.size)) }
}

/**
 * Assistant settings screens, best first. On Android TV, `ACTION_MANAGE_DEFAULT_APPS_SETTINGS`
 * opens PermissionController's translucent overlay where pressing OK on a row closes the overlay
 * without opening the chooser, so TV falls back to TV Settings -> Apps instead.
 */
private fun assistantIntents(context: Context): List<Intent> = buildList {
    add(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
    if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
        add(Intent(Settings.ACTION_APPLICATION_SETTINGS))
    } else {
        add(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
    }
    add(Intent(Settings.ACTION_SETTINGS))
}

/**
 * Bluetooth / Remotes & Accessories screens that list paired devices, best first.
 * Google TV's `TvSettings` does not handle `Settings.ACTION_BLUETOOTH_SETTINGS`.
 */
private fun bluetoothIntents(context: Context): List<Intent> = buildList {
    add(Intent(ACTION_TV_DEVICES).setPackage(TV_SETTINGS_PACKAGE))
    systemIntentForAction(context, ACTION_TV_CONNECTED_DEVICES)?.let(::add)
    connectedDevicesSliceIntent(context)?.let(::add)
    add(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
}

/**
 * Opens Android TV's native Audio output side panel (`TvMediaOutputDialogActivity`) when the TV's
 * SystemUI exports it. Returns null when unavailable.
 */
@WorkerThread
fun tvMediaOutputDialogIntent(context: Context): Intent? =
    systemIntentForAction(context, ACTION_TV_MEDIA_OUTPUT_DIALOG, packageName = SYSTEM_UI_PACKAGE)

private fun systemIntentForAction(context: Context, action: String, packageName: String? = null): Intent? {
    val probe = Intent(action).apply { if (packageName != null) setPackage(packageName) }
    val match = context.packageManager
        .queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY)
        .firstOrNull { info ->
            val activity = info.activityInfo ?: return@firstOrNull false
            activity.exported && (
                activity.permission == null ||
                    context.checkSelfPermission(activity.permission) == PackageManager.PERMISSION_GRANTED
                )
        }
        ?.activityInfo ?: return null
    return Intent(action).setComponent(ComponentName(match.packageName, match.name))
}

/**
 * Opens Google TV's Remotes & Accessories slice via `TvSettings`'s `SliceActivity`.
 * `SliceActivity` requires `WRITE_SECURE_SETTINGS` (granted once via ADB / `setup-tv.sh`).
 */
internal fun connectedDevicesSliceIntent(context: Context): Intent? {
    if (context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) {
        return null
    }
    val sliceUri = connectedDevicesSliceUri(context) ?: return null
    return Intent(ACTION_SLICE_SETTINGS)
        .setPackage(TV_SETTINGS_PACKAGE)
        .putExtra(EXTRA_SLICE_URI, sliceUri)
        .putExtra(EXTRA_STARTUP_VERIFICATION_REQUIRED, false)
}

@SuppressLint("DiscouragedApi")
private fun connectedDevicesSliceUri(context: Context): String? {
    val fromOverlay = try {
        val resources = context.packageManager.getResourcesForApplication(TV_SETTINGS_PACKAGE)
        val id = resources.getIdentifier(CONNECTED_DEVICES_SLICE_URI_RES, "string", TV_SETTINGS_PACKAGE)
        if (id != 0) {
            resources.getString(id).trim().takeIf { isContentSliceUri(it) }
        } else {
            null
        }
    } catch (e: PackageManager.NameNotFoundException) {
        // Phones and non-TV builds have no TvSettings package.
        TellypadLog.failure(e, "settings: TvSettings package not installed")
        null
    } catch (e: Resources.NotFoundException) {
        TellypadLog.failure(e, "settings: connected_devices_slice_uri resource missing")
        null
    }
    if (fromOverlay != null) return fromOverlay
    return DEFAULT_CONNECTED_DEVICES_SLICE_URI.takeIf {
        context.packageManager.resolveContentProvider(DEFAULT_CONNECTED_DEVICES_SLICE_AUTHORITY, 0) != null
    }
}

private fun isContentSliceUri(raw: String): Boolean {
    if (!raw.startsWith("content://")) return false
    val authority = raw.toUri().authority
    return !authority.isNullOrBlank()
}

private val ALWAYS = setOf(TvSetting.BLUETOOTH, TvSetting.PAIR, TvSetting.TELLYPAD, TvSetting.TV)
private val QUICK_CANDIDATES = listOf(TvSetting.NETWORK, TvSetting.DISPLAY, TvSetting.SOUND, TvSetting.APPS)

internal const val TV_SETTINGS_PACKAGE = "com.android.tv.settings"
internal const val SYSTEM_UI_PACKAGE = "com.android.systemui"
internal const val ACTION_TV_MEDIA_OUTPUT_DIALOG = "com.android.systemui.TV_MEDIA_OUTPUT_DIALOG"
internal const val ACTION_TV_DEVICES = "com.android.tv.settings.DEVICES"
internal const val ACTION_TV_CONNECTED_DEVICES = "com.android.tv.settings.CONNECTED_DEVICES"
internal const val ACTION_CONNECT_INPUT = "com.google.android.intent.action.CONNECT_INPUT"
internal const val ACTION_SLICE_SETTINGS = "android.settings.SLICE_SETTINGS"
internal const val EXTRA_SLICE_URI = "slice_uri"
internal const val EXTRA_STARTUP_VERIFICATION_REQUIRED = "startup_verification_required"
internal const val DEFAULT_CONNECTED_DEVICES_SLICE_AUTHORITY = "com.android.tv.settings.accessories.sliceprovider"
internal const val DEFAULT_CONNECTED_DEVICES_SLICE_URI = "content://$DEFAULT_CONNECTED_DEVICES_SLICE_AUTHORITY/general"
private const val CONNECTED_DEVICES_SLICE_URI_RES = "connected_devices_slice_uri"

