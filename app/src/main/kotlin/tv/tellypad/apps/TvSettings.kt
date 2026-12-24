package tv.tellypad.apps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.annotation.WorkerThread
import com.mikelward.androidlog.safe
import tv.tellypad.R
import tv.tellypad.SettingsActivity
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.TvSetting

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
fun TvSetting.intents(context: Context): List<Intent> = when (this) {
    TvSetting.BLUETOOTH -> listOf(Intent(Settings.ACTION_BLUETOOTH_SETTINGS), Intent().setComponent(ACCESSORIES))
    // Android TV's own "add accessory" page.
    TvSetting.PAIR -> listOf(Intent("com.google.android.intent.action.CONNECT_INPUT"), Intent(Settings.ACTION_BLUETOOTH_SETTINGS), Intent().setComponent(ACCESSORIES))
    TvSetting.SOUND -> listOf(Intent(Settings.ACTION_SOUND_SETTINGS))
    TvSetting.DISPLAY -> listOf(Intent(Settings.ACTION_DISPLAY_SETTINGS))
    TvSetting.CAPTIONS -> listOf(Intent(Settings.ACTION_CAPTIONING_SETTINGS))
    TvSetting.ACCESSIBILITY -> listOf(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    TvSetting.ASSISTANT -> listOf(
        Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
        Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )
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

private val ALWAYS = setOf(TvSetting.BLUETOOTH, TvSetting.PAIR, TvSetting.TELLYPAD, TvSetting.TV)

/** Google TV's page for remotes, headphones and other accessories. */
private val ACCESSORIES = ComponentName("com.android.tv.settings", "com.android.tv.settings.accessories.AccessoriesActivity")
