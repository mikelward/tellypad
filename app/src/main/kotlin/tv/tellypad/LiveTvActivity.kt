package tv.tellypad

import android.Manifest
import android.content.ActivityNotFoundException
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.mikelward.androidlog.safe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import tv.tellypad.apps.GuideState
import tv.tellypad.apps.ReminderNotice
import tv.tellypad.apps.SearchIn
import tv.tellypad.apps.SharedWatching
import tv.tellypad.core.GuideChannel
import tv.tellypad.core.GuideFilter
import tv.tellypad.core.GuideProgram
import tv.tellypad.core.Reminder
import tv.tellypad.core.Reminders
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.LiveChannel
import tv.tellypad.core.TvSetting
import tv.tellypad.data.LocalArt
import tv.tellypad.ui.GuideActions
import tv.tellypad.ui.GuideLoading
import tv.tellypad.ui.GuideMessage
import tv.tellypad.ui.GuideScreen
import tv.tellypad.ui.LocalAppArt
import tv.tellypad.ui.LocalShimmerEnabled
import tv.tellypad.ui.MenuItem
import tv.tellypad.ui.ReminderAccessMenu
import tv.tellypad.ui.TellypadTheme
import java.util.Date
import tv.tellypad.ui.title

/** Live TV: what's on now and next, on the channels this TV has. */
class LiveTvActivity : ComponentActivity(), GuideActions {
    private val app get() = application as TellypadApp

    /** When the guide last came up. It begins there, and stays put while it's in use. */
    private var cameUpAt by mutableLongStateOf(System.currentTimeMillis())
    private var listingsAvailable by mutableStateOf(true)

    private val askForListings = registerForActivityResult(RequestPermission()) { allowed ->
        // Refused for good, Android stops asking: Tellypad's own page is then the only way.
        val rationale = shouldShowRequestPermissionRationale(SharedWatching.PERMISSION)
        val fallback = !allowed && !rationale
        tv.tellypad.core.TellypadLog.event(
            "permissions: %s allowed=%s (rationale=%s, fallbackAppInfo=%s)",
            com.mikelward.androidlog.safe(SharedWatching.PERMISSION),
            com.mikelward.androidlog.safe(allowed),
            com.mikelward.androidlog.safe(rationale),
            com.mikelward.androidlog.safe(fallback),
        )
        if (fallback) {
            Toast.makeText(this, R.string.app_info_watching, Toast.LENGTH_LONG).show()
            opening(getString(R.string.app_info)) { app.opener.openAppInfo(packageName) }
        }
        app.refreshGuide()
    }

    /** Waiting to hear whether it can be shown, and then saved. */
    private var asking by mutableStateOf<Reminder?>(null)

    /** Whether to explain showing reminders over other apps, before Android's own screen for it. */
    private var explainingBanner by mutableStateOf(false)

    private val askForBanner = registerForActivityResult(StartActivityForResult()) {
        lifecycleScope.launch {
            val allowed = ReminderNotice.canShowBanner(this@LiveTvActivity)
            TellypadLog.event("permissions: reminders over other apps allowed=%s", safe(allowed))
            if (allowed) saveReminder() else askToNotify()
        }
    }

    private val askForNotifications = registerForActivityResult(RequestPermission()) { allowed ->
        TellypadLog.event("permissions: notifications allowed=%s", safe(allowed))
        saveReminder()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android may close Tellypad while its own screen for the access is up.
        asking = savedInstanceState?.getString(ASKING)?.let { Json.decodeFromString(Reminder.serializer(), it) }
        explainingBanner = savedInstanceState?.getBoolean(EXPLAINING) == true
        // Kept on coming back from a channel, and not the next time Live TV is opened.
        if (savedInstanceState == null) app.guideFilter.value = GuideFilter.ALL to cameUpAt
        lifecycleScope.launch {
            listingsAvailable = withContext(Dispatchers.IO) { app.sharedWatching.isAvailable() }
        }
        setContent {
            val saved by app.home.state.collectAsStateWithLifecycle(null)
            TellypadTheme(
                profileColorSlot = saved?.activeProfile?.colorSlot,
                lightTheme = saved?.activeProfile?.lightTheme == true,
            ) {
                CompositionLocalProvider(
                    LocalArt provides app.art,
                    LocalAppArt provides app.appArt,
                    LocalShimmerEnabled provides app.shimmerEnabled,
                ) {
                    val lineup by app.lineup.collectAsStateWithLifecycle()
                    val sources by app.channelSources.collectAsStateWithLifecycle()
                    val channelApps by app.channelApps.collectAsStateWithLifecycle()
                    val reminders by app.remindersByChannel.collectAsStateWithLifecycle()
                    val format = remember { DateFormat.getTimeFormat(this) }
                    val formatTime: (Long) -> String = remember(format) { { format.format(Date(it)) } }
                    val current = lineup
                    if (current == null) {
                        GuideLoading(cameUpAt = cameUpAt, now = currentMinute(), formatTime = formatTime)
                    } else {
                        Page(current, sources, channelApps, formatTime, canFollow = saved?.usableKey != null, reminders)
                    }
                    if (explainingBanner) {
                        ReminderAccessMenu(
                            onAllow = ::openBannerAccess,
                            onDecline = {
                                explainingBanner = false
                                app.home.declineReminderBanner()
                                askToNotify()
                            },
                            onDismiss = {
                                explainingBanner = false
                                asking = null
                            },
                        )
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    app.addedLocalGuide.failed.collect { kind ->
                        Toast.makeText(this@LiveTvActivity, getString(R.string.listings_failed, kind.label), Toast.LENGTH_LONG).show()
                    }
                }
                app.addedGuides.forEach { added ->
                    launch {
                        added.failed.collect {
                            Toast.makeText(this@LiveTvActivity, getString(R.string.listings_failed, getString(added.guide.title)), Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        asking?.let { outState.putString(ASKING, Json.encodeToString(Reminder.serializer(), it)) }
        outState.putBoolean(EXPLAINING, explainingBanner)
    }

    @Composable
    private fun Page(
        lineup: Lineup,
        sources: Map<String, String>,
        channelApps: Map<String, String>,
        formatTime: (Long) -> String,
        canFollow: Boolean,
        reminders: Map<String, Set<Long>>,
    ) {
        BackHandler(enabled = lineup.filter != GuideFilter.ALL) { filter(GuideFilter.ALL) }
        when (val guide = lineup.guide) {
            GuideState.Loading -> GuideLoading(cameUpAt = cameUpAt, now = currentMinute(), formatTime = formatTime)
            GuideState.NotAllowed -> if (lineup.isLoading) {
                GuideLoading(cameUpAt = cameUpAt, now = currentMinute(), formatTime = formatTime)
            } else {
                GuideMessage(
                    stringResource(R.string.listings_needed),
                    stringResource(R.string.listings_needed_about),
                    listOf(
                        MenuItem(stringResource(R.string.allow)) {
                            if (listingsAvailable) {
                                tv.tellypad.core.TellypadLog.event(
                                    "permissions: requesting %s (rationale=%s)",
                                    com.mikelward.androidlog.safe(SharedWatching.PERMISSION),
                                    com.mikelward.androidlog.safe(shouldShowRequestPermissionRationale(SharedWatching.PERMISSION)),
                                )
                                askForListings.launch(SharedWatching.PERMISSION)
                            } else {
                                tv.tellypad.core.TellypadLog.warning(
                                    "permissions: %s unavailable on this device",
                                    com.mikelward.androidlog.safe(SharedWatching.PERMISSION),
                                )
                                Toast.makeText(this@LiveTvActivity, R.string.listings_tv_only, Toast.LENGTH_LONG).show()
                            }
                        },
                    ),
                )
            }
            GuideState.Unreadable -> if (lineup.isLoading) {
                GuideLoading(cameUpAt = cameUpAt, now = currentMinute(), formatTime = formatTime)
            } else {
                GuideMessage(
                    stringResource(R.string.channels_unreadable),
                    null,
                    listOf(MenuItem(stringResource(R.string.try_again), app::refreshGuide)),
                )
            }
            is GuideState.Channels -> {
                val channels = lineup.channels
                when {
                    guide.channels.isEmpty() && lineup.isLoading -> GuideLoading(
                        cameUpAt = cameUpAt,
                        now = currentMinute(),
                        formatTime = formatTime,
                    )
                    guide.channels.isEmpty() -> GuideMessage(
                        stringResource(R.string.no_channels),
                        stringResource(R.string.no_channels_about),
                        listOf(
                            MenuItem(stringResource(R.string.play_store)) {
                                opening(getString(R.string.play_store)) { app.opener.openApp(SearchIn.PLAY_STORE) }
                            },
                            MenuItem(stringResource(R.string.tv_settings)) {
                                opening(getString(R.string.tv_settings)) { app.opener.open(TvSetting.TV) }
                            },
                            MenuItem(stringResource(R.string.more_channels)) { startActivity(SettingsActivity.moreChannelsIntent(this)) },
                        ),
                    )
                    channels.size == 0 && lineup.filter != GuideFilter.ALL -> if (lineup.isLoading && lineup.filter.kind != null) {
                        GuideLoading(cameUpAt = cameUpAt, now = currentMinute(), formatTime = formatTime)
                    } else {
                        GuideMessage(
                            stringResource(
                                when (lineup.filter) {
                                    GuideFilter.FILMS -> R.string.no_movies_listed
                                    GuideFilter.SPORT -> R.string.no_sport_listed
                                    else -> R.string.no_favorite_channels
                                },
                            ),
                            null,
                            listOf(MenuItem(stringResource(R.string.show_all_channels)) { filter(GuideFilter.ALL) }),
                        )
                    }
                    channels.size == 0 -> GuideMessage(
                        stringResource(R.string.channels_hidden),
                        null,
                        listOf(MenuItem(stringResource(R.string.show_hidden_channels), ::showHidden)),
                    )
                    else -> {
                        GuideScreen(
                            channels,
                            cameUpAt = cameUpAt,
                            now = currentMinute(),
                            formatTime = formatTime,
                            actions = this,
                            sources = sources,
                            channelApps = channelApps,
                            arrangement = lineup.arrangement,
                            hasHidden = lineup.hasHidden,
                            loading = lineup.isLoading,
                            filter = lineup.filter,
                            canFollow = canFollow,
                            reminders = reminders,
                            isCovered = explainingBanner,
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // First, as the rows ask for their logos again once the time changes.
        app.art.lookForLogosAgain()
        cameUpAt = System.currentTimeMillis()
        app.guideFilter.update { (filter, _) -> filter to cameUpAt }
        app.home.needed()
        app.refreshGuide()
        lifecycleScope.launch { app.tellyport.prepare() }
    }

    override fun watch(channel: LiveChannel, title: String?) = opening(channel.label) { app.opener.openLiveChannel(channel, title) }

    override fun filter(filter: GuideFilter) { app.guideFilter.value = filter to cameUpAt }

    private var following: Job? = null

    override fun follow(program: GuideProgram) {
        if (following?.isActive == true) return
        following = lifecycleScope.launch {
            app.followShow(program.showName, program.art, packageName = null)?.let { Toast.makeText(this@LiveTvActivity, it, Toast.LENGTH_LONG).show() }
        }
    }

    override fun remind(channel: GuideChannel, program: GuideProgram) {
        asking = Reminders.of(channel, program)
        lifecycleScope.launch {
            when {
                ReminderNotice.canShowBanner(this@LiveTvActivity) -> saveReminder()
                app.home.state.first().declinedReminderBanner -> askToNotify()
                else -> explainingBanner = true
            }
        }
    }

    override fun cancelReminder(channel: GuideChannel, program: GuideProgram) {
        lifecycleScope.launch {
            if (!app.reminders.cancel(channel.key, program.startMillis)) say(R.string.reminder_not_saved)
        }
    }

    private fun openBannerAccess() {
        explainingBanner = false
        try {
            askForBanner.launch(ReminderNotice.bannerAccess(this))
        } catch (e: ActivityNotFoundException) {
            TellypadLog.failure(e, "reminders: this TV has no screen to allow showing over other apps")
            // Nothing to come back for: it would be the same next time.
            app.home.declineReminderBanner()
            askToNotify()
        }
    }

    private fun askToNotify() {
        lifecycleScope.launch {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !ReminderNotice.canNotify(this@LiveTvActivity)) {
                askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                saveReminder()
            }
        }
    }

    /** Saves what was asked for, unless there's no way it could show. */
    private fun saveReminder() {
        val reminder = asking ?: return
        asking = null
        // Finished, and said, even if Live TV closes meanwhile.
        app.appScope.launch(Dispatchers.Main) {
            val overApps = ReminderNotice.canShowBanner(app)
            say(
                when {
                    !overApps && !ReminderNotice.canNotify(app) -> R.string.reminder_not_allowed
                    !app.reminders.set(reminder) -> R.string.reminder_not_saved
                    overApps -> R.string.reminder_set
                    else -> R.string.reminder_set_notification
                },
            )
        }
    }

    private fun say(what: Int) = Toast.makeText(app, what, Toast.LENGTH_LONG).show()

    override fun setFavorite(channel: GuideChannel, favorite: Boolean) = app.home.setFavoriteChannel(channel.key, favorite)

    override suspend fun move(channel: GuideChannel, beside: GuideChannel, after: Boolean): Boolean {
        val all = (app.lineup.value?.guide as? GuideState.Channels)?.channels.orEmpty()
        val saved = app.home.moveChannel(all, channel.key, beside.key, after)
        if (!saved) Toast.makeText(this, R.string.move_not_saved, Toast.LENGTH_LONG).show()
        return saved
    }

    override fun hide(channel: GuideChannel) = app.home.hideChannel(channel.key)

    override fun showHidden() = app.home.showHiddenChannels()

    /** Runs [open], and says so if nothing opened. */
    private fun opening(what: String, open: suspend () -> Boolean) {
        lifecycleScope.launch {
            if (!open()) Toast.makeText(this@LiveTvActivity, getString(R.string.could_not_open, what), Toast.LENGTH_LONG).show()
        }
    }

    private companion object {
        const val ASKING = "asking"
        const val EXPLAINING = "explaining"
    }
}
