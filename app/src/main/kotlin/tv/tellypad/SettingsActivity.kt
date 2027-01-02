package tv.tellypad

import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.mikelward.androidlog.android.DebugReport
import com.mikelward.androidlog.android.ShareOutcome
import com.mikelward.androidlog.safe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.tellypad.apps.ButtonService
import tv.tellypad.apps.PlaybackListener
import tv.tellypad.apps.ReminderNotice
import tv.tellypad.apps.SharedWatching
import tv.tellypad.apps.Tellyport
import tv.tellypad.ui.badgeLabel
import tv.tellypad.apps.installedServices
import tv.tellypad.core.AppSort
import tv.tellypad.core.AustralianGuide
import tv.tellypad.core.AustrianGuide
import tv.tellypad.core.GameTitleStyle
import tv.tellypad.core.GermanGuide
import tv.tellypad.core.HomeLayout
import tv.tellypad.core.HomeSection
import tv.tellypad.core.NewZealandGuide
import tv.tellypad.core.PbsGuide
import tv.tellypad.core.Services
import tv.tellypad.core.Setup
import tv.tellypad.core.SetupAccess
import tv.tellypad.core.SetupHint
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.TvSetting
import tv.tellypad.core.ListedGuide
import tv.tellypad.core.UkGuide
import tv.tellypad.core.tuner
import tv.tellypad.data.SavedState
import tv.tellypad.ui.AboutScreen
import tv.tellypad.ui.AboutScreenRows
import tv.tellypad.ui.KeyEntry
import tv.tellypad.ui.MenuItem
import tv.tellypad.ui.Opens
import tv.tellypad.ui.SettingItem
import tv.tellypad.ui.SettingsScreen
import tv.tellypad.ui.SideMenu
import tv.tellypad.ui.TellypadTheme
import tv.tellypad.ui.kindName
import tv.tellypad.ui.about
import tv.tellypad.ui.isTv
import tv.tellypad.ui.title

class SettingsActivity : ComponentActivity() {
    private val app get() = application as TellypadApp
    private var watchingAvailable by mutableStateOf(true)
    private var sharesWatching by mutableStateOf(false)
    private var remembersPlaying by mutableStateOf(false)
    private var showsBattery by mutableStateOf(false)
    private var remindsOverApps by mutableStateOf(false)

    /** Whether [refresh] has found out what Android allows. */
    private var accessKnown by mutableStateOf(false)
    private var usesVoice by mutableStateOf(false)

    /** Null without Tellyport; otherwise whether Tellypad may ask it. */
    private var opensInRegion by mutableStateOf<Pair<Tellyport.Install, Boolean>?>(null)

    private val askForTellyport = registerForActivityResult(RequestPermission()) { allowed ->
        handlePermissionResult(opensInRegion?.first?.permission, allowed, R.string.app_info_tellyport)
    }

    private val askForBluetooth = registerForActivityResult(RequestPermission()) { allowed ->
        handlePermissionResult(android.Manifest.permission.BLUETOOTH_CONNECT, allowed, R.string.app_info_bluetooth)
    }

    private val askForAppPickerVoice = registerForActivityResult(RequestPermission()) { allowed ->
        if (allowed) startAppPickerVoice()
    }

    private val askForPermissions = registerForActivityResult(RequestMultiplePermissions()) { results ->
        val granted = results.values.count { it }
        val denied = results.filterValues { !it }.keys
        val fallback = granted == 0 && denied.isNotEmpty() && denied.none { shouldShowRequestPermissionRationale(it) }
        val detail = results.entries.joinToString { (perm, ok) ->
            if (ok) "$perm=granted" else "$perm=denied(rationale=${shouldShowRequestPermissionRationale(perm)})"
        }
        TellypadLog.event(
            "setup: %s of %s runtime permissions allowed [%s] (fallbackAppInfo=%s)",
            safe(granted),
            safe(results.size),
            safe(detail),
            safe(fallback),
        )
        if (fallback) openAppInfo(R.string.app_info_permissions)
        refresh(advanceSetup = granted > 0)
    }

    private enum class Page { MAIN, SETUP, HOME_GROUP, MOVIES_GROUP, LIVE_TV_GROUP, YOUTUBE_GROUP, SEARCH_GROUP, REMOTE_GROUP, ACCOUNT_GROUP, MIC_BUTTON, BUTTON_SHORTCUTS, CAPTURE_BUTTON_SHORTCUT, BUTTON_SHORTCUT_DETAIL, BUTTON_SHORTCUT_ACTION, BUTTON_SHORTCUT_APP, DEFAULT_ASSISTANT, PROFILES, PROFILE_NAME, SERVICES, CHANNELS, OTHER_APPS, KEY, OMDB_KEY, YOUTUBE_KEY, YOUTUBE_PLAYLIST, STREAMING_AVAILABILITY_KEY, PHONE_KEYS, BUTTONS, LAYOUT, LIBRARY, LIBRARY_URL, LIBRARY_TOKEN, SPORTS, SPORT_CATEGORY, SPORT_LEAGUE, FOLLOWED_SHOWS, FOLLOWED_CHANNELS, MORE_CHANNELS, GUIDE, GUIDE_GROUP, GUIDE_ADDRESS, LOCAL_TUNER, LOCAL_TUNER_URL, LOCAL_TUNER_TOKEN, TRANSFER, SYNC, ABOUT, BUG_REPORT }

    /** The page Settings opened on, which Back leaves from. */
    private var rootPage = Page.MAIN
    private var page by mutableStateOf(Page.MAIN)

    /** The page that led to this one, which Back returns to. */
    private var parent = Page.MAIN
    private var editingSection by mutableStateOf<HomeSection?>(null)
    private var unfollowingSeries by mutableStateOf<tv.tellypad.core.FollowedSeries?>(null)
    private var unfollowingYouTubeChannel by mutableStateOf<tv.tellypad.core.FollowedYouTubeChannel?>(null)
    private var youtubeMenuOpen by mutableStateOf(false)
    private var youtubeBusy by mutableStateOf(false)
    private var youtubeStatus by mutableStateOf<String?>(null)
    private var pendingYouTubeAccount: String? = null
    private var pendingYouTubeProfileId: String? = null
    private var editingProfileId by mutableStateOf<String?>(null)
    private var menuProfileId by mutableStateOf<String?>(null)
    private var lastMenuProfileId by mutableStateOf<String?>(null)

    /** The service whose menu is showing, by ID, and the last one whose menu was. */
    private var movingService by mutableStateOf<String?>(null)
    private var lastMovedService: String? = null
    private var lastEditedSection by mutableStateOf<HomeSection?>(null)

    private var usesButtons by mutableStateOf(false)
    private var isDefaultAssistant by mutableStateOf(false)
    private var pendingAccess: SetupAccess? = null
    private var lastLoggedAccessSnapshot: String? = null
    private var setupHint by mutableStateOf<SetupHint?>(null)
    private var setupFocusVersion by mutableIntStateOf(0)

    /** Turns on the setting the user asked for, once they agree to what it needs. */
    private var onAgree: () -> Unit = {}

    /** The group last opened from the first screen, to come back to. Not its row, as Setup's comes and goes. */
    private var leftMain = Page.MAIN

    /** The row that led to another page, for a group of settings. */
    private var left = 0

    /** The same, for the setup checklist, and the page that led to it. */
    private var leftSetup = 0
    private var setupFrom = Page.MAIN

    /** The row last left in Mic button, and the page that led there. */
    private var leftMic = 0
    private var micFrom = Page.REMOTE_GROUP
    private var shortcutCaptureReserved by mutableStateOf(false)
    private var editingShortcutButton by mutableStateOf<tv.tellypad.core.RemoteButton?>(null)
    private var editingShortcutIsHold by mutableStateOf(false)
    private var appPickerQuery by mutableStateOf("")
    private var appPickerListening by mutableStateOf(false)
    private val appPickerVoice by lazy {
        tv.tellypad.apps.Voice(
            this,
            object : tv.tellypad.apps.Voice.Listener {
                override fun onHearing(text: String) {
                    appPickerQuery = text
                }

                override fun onHeard(text: String) {
                    appPickerQuery = text
                    appPickerListening = false
                }

                override fun onNothingHeard() {
                    appPickerListening = false
                }
            },
        )
    }

    /** The app whose channels are showing, by service ID and name, and its row in Your services. */
    private var channelsApp by mutableStateOf("" to "")
    private var otherAppsSnapshot by mutableStateOf<List<tv.tellypad.core.TvApp>>(emptyList())
    private var leftServices = 0
    private var leftLibrary = 0

    /** The media server being set up, which stays while neither search nor Live TV uses it, and the page that led there. */
    private var libraryKind by mutableStateOf<tv.tellypad.core.MediaServerKind?>(null)
    private var libraryFrom = Page.MOVIES_GROUP
    private var leftMoreChannels = 0
    private var leftLocalTuner = 0
    private var leftSports = 0
    private var leftSportCategory = 0

    /** The guide being set in More channels, and the state whose stations are showing. */
    private var selectedGuide by mutableStateOf(ListedGuide.all.first())
    private var selectedGroup by mutableStateOf<String?>(null)
    private data class CheckedKey(val key: String, val result: tv.tellypad.data.KeyCheckResult)

    private var selectedSportCategory by mutableStateOf<tv.tellypad.core.SportCategory?>(null)
    private var selectedLeague by mutableStateOf<tv.tellypad.core.SportLeague?>(null)
    private var leftAbout = 0
    private var keyStatus by mutableStateOf<Map<tv.tellypad.data.ApiKeyKind, CheckedKey>>(emptyMap())
    private val keyCheckJobs = mutableMapOf<tv.tellypad.data.ApiKeyKind, kotlinx.coroutines.Job>()

    private val askForWatching = registerForActivityResult(RequestPermission()) { allowed ->
        // Refused for good, Android stops asking: its own page is then the only way.
        handlePermissionResult(SharedWatching.PERMISSION, allowed, R.string.app_info_watching)
    }

    private val chooseYouTubeAccount = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val originProfileId = pendingYouTubeProfileId
        if (result.resultCode != RESULT_OK) {
            pendingYouTubeAccount = null
            pendingYouTubeProfileId = null
            youtubeBusy = false
            return@registerForActivityResult
        }
        val picked = result.data
            ?.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME)
            ?.trim()
            ?.ifEmpty { null }
        if (picked == null) {
            pendingYouTubeAccount = null
            pendingYouTubeProfileId = null
            youtubeBusy = false
            youtubeStatus = getString(R.string.youtube_subscriptions_failed)
            return@registerForActivityResult
        }
        authorizeYouTube(picked, originProfileId)
    }

    private val askYouTubeConsent = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val accountHint = pendingYouTubeAccount
        val originProfileId = pendingYouTubeProfileId
        pendingYouTubeAccount = null
        pendingYouTubeProfileId = null
        if (result.resultCode != RESULT_OK) {
            youtubeBusy = false
            return@registerForActivityResult
        }
        when (val auth = app.youtubeAuth.fromActivityResult(this, result.data)) {
            is tv.tellypad.data.YouTubeAuthResult.Authorized -> {
                importYouTubeWithToken(auth.accessToken, auth.accountName ?: accountHint, originProfileId)
            }
            tv.tellypad.data.YouTubeAuthResult.Canceled -> youtubeBusy = false
            is tv.tellypad.data.YouTubeAuthResult.NeedsConsent,
            tv.tellypad.data.YouTubeAuthResult.Failed,
            -> {
                youtubeBusy = false
                youtubeStatus = getString(R.string.youtube_subscriptions_failed)
            }
        }
    }

    private fun connectYouTube(accountName: String?, originProfileId: String?) {
        youtubeBusy = true
        youtubeStatus = null
        pendingYouTubeAccount = accountName
        pendingYouTubeProfileId = originProfileId
        if (accountName == null) {
            val picker = app.youtubeAuth.chooseAccountIntent()
            if (picker != null) {
                try {
                    chooseYouTubeAccount.launch(picker)
                    return
                } catch (e: Exception) {
                    TellypadLog.failure(e, "youtube-auth: couldn't launch Google account picker")
                    pendingYouTubeAccount = null
                    pendingYouTubeProfileId = null
                    youtubeBusy = false
                    youtubeStatus = getString(R.string.youtube_subscriptions_failed)
                    return
                }
            }
        }
        authorizeYouTube(accountName, originProfileId)
    }

    private fun authorizeYouTube(accountName: String?, originProfileId: String?) {
        youtubeBusy = true
        pendingYouTubeAccount = accountName
        pendingYouTubeProfileId = originProfileId
        lifecycleScope.launch {
            when (val auth = app.youtubeAuth.authorize(this@SettingsActivity, accountName)) {
                is tv.tellypad.data.YouTubeAuthResult.Authorized -> {
                    pendingYouTubeAccount = null
                    pendingYouTubeProfileId = null
                    importYouTubeWithToken(auth.accessToken, auth.accountName ?: accountName, originProfileId)
                }
                is tv.tellypad.data.YouTubeAuthResult.NeedsConsent -> {
                    try {
                        askYouTubeConsent.launch(
                            androidx.activity.result.IntentSenderRequest.Builder(auth.intentSender).build(),
                        )
                    } catch (e: Exception) {
                        TellypadLog.failure(e, "youtube-auth: couldn't launch consent screen")
                        pendingYouTubeAccount = null
                        pendingYouTubeProfileId = null
                        youtubeBusy = false
                        youtubeStatus = getString(R.string.youtube_subscriptions_failed)
                    }
                }
                tv.tellypad.data.YouTubeAuthResult.Canceled -> {
                    pendingYouTubeAccount = null
                    pendingYouTubeProfileId = null
                    youtubeBusy = false
                }
                tv.tellypad.data.YouTubeAuthResult.Failed -> {
                    pendingYouTubeAccount = null
                    pendingYouTubeProfileId = null
                    youtubeBusy = false
                    youtubeStatus = getString(R.string.youtube_subscriptions_failed)
                }
            }
        }
    }

    private fun importYouTubeWithToken(accessToken: String, accountName: String?, originProfileId: String?) {
        youtubeBusy = true
        lifecycleScope.launch {
            try {
                val channels = app.youtubeSubscriptions.listSubscriptions(accessToken)
                when (
                    val result = app.home.importYouTubeSubscriptions(
                        accountName = accountName,
                        channels = channels,
                        feedSource = app.youtubeFeeds,
                        expectedProfileId = originProfileId,
                        checkProfile = true,
                    )
                ) {
                    is HomeModel.YouTubeImportResult.Saved -> {
                        youtubeStatus = if (result.addedCount > 0) {
                            getString(R.string.youtube_subscriptions_imported, result.addedCount)
                        } else {
                            getString(R.string.youtube_subscriptions_up_to_date)
                        }
                    }
                    HomeModel.YouTubeImportResult.ProfileChanged -> youtubeStatus = null
                    HomeModel.YouTubeImportResult.Failed -> {
                        youtubeStatus = getString(R.string.youtube_subscriptions_failed)
                    }
                }
            } catch (e: java.io.IOException) {
                TellypadLog.failure(e, "youtube-subs: couldn't import subscriptions")
                youtubeStatus = getString(R.string.youtube_subscriptions_failed)
            } finally {
                youtubeBusy = false
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.home.needed()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Choosing a YouTube account leaves Tellypad, and comes back to this page for the result.
        if (page == Page.YOUTUBE_GROUP) outState.putString(STATE_PAGE, page.name)
        outState.putString(STATE_PENDING_YOUTUBE_ACCOUNT, pendingYouTubeAccount)
        outState.putString(STATE_PENDING_YOUTUBE_PROFILE, pendingYouTubeProfileId)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        rootPage = when {
            intent.getBooleanExtra(EXTRA_SETUP, false) -> Page.SETUP
            intent.getBooleanExtra(EXTRA_UPDATE, false) -> Page.ABOUT
            intent.getBooleanExtra(EXTRA_MORE_CHANNELS, false) -> Page.MORE_CHANNELS
            intent.getBooleanExtra(EXTRA_PROFILES, false) -> Page.PROFILES
            else -> Page.MAIN
        }
        page = rootPage
        savedInstanceState?.let { saved ->
            if (saved.getString(STATE_PAGE) == Page.YOUTUBE_GROUP.name) {
                page = Page.YOUTUBE_GROUP
                leftMain = Page.YOUTUBE_GROUP
            }
            pendingYouTubeAccount = saved.getString(STATE_PENDING_YOUTUBE_ACCOUNT)
            pendingYouTubeProfileId = saved.getString(STATE_PENDING_YOUTUBE_PROFILE)
        }
        // Opened for the update, so that's what's selected.
        if (rootPage == Page.ABOUT) leftAbout = AboutScreenRows.UPDATES
        setContent {
            val loaded by app.home.state.collectAsStateWithLifecycle(null)
            val state = loaded ?: SavedState()
            TellypadTheme(
                profileColorSlot = state.activeProfile?.colorSlot,
                lightTheme = state.activeProfile?.lightTheme == true,
            ) {
                val home by app.home.home.collectAsStateWithLifecycle()
                val updateState by app.updater.state.collectAsStateWithLifecycle()
                val newVersion by app.newVersion.collectAsStateWithLifecycle()
                BackHandler(page != rootPage) {
                    editingSection = null
                    unfollowingSeries = null
                    unfollowingYouTubeChannel = null
                    movingService = null
                    menuProfileId = null
                    page = when (page) {
                        Page.CHANNELS -> Page.SERVICES
                        Page.PROFILE_NAME -> Page.PROFILES
                        Page.LIBRARY_URL, Page.LIBRARY_TOKEN -> Page.LIBRARY
                        Page.GUIDE, Page.LOCAL_TUNER -> Page.MORE_CHANNELS
                        Page.LOCAL_TUNER_URL, Page.LOCAL_TUNER_TOKEN -> Page.LOCAL_TUNER
                        Page.GUIDE_GROUP, Page.GUIDE_ADDRESS -> Page.GUIDE
                        Page.SPORT_LEAGUE -> if ((selectedSportCategory?.leagues?.size ?: 0) > 1) Page.SPORT_CATEGORY else Page.SPORTS
                        Page.SPORT_CATEGORY -> Page.SPORTS
                        Page.BUG_REPORT -> {
                            leftAbout = AboutScreenRows.BUG_REPORT
                            Page.ABOUT
                        }
                        Page.SETUP -> setupFrom
                        Page.MIC_BUTTON -> micFrom
                        Page.BUTTON_SHORTCUTS -> Page.REMOTE_GROUP
                        Page.CAPTURE_BUTTON_SHORTCUT, Page.BUTTON_SHORTCUT_DETAIL -> Page.BUTTON_SHORTCUTS
                        Page.BUTTON_SHORTCUT_ACTION -> Page.BUTTON_SHORTCUT_DETAIL
                        Page.BUTTON_SHORTCUT_APP -> {
                            stopAppPickerVoice()
                            Page.BUTTON_SHORTCUT_ACTION
                        }
                        Page.LIBRARY -> libraryFrom
                        Page.HOME_GROUP, Page.MOVIES_GROUP, Page.LIVE_TV_GROUP, Page.YOUTUBE_GROUP, Page.SEARCH_GROUP, Page.REMOTE_GROUP, Page.ACCOUNT_GROUP -> Page.MAIN
                        else -> parent
                    }
                }
                when (page) {
                    // Waits for what's saved and allowed, which says whether Setup is first, so the rows don't move.
                    Page.MAIN -> if (loaded != null && accessKnown) {
                        val groups = groups(state, home, newVersion != null)
                        SettingsScreen(
                            stringResource(R.string.tellypad_settings),
                            groups.map { it.second },
                            groups.indexOfFirst { (group, _) -> group == leftMain }.coerceAtLeast(0),
                        )
                    }
                    Page.HOME_GROUP -> GroupPage(R.string.settings_home, homeItems(state, home))
                    Page.MOVIES_GROUP -> GroupPage(R.string.settings_movies, movieItems(state, home))
                    Page.LIVE_TV_GROUP -> GroupPage(R.string.settings_live_tv, liveTvItems(state))
                    Page.YOUTUBE_GROUP -> YouTubePage(state)
                    Page.SEARCH_GROUP -> GroupPage(R.string.settings_search, searchItems(state))
                    Page.REMOTE_GROUP -> GroupPage(R.string.settings_remote, remoteItems(state, home))
                    Page.ACCOUNT_GROUP -> GroupPage(R.string.settings_account, accountItems(state))
                    Page.MIC_BUTTON -> SettingsScreen(stringResource(R.string.settings_mic_button), micItems(state), leftMic)
                    Page.BUTTON_SHORTCUTS -> key(state.buttonShortcuts.size) {
                        SettingsScreen(stringResource(R.string.button_shortcuts), buttonShortcutItems(state, home))
                    }
                    Page.CAPTURE_BUTTON_SHORTCUT -> CaptureButtonShortcutPage()
                    Page.BUTTON_SHORTCUT_DETAIL -> editingShortcutButton?.let { button ->
                        val shortcut = state.buttonShortcuts.firstOrNull { it.button.sameAs(button) }
                        key(shortcut != null) {
                            SettingsScreen(
                                remoteButtonLabel(button),
                                buttonShortcutDetailItems(state, home, button),
                            )
                        }
                    }
                    Page.BUTTON_SHORTCUT_ACTION -> editingShortcutButton?.let { button ->
                        val slotTitle = stringResource(
                            if (editingShortcutIsHold) R.string.button_shortcut_hold else R.string.button_shortcut_press,
                        )
                        SettingsScreen(
                            "${remoteButtonLabel(button)} · $slotTitle",
                            buttonShortcutActionItems(state, home, button, editingShortcutIsHold),
                            about = stringResource(R.string.button_shortcut_action_title),
                        )
                    }
                    Page.BUTTON_SHORTCUT_APP -> editingShortcutButton?.let { button ->
                        ButtonShortcutAppPickerPage(state, home, button, editingShortcutIsHold)
                    }
                    Page.DEFAULT_ASSISTANT -> DefaultAssistantPage()
                    Page.PROFILES -> ProfilesPage(state)
                    Page.PROFILE_NAME -> {
                        val targetId = editingProfileId
                        val initial = targetId?.let { id -> state.profiles.firstOrNull { it.id == id }?.name }.orEmpty()
                        val emptyError = stringResource(R.string.profile_name_empty)
                        val defaultName = stringResource(R.string.profile_default_name)
                        KeyEntry(
                            label = stringResource(R.string.profile_name_enter),
                            initial = initial,
                            secret = false,
                            validate = { entered -> emptyError.takeIf { tv.tellypad.core.Profiles.sanitizeName(entered).isEmpty() } },
                        ) { entered ->
                            if (targetId == null) {
                                app.home.addProfile(entered, defaultName = defaultName)
                            } else {
                                app.home.renameProfile(targetId, entered)
                            }
                            editingProfileId = null
                            page = Page.PROFILES
                        }
                    }
                    Page.SETUP -> {
                        val rows = setupItems(state, home)
                        val titleRes = if (rootPage == Page.SETUP && !state.setupBannerDismissed) R.string.setup_welcome_title else R.string.setup_title
                        val about = setupHint?.let { stringResource(hintString(it)) } ?: stringResource(R.string.setup_about)
                        key(setupFocusVersion) {
                            SettingsScreen(
                                stringResource(titleRes),
                                rows,
                                leftSetup.coerceIn(0, rows.lastIndex.coerceAtLeast(0)),
                                about = about,
                            )
                        }
                    }
                    Page.SERVICES -> ServicesPage(state, home)
                    Page.CHANNELS -> SettingsScreen(
                        stringResource(R.string.app_channels, channelsApp.second),
                        channels(state),
                        about = stringResource(R.string.app_channels_about),
                    )
                    Page.OTHER_APPS -> SettingsScreen(
                        stringResource(R.string.other_apps_setting),
                        otherAppsItems(state, home),
                        about = stringResource(R.string.other_apps_about),
                    )
                    Page.BUTTONS -> SettingsScreen(stringResource(R.string.buttons_title), consent(), about = stringResource(R.string.buttons_consent))
                    Page.LAYOUT -> LayoutPage(state.homeLayout)
                    Page.LIBRARY -> {
                        val rows = libraryItems(state)
                        SettingsScreen(
                            stringResource(R.string.personal_library),
                            rows,
                            leftLibrary.coerceIn(0, rows.lastIndex.coerceAtLeast(0)),
                            about = stringResource(R.string.personal_library_about),
                        )
                    }
                    Page.SPORTS -> {
                        val rows = sportsItems(state)
                        SettingsScreen(
                            stringResource(R.string.sports_and_leagues),
                            rows,
                            leftSports.coerceIn(0, rows.lastIndex.coerceAtLeast(0)),
                            about = stringResource(R.string.sports_and_leagues_about),
                        )
                    }
                    Page.SPORT_CATEGORY -> selectedSportCategory?.let { category ->
                        val rows = sportCategoryItems(category, state)
                        SettingsScreen(
                            category.name,
                            rows,
                            leftSportCategory.coerceIn(0, rows.lastIndex.coerceAtLeast(0)),
                        )
                    }
                    Page.SPORT_LEAGUE -> selectedLeague?.let { league -> SportLeaguePage(league, state) }
                    Page.FOLLOWED_SHOWS -> FollowedShowsPage(state)
                    Page.FOLLOWED_CHANNELS -> FollowedChannelsPage(state)
                    Page.LIBRARY_URL -> {
                        val invalidAddress = stringResource(R.string.media_server_address_invalid)
                        PhoneKeyEntry(
                            label = stringResource(R.string.media_server_address_enter),
                            initial = libraryConfig(state)?.url.orEmpty(),
                            secret = false,
                            validate = { entered ->
                                if (entered.isNotEmpty() && tv.tellypad.core.PersonalLibrary.normalizeBaseUrl(entered) == null) {
                                    invalidAddress
                                } else {
                                    null
                                }
                            },
                        ) { entered ->
                            val current = libraryConfig(state)
                            if (current != null && entered.isNotEmpty()) {
                                val normalized = tv.tellypad.core.PersonalLibrary.normalizeBaseUrl(entered) ?: entered
                                app.home.setMediaServer(current.copy(url = normalized))
                            }
                            page = Page.LIBRARY
                        }
                    }
                    Page.LIBRARY_TOKEN -> PhoneKeyEntry(
                        label = stringResource(R.string.media_server_token_enter),
                        secret = true,
                    ) { entered ->
                        val current = libraryConfig(state)
                        if (current != null && entered.isNotEmpty()) {
                            app.home.setMediaServer(current.copy(token = entered))
                        }
                        page = Page.LIBRARY
                    }
                    Page.ABOUT -> AboutScreen(
                        version = BuildConfig.VERSION_NAME,
                        buildAge = tv.tellypad.core.Updates.formatBuildAge(BuildConfig.BUILD_TIME_MILLIS, System.currentTimeMillis()),
                        updateState = updateState,
                        isDebug = app.updater.isDebug,
                        onUpdateAction = { handleUpdateAction(updateState) },
                        onGetTellyport = { opening(getString(R.string.tellyport)) { app.opener.openPlayStore("tv.tellyport") } },
                        checksForUpdates = state.checksForUpdates,
                        onChecksForUpdates = { app.home.setChecksForUpdates(!state.checksForUpdates) },
                        onBugReport = { if (isTv) page = Page.BUG_REPORT else shareBugReport(state, home) },
                        start = leftAbout,
                    )
                    Page.BUG_REPORT -> PhoneBugReport(state, home)
                    Page.KEY -> PhoneKeyEntry(
                        label = stringResource(R.string.tmdb_key_enter),
                        secret = true,
                    ) { key ->
                        if (key.isNotEmpty()) {
                            app.home.setTmdbKey(key)
                            checkSavedKey(tv.tellypad.data.ApiKeyKind.TMDB, key)
                        }
                        page = parent
                    }
                    Page.OMDB_KEY -> PhoneKeyEntry(
                        label = stringResource(R.string.omdb_key_enter),
                        secret = true,
                    ) { key ->
                        app.home.setOmdbKey(key)
                        checkSavedKey(tv.tellypad.data.ApiKeyKind.OMDB, key)
                        page = parent
                    }
                    Page.YOUTUBE_KEY -> PhoneKeyEntry(
                        label = stringResource(R.string.youtube_key_enter),
                        secret = true,
                    ) { key ->
                        app.home.setYoutubeKey(key)
                        checkSavedKey(tv.tellypad.data.ApiKeyKind.YOUTUBE, key)
                        page = parent
                    }
                    Page.YOUTUBE_PLAYLIST -> {
                        val wlError = stringResource(R.string.youtube_playlist_wl_error)
                        val invalidError = stringResource(R.string.youtube_playlist_invalid)
                        PhoneKeyEntry(
                            label = stringResource(R.string.youtube_playlist_enter),
                            initial = state.youtubePlaylistId.orEmpty(),
                            secret = false,
                            validate = { raw ->
                                if (raw.trim().isEmpty()) {
                                    null
                                } else {
                                    when (tv.tellypad.core.YouTubePlaylists.parse(raw)) {
                                        is tv.tellypad.core.YouTubePlaylists.ParseResult.Valid -> null
                                        tv.tellypad.core.YouTubePlaylists.ParseResult.BuiltInWatchLater -> wlError
                                        tv.tellypad.core.YouTubePlaylists.ParseResult.Invalid -> invalidError
                                    }
                                }
                            },
                        ) { entered ->
                            val trimmed = entered.trim()
                            if (trimmed.isEmpty()) {
                                app.home.setYouTubePlaylist(null)
                            } else {
                                val parsed = tv.tellypad.core.YouTubePlaylists.parse(trimmed)
                                if (parsed is tv.tellypad.core.YouTubePlaylists.ParseResult.Valid) {
                                    app.home.setYouTubePlaylist(parsed.playlistId, app.youtubeFeeds)
                                }
                            }
                            page = parent
                        }
                    }
                    Page.STREAMING_AVAILABILITY_KEY -> PhoneKeyEntry(
                        label = stringResource(R.string.streaming_availability_key_enter),
                        secret = true,
                    ) { key ->
                        app.home.setStreamingAvailabilityKey(key)
                        checkSavedKey(tv.tellypad.data.ApiKeyKind.STREAMING_AVAILABILITY, key)
                        page = parent
                    }
                    Page.PHONE_KEYS -> PhoneKeysSetup(state)
                    Page.MORE_CHANNELS -> {
                        val rows = moreChannelsItems(state)
                        SettingsScreen(
                            stringResource(R.string.more_channels),
                            rows,
                            leftMoreChannels.coerceIn(0, rows.lastIndex.coerceAtLeast(0)),
                            about = stringResource(R.string.more_channels_about),
                        )
                    }
                    Page.GUIDE -> GuidePage(state.listings(selectedGuide))
                    Page.GUIDE_GROUP -> {
                        val places = selectedGuide.places.filter { it.group == selectedGroup }
                        val address = state.listings(selectedGuide)
                        SettingsScreen(
                            selectedGroup.orEmpty(),
                            places.map { place -> choice(place.name, place.address == address) { chooseListings(place.address) } },
                            places.indexOfFirst { it.address == address }.coerceAtLeast(0),
                        )
                    }
                    Page.GUIDE_ADDRESS -> {
                        val invalidAddress = stringResource(R.string.listings_address_invalid)
                        PhoneKeyEntry(
                            label = stringResource(R.string.listings_address_enter),
                            initial = state.listings(selectedGuide).orEmpty(),
                            secret = false,
                            validate = { entered -> invalidAddress.takeIf { ListedGuide.address(entered) == null } },
                        ) { entered -> chooseListings(ListedGuide.address(entered)) }
                    }
                    Page.LOCAL_TUNER -> {
                        val rows = localTunerItems(state)
                        SettingsScreen(
                            stringResource(R.string.local_tuner),
                            rows,
                            leftLocalTuner.coerceIn(0, rows.lastIndex.coerceAtLeast(0)),
                            about = stringResource(R.string.local_tuner_about),
                        )
                    }
                    Page.LOCAL_TUNER_URL -> {
                        val invalidAddress = stringResource(R.string.media_server_address_invalid)
                        PhoneKeyEntry(
                            label = stringResource(R.string.local_tuner_address_enter),
                            initial = standaloneTuner(state)?.url.orEmpty(),
                            secret = false,
                            validate = { entered ->
                                if (entered.isNotEmpty() && tv.tellypad.core.PersonalLibrary.normalizeBaseUrl(entered) == null) {
                                    invalidAddress
                                } else {
                                    null
                                }
                            },
                        ) { entered ->
                            val current = standaloneTuner(state)
                            if (current != null && entered.isNotEmpty()) {
                                val normalized = tv.tellypad.core.PersonalLibrary.normalizeBaseUrl(entered) ?: entered
                                app.home.setLocalTuner(current.copy(url = normalized))
                            }
                            page = Page.LOCAL_TUNER
                        }
                    }
                    Page.LOCAL_TUNER_TOKEN -> PhoneKeyEntry(
                        label = stringResource(R.string.local_tuner_login_enter),
                        secret = true,
                    ) { entered ->
                        standaloneTuner(state)?.let { app.home.setLocalTuner(it.copy(token = entered)) }
                        page = Page.LOCAL_TUNER
                    }
                    Page.TRANSFER -> PhoneTransferSettings(
                        state = state,
                        onImported = { bundle ->
                            lifecycleScope.launch {
                                if (app.home.importSettingsNow(bundle)) {
                                    clearKeyChecks()
                                    Toast.makeText(this@SettingsActivity, R.string.transfer_settings_imported, Toast.LENGTH_SHORT).show()
                                    page = parent
                                } else {
                                    Toast.makeText(this@SettingsActivity, R.string.transfer_settings_failed, Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        onDone = { page = parent },
                    )
                    Page.SYNC -> {
                        val syncUser by app.sync.user.collectAsStateWithLifecycle()
                        val syncStatus by app.sync.status.collectAsStateWithLifecycle()
                        key(syncUser?.uid) {
                            SettingsScreen(
                                stringResource(R.string.sync_settings),
                                syncItems(syncUser, syncStatus),
                                about = stringResource(R.string.sync_settings_about),
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        TellypadLog.event("settings: resumed (page=%s, focus=%s)", safe(page.name), safe(hasWindowFocus()))
        refresh()
    }

    override fun onPause() {
        TellypadLog.event("settings: paused (page=%s, focus=%s)", safe(page.name), safe(hasWindowFocus()))
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        TellypadLog.event("settings: window focus=%s (page=%s)", safe(hasFocus), safe(page.name))
    }

    private fun refresh(advanceSetup: Boolean = false) {
        lifecycleScope.launch {
            val assistantState = withContext(Dispatchers.IO) {
                watchingAvailable = app.sharedWatching.isAvailable()
                sharesWatching = watchingAvailable && app.sharedWatching.isAllowed()
                remembersPlaying = PlaybackListener.isAllowed(app)
                showsBattery = tv.tellypad.apps.hasBluetoothPermission(app)
                remindsOverApps = ReminderNotice.canShowBanner(app)
                usesVoice = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                usesButtons = ButtonService.isAllowed(app)
                isDefaultAssistant = tv.tellypad.apps.AssistantService.isDefault(app)
                opensInRegion = app.tellyport.installed()?.let { it to app.tellyport.isAllowed(it) }
                tv.tellypad.apps.AssistantService.describeState(app)
            }
            accessKnown = true
            val tellyportState = when (val region = opensInRegion) {
                null -> "absent"
                else -> if (region.second) "allowed" else "denied"
            }
            val snapshot = "watching=$watchingAvailable/$sharesWatching playing=$remembersPlaying " +
                "bt=$showsBattery reminders=$remindsOverApps voice=$usesVoice buttons=$usesButtons " +
                "assistant=$isDefaultAssistant($assistantState) tellyport=$tellyportState"
            if (snapshot != lastLoggedAccessSnapshot) {
                lastLoggedAccessSnapshot = snapshot
                TellypadLog.event("permissions: state %s", safe(snapshot))
            }
            var grantedAccess = false
            val pending = pendingAccess
            if (pending != null) {
                pendingAccess = null
                val nowAllowed = when (pending) {
                    SetupAccess.ACCESSIBILITY -> usesButtons
                    SetupAccess.NOTIFICATION -> remembersPlaying
                }
                val hint = Setup.accessStillOffHint(pending, nowAllowed, BuildConfig.FROM_GITHUB)
                setupHint = hint
                if (hint != null) {
                    TellypadLog.warning("setup: %s still off after returning from TV settings", safe(pending.name))
                    Toast.makeText(this@SettingsActivity, hintString(hint), Toast.LENGTH_LONG).show()
                } else {
                    TellypadLog.event("setup: %s now on after returning from TV settings", safe(pending.name))
                    grantedAccess = true
                }
            } else if (setupHint != null) {
                val cleared = when (setupHint) {
                    SetupHint.ACCESSIBILITY_STILL_OFF, SetupHint.ACCESSIBILITY_STILL_OFF_SIDELOAD -> usesButtons
                    SetupHint.NOTIFICATION_STILL_OFF, SetupHint.NOTIFICATION_STILL_OFF_SIDELOAD -> remembersPlaying
                    null -> false
                }
                if (cleared) setupHint = null
            }
            if ((advanceSetup || grantedAccess) && page == Page.SETUP) {
                leftSetup = nextSetupRow(app.home.state.first())
                setupFocusVersion++
            }
            app.tellyport.prepare()
        }
    }

    /** A group of settings, on the row that was last left. */
    @Composable
    private fun GroupPage(@androidx.annotation.StringRes title: Int, items: List<SettingItem>) = SettingsScreen(
        stringResource(title),
        items.returningTo { left = it },
        left.coerceIn(0, items.lastIndex),
    )

    /** The first screen: each group of settings, and what's set in it. */
    @Composable
    private fun groups(state: SavedState, home: HomeState?, updateAvailable: Boolean): List<Pair<Page, SettingItem>> {
        val off = stringResource(R.string.off)
        val syncUser by app.sync.user.collectAsStateWithLifecycle()
        val searched = listOfNotNull(
            R.string.movies_and_shows.takeIf { state.canSearchTitles || state.canSearchLibrary },
            R.string.youtube_videos.takeIf { !state.youtubeKey.isNullOrBlank() },
        )
        val buttons = listOfNotNull(
            R.string.settings_home_button.takeIf { usesButtons && state.homeButton },
            R.string.settings_mic_button.takeIf { micSearches(state) },
            R.string.settings_button_shortcuts.takeIf { usesButtons && state.buttonShortcuts.isNotEmpty() },
            R.string.headphone_battery.takeIf { showsBattery },
        )
        val account = when {
            state.profiles.size > 1 -> profilesSummary(state)
            !app.sync.available -> ""
            syncUser == null -> stringResource(R.string.sync_signed_out)
            else -> syncUser?.email ?: stringResource(R.string.sync_signed_in)
        }
        @Composable
        fun group(to: Page, @androidx.annotation.StringRes title: Int, value: String, @androidx.annotation.DrawableRes icon: Int) =
            to to SettingItem(stringResource(title), null, value, icon = icon, opens = Opens.PAGE) {
                leftMain = to
                if (to == Page.ABOUT) leftAbout = 0
                go(to)
            }
        return listOfNotNull(
            if (isSettingUp(state)) group(Page.SETUP, R.string.settings_finish_setup, setupSummary(state), R.drawable.ic_tune) else null,
            group(Page.HOME_GROUP, R.string.settings_home, sectionsShown(state), R.drawable.ic_home),
            group(Page.MOVIES_GROUP, R.string.settings_movies, servicesChosen(state, home), R.drawable.ic_movie),
            group(Page.LIVE_TV_GROUP, R.string.settings_live_tv, summarizeList(channelsAdded(state) + state.followedSports.map { it.label }), R.drawable.ic_live_tv),
            group(
                Page.YOUTUBE_GROUP,
                R.string.youtube_videos,
                youtubeSummary(state),
                R.drawable.ic_subscriptions,
            ),
            group(
                Page.SEARCH_GROUP,
                R.string.settings_search,
                searched.map { stringResource(it) }.joinToString().ifEmpty { stringResource(R.string.settings_search_basic) },
                R.drawable.ic_search,
            ),
            group(Page.REMOTE_GROUP, R.string.settings_remote, buttons.map { stringResource(it) }.joinToString().ifEmpty { off }, R.drawable.ic_settings_remote),
            group(Page.ACCOUNT_GROUP, R.string.settings_account, account, R.drawable.ic_person),
            group(Page.ABOUT, R.string.about, if (updateAvailable) stringResource(R.string.update_available) else "", R.drawable.ic_info),
        )
    }

    /** Whether Setup is first in settings, until its essentials are on or its banner on Home is dismissed. */
    private fun isSettingUp(state: SavedState): Boolean = !state.setupBannerDismissed && setupProgress(state).essentialLeft > 0

    private fun setupProgress(state: SavedState) = Setup.progress(
        essentialsDone = buildList {
            add(usesButtons && state.homeButton)
            if (watchingAvailable) add(sharesWatching)
            add(remembersPlaying)
            add(showsBattery)
            opensInRegion?.let { (_, allowed) -> add(allowed) }
        },
        optionalsDone = listOf(
            !state.usableKey.isNullOrBlank(),
            !state.streamingAvailabilityKey.isNullOrBlank(),
            !state.omdbKey.isNullOrBlank(),
            !state.youtubeKey.isNullOrBlank(),
            state.mediaServer?.isReady == true,
        ),
    )

    @Composable
    private fun setupSummary(state: SavedState): String {
        val progress = setupProgress(state)
        return when {
            progress.isFinished -> stringResource(R.string.setup_progress_finished)
            progress.essentialLeft > 0 && progress.optionalLeft > 0 ->
                stringResource(R.string.setup_progress_both, progress.essentialLeft, progress.optionalLeft)
            progress.essentialLeft > 0 -> stringResource(R.string.setup_progress_essential, progress.essentialLeft)
            else -> stringResource(R.string.setup_progress_optional, progress.optionalLeft)
        }
    }

    @Composable
    private fun sectionsShown(state: SavedState): String = state.homeLayout.visible.size.let { pluralStringResource(R.plurals.sections_shown, it, it) }

    @Composable
    private fun youtubeSummary(state: SavedState): String {
        val channels = state.followedYouTubeChannels.size
        val hasPlaylist = !state.youtubePlaylistId.isNullOrBlank()
        return when {
            channels > 0 && hasPlaylist -> stringResource(
                R.string.youtube_summary_channels_and_playlist,
                pluralStringResource(R.plurals.youtube_channels_count, channels, channels),
            )
            channels > 0 -> pluralStringResource(R.plurals.youtube_channels_count, channels, channels)
            hasPlaylist -> stringResource(R.string.youtube_summary_playlist)
            !state.youtubeAccount.isNullOrBlank() -> stringResource(R.string.youtube_subscriptions_on)
            else -> stringResource(R.string.none)
        }
    }

    @Composable
    private fun servicesChosen(state: SavedState, home: HomeState?): String =
        summarizeList(servicesOf(state, home).filter { (service, _) -> service.id !in state.notMyServices }.map { (_, app) -> app.label })

    /** The server or tuner, and the countries, whose channels are added to Live TV. */
    @Composable
    private fun channelsAdded(state: SavedState): List<String> =
        listOfNotNull(state.activeLocalTuner?.label) + ListedGuide.all.filter { state.listings(it) != null }.map { stringResource(it.title) }

    /** These rows, telling [remember] which one was chosen, so Back can select it again. */
    private fun List<SettingItem>.returningTo(remember: (Int) -> Unit): List<SettingItem> = mapIndexed { row, item ->
        item.copy(
            onClick = {
                remember(row)
                item.onClick()
            },
        )
    }

    @Composable
    private fun syncItem(): SettingItem {
        val syncUser by app.sync.user.collectAsStateWithLifecycle()
        return SettingItem(
            stringResource(R.string.sync_settings),
            stringResource(R.string.sync_settings_about),
            syncUser?.email ?: stringResource(if (syncUser != null) R.string.sync_signed_in else R.string.sync_signed_out),
            opens = Opens.PAGE,
        ) { go(Page.SYNC) }
    }

    @Composable
    private fun transferItem() = SettingItem(
        stringResource(R.string.transfer_settings),
        stringResource(R.string.transfer_settings_about),
        "",
        opens = Opens.PAGE,
    ) { go(Page.TRANSFER) }

    @Composable
    private fun profilesSummary(state: SavedState): String {
        val active = state.activeProfile
        return if (state.profiles.size > 1 && active != null) {
            stringResource(R.string.profiles_count, active.name, state.profiles.size)
        } else {
            stringResource(R.string.profiles_single)
        }
    }

    @Composable
    private fun profilesItem(state: SavedState) = SettingItem(
        stringResource(R.string.profiles_title),
        stringResource(R.string.profiles_about),
        profilesSummary(state),
        opens = Opens.PAGE,
    ) { go(Page.PROFILES) }

    @Composable
    private fun accountItems(state: SavedState): List<SettingItem> =
        listOfNotNull(
            profilesItem(state),
            if (app.sync.available) syncItem() else null,
            transferItem(),
            // Here once it's no longer first: About has no room, as its credits have to stay on the screen.
            if (isSettingUp(state)) {
                null
            } else {
                SettingItem(stringResource(R.string.setup_title), null, setupSummary(state), opens = Opens.PAGE) { go(Page.SETUP) }
            },
        )

    @Composable
    private fun ProfilesPage(state: SavedState) {
        val activeId = state.activeProfile?.id
        val rows = buildList {
            state.profiles.forEach { profile ->
                val isActive = profile.id == activeId
                val color = profileColorName(profile.colorSlot)
                val about = if (profile.ageRange == tv.tellypad.core.ProfileAgeRange.ALL) {
                    color
                } else {
                    "$color · ${profileAgeRangeName(profile.ageRange)}"
                }
                add(
                    SettingItem(
                        title = profile.name,
                        about = about,
                        value = if (isActive) stringResource(R.string.profile_active) else "",
                        chosen = isActive,
                    ) { menuProfileId = profile.id },
                )
            }
            add(
                SettingItem(
                    title = stringResource(R.string.add_profile),
                    about = null,
                    value = "",
                ) {
                    editingProfileId = null
                    page = Page.PROFILE_NAME
                },
            )
        }
        val selectedProfile = menuProfileId?.let { id -> state.profiles.firstOrNull { it.id == id } }
        var choosingAgeRange by androidx.compose.runtime.remember(selectedProfile?.id) { mutableStateOf(false) }
        val startRow = lastMenuProfileId?.let { id -> state.profiles.indexOfFirst { it.id == id } }
            ?.takeIf { it >= 0 } ?: 0
        Box(Modifier.fillMaxSize()) {
            key(selectedProfile == null, state.profiles.size) {
                SettingsScreen(
                    stringResource(R.string.profiles_title),
                    rows,
                    start = startRow.coerceIn(0, rows.lastIndex.coerceAtLeast(0)),
                    about = stringResource(R.string.profiles_about),
                )
            }
            if (selectedProfile != null && choosingAgeRange) {
                SideMenu(
                    title = stringResource(R.string.profile_age_range),
                    items = tv.tellypad.core.ProfileAgeRange.entries.map { range ->
                        MenuItem(
                            label = profileAgeRangeName(range),
                            icon = R.drawable.ic_check.takeIf { range == selectedProfile.ageRange },
                            accent = range == selectedProfile.ageRange,
                        ) {
                            lastMenuProfileId = selectedProfile.id
                            app.home.setProfileAgeRange(selectedProfile.id, range)
                            choosingAgeRange = false
                        }
                    },
                    onDismiss = { choosingAgeRange = false },
                )
            } else if (selectedProfile != null) {
                val isActive = selectedProfile.id == activeId
                val colorNames = (0 until tv.tellypad.core.Profiles.COLOR_COUNT).map { profileColorName(it) }
                SideMenu(
                    title = selectedProfile.name,
                    items = buildList {
                        if (!isActive) {
                            add(
                                MenuItem(stringResource(R.string.switch_to_profile, selectedProfile.name)) {
                                    lastMenuProfileId = selectedProfile.id
                                    app.home.switchProfile(selectedProfile.id)
                                    menuProfileId = null
                                },
                            )
                        }
                        add(
                            MenuItem(stringResource(R.string.profile_rename)) {
                                lastMenuProfileId = selectedProfile.id
                                editingProfileId = selectedProfile.id
                                menuProfileId = null
                                page = Page.PROFILE_NAME
                            },
                        )
                    },
                    onDismiss = {
                        lastMenuProfileId = selectedProfile.id
                        menuProfileId = null
                    },
                    leading = {
                        tv.tellypad.ui.ProfileAvatar(
                            initial = selectedProfile.initial,
                            colorSlot = selectedProfile.colorSlot,
                        )
                    },
                    middle = {
                        tv.tellypad.ui.ProfileColorPalette(
                            label = stringResource(R.string.profile_color, profileColorName(selectedProfile.colorSlot)),
                            selectedSlot = selectedProfile.colorSlot,
                            colorNames = colorNames,
                            onSelect = { slot ->
                                lastMenuProfileId = selectedProfile.id
                                app.home.setProfileColor(selectedProfile.id, slot)
                            },
                        )
                    },
                    afterItems = buildList {
                        add(
                            MenuItem(
                                label = stringResource(R.string.profile_theme),
                                subtitle = stringResource(
                                    if (selectedProfile.lightTheme) R.string.profile_theme_light else R.string.profile_theme_dark,
                                ),
                            ) {
                                lastMenuProfileId = selectedProfile.id
                                app.home.setProfileLightTheme(selectedProfile.id, !selectedProfile.lightTheme)
                            },
                        )
                        add(
                            MenuItem(
                                label = stringResource(R.string.profile_age_range),
                                subtitle = profileAgeRangeName(selectedProfile.ageRange),
                            ) {
                                lastMenuProfileId = selectedProfile.id
                                choosingAgeRange = true
                            },
                        )
                        if (state.profiles.size > 1) {
                            add(
                                MenuItem(stringResource(R.string.profile_delete)) {
                                    lastMenuProfileId = null
                                    app.home.deleteProfile(selectedProfile.id)
                                    menuProfileId = null
                                },
                            )
                        }
                    },
                )
            }
        }
    }

    @Composable
    private fun profileColorName(slot: Int): String = stringResource(
        when (slot) {
            0 -> R.string.profile_color_blue
            1 -> R.string.profile_color_teal
            2 -> R.string.profile_color_amber
            3 -> R.string.profile_color_purple
            4 -> R.string.profile_color_rose
            5 -> R.string.profile_color_green
            6 -> R.string.profile_color_indigo
            else -> R.string.profile_color_coral
        },
    )

    @Composable
    private fun profileAgeRangeName(range: tv.tellypad.core.ProfileAgeRange): String = stringResource(
        when (range) {
            tv.tellypad.core.ProfileAgeRange.ALL -> R.string.profile_age_all
            tv.tellypad.core.ProfileAgeRange.YOUNG_KIDS -> R.string.profile_age_young_kids
            tv.tellypad.core.ProfileAgeRange.OLDER_KIDS -> R.string.profile_age_older_kids
            tv.tellypad.core.ProfileAgeRange.TEENS -> R.string.profile_age_teens
        },
    )

    @Composable
    private fun syncItems(
        syncUser: tv.tellypad.data.SyncUser?,
        syncStatus: tv.tellypad.data.SyncStatus,
    ): List<SettingItem> {
        if (syncUser == null) {
            return listOf(
                SettingItem(stringResource(R.string.sync_sign_in), null, "") {
                    lifecycleScope.launch {
                        val message = when (app.sync.signIn(this@SettingsActivity)) {
                            tv.tellypad.data.SyncSignInResult.Success,
                            tv.tellypad.data.SyncSignInResult.Canceled,
                            -> null
                            tv.tellypad.data.SyncSignInResult.NoAccount -> R.string.sync_error_no_account
                            tv.tellypad.data.SyncSignInResult.Refused -> R.string.sync_error_refused
                            tv.tellypad.data.SyncSignInResult.Unavailable,
                            tv.tellypad.data.SyncSignInResult.Failed,
                            -> R.string.sync_error_failed
                        }
                        if (message != null) {
                            Toast.makeText(this@SettingsActivity, message, Toast.LENGTH_LONG).show()
                        }
                    }
                },
            )
        }
        val statusLabel = when (syncStatus) {
            tv.tellypad.data.SyncStatus.Idle -> ""
            tv.tellypad.data.SyncStatus.Syncing -> stringResource(R.string.sync_status_syncing)
            is tv.tellypad.data.SyncStatus.Synced -> stringResource(R.string.sync_status_synced)
            tv.tellypad.data.SyncStatus.Failed -> stringResource(R.string.sync_status_failed)
        }
        return listOf(
            SettingItem(
                stringResource(R.string.sync_now),
                syncUser.email ?: stringResource(R.string.sync_signed_in),
                statusLabel,
            ) {
                lifecycleScope.launch { app.sync.syncNow() }
            },
            SettingItem(stringResource(R.string.sync_sign_out), null, "") {
                lifecycleScope.launch { app.sync.signOut(this@SettingsActivity) }
            },
        )
    }

    /** A setting that's on or off. */
    private fun switch(title: String, about: String?, isOn: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) =
        SettingItem(title, about, "", onLongClick = onLongClick, isOn = isOn, onClick = onClick)

    /** A setting that only Android's own screens turn on and off. */
    @Composable
    private fun access(title: Int, about: Int, allowed: Boolean, onClick: () -> Unit) = SettingItem(
        stringResource(title),
        stringResource(about),
        stringResource(if (allowed) R.string.on else R.string.needs_permission),
        opens = Opens.ANDROID,
        onClick = onClick,
    )

    /** A setting that searches TMDB, so asks for a key before it can be a switch. */
    @Composable
    private fun needsTmdb(title: Int, about: Int, state: SavedState, isOn: Boolean, set: (Boolean) -> Unit): SettingItem =
        if (state.usableKey == null) {
            SettingItem(stringResource(title), stringResource(about), stringResource(R.string.needs_key), opens = Opens.PAGE) { go(Page.KEY) }
        } else {
            switch(stringResource(title), stringResource(about), isOn) { set(!isOn) }
        }

    @Composable
    private fun homeItems(state: SavedState, home: HomeState?): List<SettingItem> = listOf(
        SettingItem(
            stringResource(R.string.home_layout),
            stringResource(R.string.home_layout_about),
            sectionsShown(state),
            opens = Opens.PAGE,
        ) {
            lastEditedSection = null
            go(Page.LAYOUT)
        },
        SettingItem(
            stringResource(R.string.app_sort),
            null,
            stringResource(if (state.appSort == AppSort.NAME) R.string.app_sort_name else R.string.app_sort_used),
        ) {
            app.home.setAppSort(if (state.appSort == AppSort.NAME) AppSort.MOST_USED else AppSort.NAME)
        },
        run {
            val listed = otherAppsOf(state, home)
            val hiddenCount = home?.apps?.hidden?.size
                ?: listed.count { !tv.tellypad.core.Home.isVisible(it, state.shownApps, state.hiddenApps) }
            val summary = when {
                listed.isEmpty() -> stringResource(R.string.none)
                hiddenCount > 0 -> stringResource(R.string.other_apps_hidden, hiddenCount)
                else -> stringResource(R.string.other_apps_all_shown)
            }
            SettingItem(
                stringResource(R.string.other_apps_setting),
                stringResource(R.string.other_apps_about),
                summary,
                opens = Opens.PAGE.takeIf { listed.isNotEmpty() },
            ) {
                if (listed.isNotEmpty()) {
                    otherAppsSnapshot = listed
                    go(Page.OTHER_APPS)
                }
            }
        },
        SettingItem(
            stringResource(R.string.opening_rows),
            stringResource(R.string.opening_rows_about),
            "",
            options = listOf(
                stringResource(R.string.opening_rows_scroll),
                stringResource(R.string.opening_rows_page),
            ),
            selectedOption = if (state.openingRows) 1 else 0,
        ) {
            app.home.setOpeningRows(!state.openingRows)
        },
        SettingItem(
            stringResource(R.string.hide_scrolled_videos),
            stringResource(R.string.hide_scrolled_videos_about),
            "",
            options = listOf(
                stringResource(R.string.off),
                stringResource(R.string.hide_scrolled_when_you_leave),
                stringResource(R.string.hide_scrolled_right_away),
            ),
            selectedOption = state.effectiveHideScrolledMode.ordinal,
        ) {
            app.home.setHideScrolledMode(state.effectiveHideScrolledMode.next())
        },
    )

    @Composable
    private fun summarizeList(names: List<String>): String = when {
        names.isEmpty() -> stringResource(R.string.none)
        names.size <= 3 -> names.joinToString()
        else -> stringResource(R.string.list_summary_more, names.take(2).joinToString(), names.size - 2)
    }

    @Composable
    private fun yourServicesItem(state: SavedState, home: HomeState?) = SettingItem(
        stringResource(R.string.your_services),
        stringResource(R.string.your_services_about),
        servicesChosen(state, home),
        opens = Opens.PAGE.takeIf { servicesOf(state, home).isNotEmpty() },
    ) { go(Page.SERVICES) }

    @Composable
    private fun libraryItem(state: SavedState): SettingItem {
        val used = listOfNotNull(state.activeMediaServer, state.activeLocalTuner?.mediaServer).distinct()
        return SettingItem(
            stringResource(R.string.personal_library),
            stringResource(R.string.personal_library_about),
            used.joinToString { it.label }.ifEmpty { stringResource(R.string.off) },
            opens = Opens.PAGE,
        ) { openLibrary(state) }
    }

    /** Opens the page for the user's media server, leaving [parent] as it was for the page this is on. */
    private fun openLibrary(state: SavedState) {
        val forLiveTv = page == Page.MORE_CHANNELS
        val live = state.activeLocalTuner?.mediaServer
        libraryKind = if (forLiveTv) live ?: state.activeMediaServer else state.activeMediaServer ?: live
        leftLibrary = 0
        libraryFrom = page
        page = Page.LIBRARY
    }

    /** What's saved for the media server being set up. */
    private fun libraryConfig(state: SavedState) =
        libraryKind?.let { state.mediaServers[it] ?: tv.tellypad.core.MediaServerConfig(it, "") }

    /** The tuner Live TV uses, if it isn't a media server, which has its own page. */
    private fun standaloneTuner(state: SavedState) = state.localTuner?.takeIf { it.kind.mediaServer == null }

    @Composable
    private fun playingItem() = access(R.string.remember_playing, R.string.remember_playing_about, remembersPlaying) {
        if (!remembersPlaying) pendingAccess = SetupAccess.NOTIFICATION
        opening(getString(R.string.notification_access)) {
            val inApps = app.opener.openAppsForNotificationAccess()
            if (inApps) Toast.makeText(this, R.string.notification_access_steps, Toast.LENGTH_LONG).show()
            (inApps || app.opener.openNotificationAccess()).also { if (!it && pendingAccess == SetupAccess.NOTIFICATION) pendingAccess = null }
        }
    }

    @Composable
    private fun openInRegionItem(install: Tellyport.Install, allowed: Boolean) = access(R.string.open_in_region, R.string.open_in_region_about, allowed) {
        if (allowed) openAppInfo(R.string.app_info_tellyport) else requestRuntimePermission(install.permission, askForTellyport)
    }

    @Composable
    private fun movieItems(state: SavedState, home: HomeState?): List<SettingItem> = listOf(
        yourServicesItem(state, home),
        libraryItem(state),
        playingItem(),
        SettingItem(
            stringResource(R.string.followed_shows),
            stringResource(R.string.followed_shows_about),
            summarizeList(state.followedSeries.map { it.name }),
            opens = Opens.PAGE,
        ) { go(Page.FOLLOWED_SHOWS) },
        needsTmdb(R.string.tmdb_recommendations, R.string.tmdb_recommendations_about, state, state.tmdbRecommendations, app.home::setTmdbRecommendations),
    ) + (
        opensInRegion?.let { (install, allowed) ->
            val badgeValue = when (state.regionBadgeStyle) {
                tv.tellypad.core.RegionBadgeStyle.ICON -> stringResource(R.string.region_badge_icon)
                tv.tellypad.core.RegionBadgeStyle.ICON_AND_NAME -> stringResource(R.string.region_badge_icon_and_name)
                tv.tellypad.core.RegionBadgeStyle.NAME -> stringResource(R.string.region_badge_name)
            }
            listOf(
                openInRegionItem(install, allowed),
                SettingItem(stringResource(R.string.region_badges), stringResource(R.string.region_badges_about), badgeValue) {
                    val styles = tv.tellypad.core.RegionBadgeStyle.entries
                    val next = styles[(styles.indexOf(state.regionBadgeStyle) + 1) % styles.size]
                    app.home.setRegionBadgeStyle(next)
                },
            )
        }.orEmpty()
    )

    @Composable
    private fun listingsItem(): SettingItem = if (watchingAvailable) {
        access(R.string.shared_watching, R.string.shared_watching_about, sharesWatching) { toggleWatching() }
    } else {
        SettingItem(stringResource(R.string.shared_watching), stringResource(R.string.shared_watching_about), stringResource(R.string.tv_only)) { toggleWatching() }
    }

    @Composable
    private fun liveTvItems(state: SavedState): List<SettingItem> = listOf(
        listingsItem(),
        SettingItem(
            stringResource(R.string.more_channels),
            stringResource(R.string.more_channels_about),
            summarizeList(channelsAdded(state)),
            opens = Opens.PAGE,
        ) {
            selectedGuide = ListedGuide.all.first()
            leftMoreChannels = 0
            go(Page.MORE_CHANNELS)
        },
        SettingItem(
            stringResource(R.string.sports_and_leagues),
            stringResource(R.string.sports_and_leagues_about),
            summarizeList(state.followedSports.map { it.label }),
            opens = Opens.PAGE,
        ) {
            leftSports = 0
            go(Page.SPORTS)
        },
        access(R.string.reminders_setting, R.string.reminders_setting_about, remindsOverApps) {
            try {
                startActivity(ReminderNotice.bannerAccess(this))
            } catch (e: android.content.ActivityNotFoundException) {
                TellypadLog.failure(e, "settings: this TV has no screen to allow showing over other apps")
                Toast.makeText(this, R.string.reminders_setting_missing, Toast.LENGTH_LONG).show()
            }
        },
    )

    /** A row for the key to one of the services Tellypad looks things up with. [none] is what it says without one. */
    @Composable
    private fun keyItem(title: Int, about: Int, key: String?, kind: tv.tellypad.data.ApiKeyKind, to: Page, none: Int = R.string.needs_key) = SettingItem(
        stringResource(title),
        stringResource(about),
        stringResource(if (key.isNullOrBlank()) none else keyStatusLabel(key, keyStatus[kind])),
        opens = Opens.PAGE,
    ) { go(to) }

    @Composable
    private fun tmdbKeyItem(state: SavedState) =
        keyItem(R.string.tmdb_key, R.string.tmdb_key_about, state.usableKey, tv.tellypad.data.ApiKeyKind.TMDB, Page.KEY, none = R.string.none)

    @Composable
    private fun omdbKeyItem(state: SavedState) =
        keyItem(R.string.omdb_setting, R.string.omdb_setting_about, state.omdbKey, tv.tellypad.data.ApiKeyKind.OMDB, Page.OMDB_KEY)

    @Composable
    private fun streamingAvailabilityKeyItem(state: SavedState) = keyItem(
        R.string.streaming_availability_setting,
        R.string.streaming_availability_setting_about,
        state.streamingAvailabilityKey,
        tv.tellypad.data.ApiKeyKind.STREAMING_AVAILABILITY,
        Page.STREAMING_AVAILABILITY_KEY,
    )

    @Composable
    private fun youtubeKeyItem(state: SavedState) =
        keyItem(R.string.youtube_key, R.string.youtube_key_about, state.youtubeKey, tv.tellypad.data.ApiKeyKind.YOUTUBE, Page.YOUTUBE_KEY, none = R.string.none)

    @Composable
    private fun searchItems(state: SavedState): List<SettingItem> = listOf(
        phoneKeysItem(state),
        needsTmdb(R.string.search_titles, R.string.search_titles_about, state, state.canSearchTitles) { app.home.setSearchesTitles(it) },
        tmdbKeyItem(state),
        omdbKeyItem(state),
        streamingAvailabilityKeyItem(state),
    )

    /** What a button on the remote does: a switch, once Android lets Tellypad see the buttons. */
    @Composable
    private fun buttonItem(title: Int, about: Int, isOn: Boolean, set: (Boolean) -> Unit): SettingItem = if (usesButtons) {
        switch(stringResource(title), stringResource(about), isOn) { button(isOn, set) }
    } else {
        SettingItem(stringResource(title), stringResource(about), stringResource(R.string.needs_permission), opens = Opens.PAGE) { button(false, set) }
    }

    @Composable
    private fun homeButtonItem(state: SavedState) = buttonItem(R.string.home_button, R.string.home_button_about, state.homeButton, app.home::setHomeButton)

    /** Whether the mic button searches in Tellypad, by either of the ways in Mic button. */
    private fun micSearches(state: SavedState) = (usesButtons && state.micButton) || isDefaultAssistant

    @Composable
    private fun micButtonItem(state: SavedState) = SettingItem(
        stringResource(R.string.settings_mic_button),
        stringResource(R.string.settings_mic_button_about),
        onOff(micSearches(state)),
        opens = Opens.PAGE,
    ) { go(Page.MIC_BUTTON) }

    /** The two ways to have the mic button search in Tellypad: the usual one, then the one to try if it doesn't work. */
    @Composable
    private fun micItems(state: SavedState): List<SettingItem> = listOf(
        buttonItem(R.string.mic_button, R.string.mic_button_about, state.micButton, app.home::setMicButton),
        SettingItem(
            stringResource(R.string.mic_assistant),
            stringResource(R.string.mic_assistant_about),
            onOff(isDefaultAssistant),
            opens = Opens.ANDROID,
        ) { openDefaultAssistant() },
    ).returningTo { leftMic = it }

    @Composable
    private fun buttonShortcutsItem(state: SavedState, home: HomeState?): SettingItem {
        val summary = when {
            !usesButtons -> stringResource(R.string.needs_permission)
            state.buttonShortcuts.isEmpty() -> stringResource(R.string.off)
            state.buttonShortcuts.size == 1 -> buttonShortcutSummary(state.buttonShortcuts.single(), home)
            else -> "${state.buttonShortcuts.size}"
        }
        return SettingItem(
            stringResource(R.string.button_shortcuts),
            stringResource(R.string.button_shortcuts_about),
            summary,
            opens = Opens.PAGE,
        ) {
            if (usesButtons) {
                go(Page.BUTTON_SHORTCUTS)
            } else {
                onAgree = {}
                go(Page.BUTTONS)
            }
        }
    }

    @Composable
    private fun buttonShortcutItems(state: SavedState, home: HomeState?): List<SettingItem> = buildList {
        add(
            SettingItem(
                stringResource(R.string.button_shortcut_add),
                stringResource(R.string.button_shortcut_add_about),
                "",
                opens = Opens.PAGE,
            ) {
                shortcutCaptureReserved = false
                go(Page.CAPTURE_BUTTON_SHORTCUT)
            },
        )
        for (shortcut in state.buttonShortcuts) {
            add(
                SettingItem(
                    remoteButtonLabel(shortcut.button),
                    null,
                    buttonShortcutSummary(shortcut, home),
                    opens = Opens.PAGE,
                ) {
                    editingShortcutButton = shortcut.button
                    go(Page.BUTTON_SHORTCUT_DETAIL)
                },
            )
        }
    }

    @Composable
    private fun buttonShortcutDetailItems(
        state: SavedState,
        home: HomeState?,
        button: tv.tellypad.core.RemoteButton,
    ): List<SettingItem> {
        val existing = state.buttonShortcuts.firstOrNull { it.button.sameAs(button) }
        return buildList {
            add(
                SettingItem(
                    stringResource(R.string.button_shortcut_press),
                    stringResource(R.string.button_shortcut_press_about),
                    existing?.press?.let { buttonActionLabel(it, home) } ?: stringResource(R.string.off),
                    opens = Opens.PAGE,
                ) {
                    editingShortcutIsHold = false
                    go(Page.BUTTON_SHORTCUT_ACTION)
                },
            )
            add(
                SettingItem(
                    stringResource(R.string.button_shortcut_hold),
                    stringResource(R.string.button_shortcut_hold_about),
                    existing?.hold?.let { buttonActionLabel(it, home) } ?: stringResource(R.string.off),
                    opens = Opens.PAGE,
                ) {
                    editingShortcutIsHold = true
                    go(Page.BUTTON_SHORTCUT_ACTION)
                },
            )
            if (existing != null) {
                add(
                    SettingItem(stringResource(R.string.remove), null, "") {
                        app.home.removeButtonShortcut(button)
                        editingShortcutButton = null
                        page = Page.BUTTON_SHORTCUTS
                    },
                )
            }
        }
    }

    @Composable
    private fun buttonShortcutActionItems(
        state: SavedState,
        home: HomeState?,
        button: tv.tellypad.core.RemoteButton,
        isHold: Boolean,
    ): List<SettingItem> {
        val existing = state.buttonShortcuts.firstOrNull { it.button.sameAs(button) }
        val current = if (isHold) existing?.hold else existing?.press
        return buildList {
            add(
                SettingItem(
                    stringResource(R.string.button_action_switch_profile),
                    stringResource(R.string.button_action_switch_profile_about),
                    if (current == tv.tellypad.core.ButtonAction.CycleProfile) stringResource(R.string.on) else "",
                ) {
                    app.home.setButtonShortcutAction(button, isHold, tv.tellypad.core.ButtonAction.CycleProfile)
                    page = Page.BUTTON_SHORTCUT_DETAIL
                },
            )
            add(
                SettingItem(
                    stringResource(R.string.button_action_watch_later),
                    stringResource(R.string.button_action_watch_later_about),
                    if (current == tv.tellypad.core.ButtonAction.AddToWatchLater) stringResource(R.string.on) else "",
                ) {
                    app.home.setButtonShortcutAction(button, isHold, tv.tellypad.core.ButtonAction.AddToWatchLater)
                    page = Page.BUTTON_SHORTCUT_DETAIL
                },
            )
            add(
                SettingItem(
                    stringResource(R.string.button_action_open_app),
                    stringResource(R.string.button_action_open_app_about),
                    (current as? tv.tellypad.core.ButtonAction.OpenApp)?.let { buttonActionLabel(it, home) }.orEmpty(),
                    opens = Opens.PAGE,
                ) {
                    appPickerQuery = ""
                    stopAppPickerVoice()
                    go(Page.BUTTON_SHORTCUT_APP)
                },
            )
            if (current != null) {
                add(
                    SettingItem(stringResource(R.string.off), null, "") {
                        app.home.setButtonShortcutAction(button, isHold, null)
                        page = Page.BUTTON_SHORTCUT_DETAIL
                    },
                )
            }
        }
    }

    @Composable
    private fun ButtonShortcutAppPickerPage(
        state: SavedState,
        home: HomeState?,
        button: tv.tellypad.core.RemoteButton,
        isHold: Boolean,
    ) {
        val regions by app.tellyport.regions.collectAsStateWithLifecycle()
        val choices = androidx.compose.runtime.remember(home, regions, state.regionBadgeStyle) {
            val allApps = home?.apps?.let { it.dock + it.others + it.hidden }.orEmpty()
                .filter { it.packageName != packageName }
            allApps.flatMap { tvApp ->
                val appRegions = regions[tvApp.packageName].orEmpty()
                when {
                    appRegions.size > 1 -> appRegions.map { region ->
                        tv.tellypad.core.AppChoice(
                            app = tvApp,
                            profileId = region.profileId,
                            regionName = region.name,
                            regionBadge = listOf(region).badgeLabel(state.regionBadgeStyle),
                        )
                    }
                    appRegions.size == 1 -> listOf(
                        tv.tellypad.core.AppChoice(
                            app = tvApp,
                            profileId = null,
                            regionName = appRegions.single().name,
                            regionBadge = appRegions.badgeLabel(state.regionBadgeStyle),
                        ),
                    )
                    else -> listOf(tv.tellypad.core.AppChoice(app = tvApp))
                }
            }
        }
        val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) stopAppPickerVoice()
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                stopAppPickerVoice()
            }
        }
        val slotLabel = stringResource(if (isHold) R.string.button_shortcut_hold else R.string.button_shortcut_press)
        val pickerTitle = "${stringResource(R.string.button_shortcut_choose_app)} · ${remoteButtonLabel(button)} ($slotLabel)"
        androidx.compose.runtime.CompositionLocalProvider(tv.tellypad.ui.LocalAppArt provides app.appArt) {
            tv.tellypad.ui.AppPickerScreen(
                title = pickerTitle,
                choices = choices,
                query = appPickerQuery,
                listening = appPickerListening,
                onQueryChange = { appPickerQuery = it },
                onSpeak = { requestAppPickerVoice() },
                onSelect = { choice ->
                    stopAppPickerVoice()
                    app.home.setButtonShortcutAction(
                        button,
                        isHold,
                        tv.tellypad.core.ButtonAction.OpenApp(choice.app.packageName, choice.profileId),
                    )
                    page = Page.BUTTON_SHORTCUT_DETAIL
                },
            )
        }
    }

    private fun requestAppPickerVoice() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startAppPickerVoice()
        } else {
            askForAppPickerVoice.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startAppPickerVoice() {
        if (appPickerVoice.start()) {
            appPickerListening = true
        } else {
            Toast.makeText(this, R.string.no_voice, Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopAppPickerVoice() {
        if (appPickerListening) {
            appPickerListening = false
            appPickerVoice.stop()
        }
    }

    @Composable
    private fun CaptureButtonShortcutPage() {
        val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val listener: (Int, Int) -> Boolean = { keyCode, scanCode -> handleButtonShortcutCapture(keyCode, scanCode) }
            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                when (event) {
                    androidx.lifecycle.Lifecycle.Event.ON_RESUME -> ButtonService.setCapture(listener)
                    androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> ButtonService.setCapture(null)
                    else -> Unit
                }
            }
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                ButtonService.setCapture(listener)
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                ButtonService.setCapture(null)
            }
        }
        val about = stringResource(
            if (shortcutCaptureReserved) R.string.button_shortcut_reserved else R.string.button_shortcut_capture_about,
        )
        SettingsScreen(
            stringResource(R.string.button_shortcuts),
            listOf(
                SettingItem(stringResource(R.string.button_shortcut_cancel), null, "") {
                    page = Page.BUTTON_SHORTCUTS
                },
            ),
            about = about,
        )
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (page == Page.CAPTURE_BUTTON_SHORTCUT && event.repeatCount == 0 && handleButtonShortcutCapture(keyCode, event.scanCode)) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /** Captures a remappable button press; leaves Back, Home, Power, Volume, and OK free so the user is never trapped. */
    private fun handleButtonShortcutCapture(keyCode: Int, scanCode: Int): Boolean {
        if (tv.tellypad.core.RemoteButtons.isAssignable(keyCode, scanCode)) {
            ButtonService.setCapture(null)
            shortcutCaptureReserved = false
            editingShortcutButton = tv.tellypad.core.RemoteButton(keyCode, scanCode)
            page = Page.BUTTON_SHORTCUT_DETAIL
            return true
        }
        if (keyCode in PASS_THROUGH_CAPTURE_KEYS) return false
        shortcutCaptureReserved = true
        return true
    }

    @Composable
    private fun buttonShortcutSummary(shortcut: tv.tellypad.core.ButtonShortcut, home: HomeState?): String {
        val pressLabel = shortcut.press?.let { buttonActionLabel(it, home) }
        val holdLabel = shortcut.hold?.let { buttonActionLabel(it, home) }
        return when {
            pressLabel != null && holdLabel != null -> stringResource(R.string.button_shortcut_summary_both, pressLabel, holdLabel)
            pressLabel != null -> pressLabel
            holdLabel != null -> stringResource(R.string.button_shortcut_summary_hold, holdLabel)
            else -> stringResource(R.string.off)
        }
    }

    @Composable
    private fun buttonActionLabel(action: tv.tellypad.core.ButtonAction, home: HomeState?): String = when (action) {
        tv.tellypad.core.ButtonAction.CycleProfile -> stringResource(R.string.button_action_switch_profile)
        tv.tellypad.core.ButtonAction.AddToWatchLater -> stringResource(R.string.button_action_watch_later)
        is tv.tellypad.core.ButtonAction.OpenApp -> {
            val regions by app.tellyport.regions.collectAsStateWithLifecycle()
            val appName = home?.apps?.all?.firstOrNull { it.packageName == action.packageName }?.label ?: action.packageName
            val regionName = action.profileId?.let { id ->
                regions[action.packageName].orEmpty().firstOrNull { it.profileId == id }?.name
            }
            if (regionName != null) "$appName ($regionName)" else appName
        }
    }

    private fun remoteButtonLabel(button: tv.tellypad.core.RemoteButton): String =
        tv.tellypad.core.RemoteButtons.label(button, KeyEvent.keyCodeToString(button.keyCode))

    @Composable
    private fun batteryItem() = access(R.string.headphone_battery, R.string.headphone_battery_about, showsBattery) {
        if (showsBattery) openAppInfo(R.string.app_info_bluetooth) else requestRuntimePermission(android.Manifest.permission.BLUETOOTH_CONNECT, askForBluetooth)
    }

    @Composable
    private fun remoteItems(state: SavedState, home: HomeState?): List<SettingItem> = listOf(
        homeButtonItem(state),
        micButtonItem(state),
        buttonShortcutsItem(state, home),
        SettingItem(stringResource(R.string.google_home), stringResource(R.string.google_home_about), stringResource(R.string.open)) {
            ButtonService.visitGoogle(true)
            opening(getString(R.string.google_home)) { app.opener.openGoogleHome() }
        },
        batteryItem(),
    )

    @Composable
    private fun sportsItems(state: SavedState): List<SettingItem> =
        tv.tellypad.core.Sports.categories.mapIndexed { index, category ->
            val leagueIds = category.leagues.mapTo(HashSet()) { it.id }
            val followedInCategory = state.followedSports.filter { it.leagueId in leagueIds }
            val summary = when {
                followedInCategory.isEmpty() -> stringResource(R.string.off)
                category.leagues.size == 1 && followedInCategory.any { it.teamId == null } -> stringResource(R.string.on)
                followedInCategory.size <= 2 -> followedInCategory.joinToString { it.label }
                else -> "${followedInCategory.size}"
            }
            SettingItem(category.name, null, summary, opens = Opens.PAGE) {
                leftSports = index
                selectedSportCategory = category
                if (category.leagues.size == 1) {
                    selectedLeague = category.leagues.single()
                    page = Page.SPORT_LEAGUE
                } else {
                    leftSportCategory = 0
                    page = Page.SPORT_CATEGORY
                }
            }
        } + SettingItem(
            stringResource(R.string.game_titles),
            stringResource(R.string.game_titles_about),
            stringResource(
                when (state.gameTitleStyle) {
                    GameTitleStyle.AUTO -> R.string.game_titles_auto
                    GameTitleStyle.HOME_V_AWAY -> R.string.game_titles_home_first
                    GameTitleStyle.VISITOR_AT_HOME -> R.string.game_titles_visitor_first
                },
            ),
        ) {
            val styles = GameTitleStyle.entries
            app.home.setGameTitleStyle(styles[(styles.indexOf(state.gameTitleStyle) + 1) % styles.size])
        }

    @Composable
    private fun sportCategoryItems(category: tv.tellypad.core.SportCategory, state: SavedState): List<SettingItem> =
        category.leagues.mapIndexed { index, league ->
            val inLeague = state.followedSports.filter { it.leagueId == league.id }
            val summary = when {
                inLeague.any { it.teamId == null } -> stringResource(R.string.on)
                inLeague.isNotEmpty() -> inLeague.joinToString { it.label }
                else -> stringResource(R.string.off)
            }
            SettingItem(league.name, null, summary, opens = Opens.PAGE) {
                leftSportCategory = index
                selectedLeague = league
                page = Page.SPORT_LEAGUE
            }
        }

    @Composable
    private fun SportLeaguePage(league: tv.tellypad.core.SportLeague, state: SavedState) {
        var teams by androidx.compose.runtime.remember(league.id) { mutableStateOf<List<tv.tellypad.core.SportTeam>?>(null) }
        var failed by androidx.compose.runtime.remember(league.id) { mutableStateOf(false) }
        var reload by androidx.compose.runtime.remember(league.id) { mutableIntStateOf(0) }
        androidx.compose.runtime.LaunchedEffect(league.id, reload) {
            failed = false
            teams = try {
                withContext(Dispatchers.IO) { app.sports.teams(league) }
            } catch (e: java.io.IOException) {
                TellypadLog.failure(e, "sports: couldn't load teams for %s", safe(league.id))
                failed = true
                emptyList()
            }
        }
        val leagueEntry = tv.tellypad.core.FollowedSport(league.id, league.name)
        val followingLeague = tv.tellypad.core.Sports.isFollowed(state.followedSports, leagueEntry.key)
        val rows = buildList {
            add(
                switch(stringResource(R.string.follow_entire_league), null, followingLeague) {
                    app.home.toggleFollowSport(leagueEntry, app.sports)
                },
            )
            when {
                teams == null -> add(SettingItem(stringResource(R.string.sports_loading), null, "") {})
                failed -> add(SettingItem(stringResource(R.string.try_again), stringResource(R.string.sports_unreachable), "") { reload++ })
                else -> teams.orEmpty().forEach { team ->
                    val entry = tv.tellypad.core.FollowedSport(league.id, league.name, team.id, team.name)
                    val followed = tv.tellypad.core.Sports.isFollowed(state.followedSports, entry.key)
                    add(
                        switch(team.name, null, followed) {
                            app.home.toggleFollowSport(entry, app.sports)
                        },
                    )
                }
            }
        }
        SettingsScreen(league.name, rows)
    }

    @Composable
    private fun libraryItems(state: SavedState): List<SettingItem> {
        val server = libraryConfig(state)
        val kinds = tv.tellypad.core.MediaServerKind.entries
        return buildList {
            add(
                SettingItem(stringResource(R.string.media_server), null, server?.kind?.label ?: stringResource(R.string.off)) {
                    val nextKind = when (val current = server?.kind) {
                        null -> kinds.first()
                        else -> kinds.getOrNull(kinds.indexOf(current) + 1)
                    }
                    app.home.changeMediaServer(server?.kind, nextKind, forLiveTv = libraryFrom == Page.MORE_CHANNELS)
                    libraryKind = nextKind
                },
            )
            if (server != null) {
                add(
                    SettingItem(
                        stringResource(R.string.media_server_address),
                        null,
                        server.normalizedUrl ?: stringResource(R.string.none),
                        opens = Opens.PAGE,
                    ) {
                        leftLibrary = 1
                        page = Page.LIBRARY_URL
                    },
                )
                add(
                    SettingItem(
                        stringResource(R.string.media_server_token),
                        null,
                        stringResource(if (server.token.isBlank()) R.string.none else R.string.added),
                        opens = Opens.PAGE,
                    ) {
                        leftLibrary = 2
                        page = Page.LIBRARY_TOKEN
                    },
                )
                val searches = state.activeMediaServer == server.kind
                add(
                    switch(stringResource(R.string.media_server_search), instead(state.activeMediaServer?.label, searches), searches) {
                        app.home.setSearchesServer(server.kind, !searches)
                    },
                )
                val tuner = server.kind.tuner
                val live = state.activeLocalTuner == tuner
                add(
                    switch(stringResource(R.string.media_server_live), instead(state.activeLocalTuner?.label, live), live) {
                        app.home.setActiveLocalTuner(tuner.takeIf { !live })
                    },
                )
            }
        }
    }

    /** Says what turning on something that's off would replace, if [used] now. */
    @Composable
    private fun instead(used: String?, isOn: Boolean): String? = used?.takeIf { !isOn }?.let { stringResource(R.string.instead_of, it) }

    @Composable
    private fun ServicesPage(state: SavedState, home: HomeState?) {
        val services = servicesOf(state, home)
        Box(Modifier.fillMaxSize()) {
            val (rows, rowOf) = services(state, home)
            val start = lastMovedService?.let(rowOf::get) ?: leftServices
            // Starts again after a move, to select the service in its new place.
            key(movingService == null, state.serviceOrder) {
                SettingsScreen(
                    stringResource(R.string.your_services),
                    rows,
                    start.coerceIn(0, rows.lastIndex.coerceAtLeast(0)),
                    about = if (services.size > 1) stringResource(R.string.your_services_order) else null,
                )
            }
            val index = services.indexOfFirst { (service, _) -> service.id == movingService }
            if (index < 0) return@Box
            val (service, tvApp) = services[index]
            fun move(label: String, by: Int) = MenuItem(label) {
                lastMovedService = service.id
                movingService = null
                app.home.moveService(service.id, services.mapTo(HashSet()) { it.first.id }, by)
            }
            SideMenu(
                tvApp.label,
                buildList {
                    if (index > 0) add(move(stringResource(R.string.move_up), -1))
                    if (index < services.lastIndex) add(move(stringResource(R.string.move_down), 1))
                },
                onDismiss = {
                    lastMovedService = service.id
                    movingService = null
                },
            )
        }
    }

    @Composable
    private fun LayoutPage(layout: HomeLayout) {
        val sections = layout.normalizedOrder
        val start = lastEditedSection?.let { sections.indexOf(it).takeIf { i -> i >= 0 } } ?: 0
        Box(Modifier.fillMaxSize()) {
            key(editingSection == null, sections) {
                SettingsScreen(
                    stringResource(R.string.home_layout),
                    sections.map { section ->
                        val hidden = !layout.isVisible(section)
                        SettingItem(
                            sectionName(section),
                            null,
                            stringResource(if (hidden) R.string.hidden else R.string.shown),
                        ) {
                            lastEditedSection = section
                            editingSection = section
                        }
                    },
                    start = start,
                )
            }
            editingSection?.let { section ->
                val index = sections.indexOf(section)
                val hidden = !layout.isVisible(section)
                fun action(label: String, run: () -> Unit) = MenuItem(label) {
                    editingSection = null
                    run()
                }
                SideMenu(
                    sectionName(section),
                    buildList {
                        if (index > 0) add(action(stringResource(R.string.move_up)) { app.home.moveHomeSection(section, -1) })
                        if (index in 0 until sections.lastIndex) add(action(stringResource(R.string.move_down)) { app.home.moveHomeSection(section, 1) })
                        if (section != HomeSection.APPS) {
                            add(action(stringResource(if (hidden) R.string.show else R.string.hide)) { app.home.setHomeSectionVisible(section, hidden) })
                        }
                    },
                    onDismiss = { editingSection = null },
                )
            }
        }
    }

    /** Everything about YouTube but its plan, which is under Streaming services. */
    @Composable
    private fun YouTubePage(state: SavedState) {
        val connected = !state.youtubeAccount.isNullOrBlank()
        val subscriptions = if (connected) {
            SettingItem(
                stringResource(R.string.youtube_subscriptions),
                youtubeStatus ?: stringResource(R.string.youtube_subscriptions_connected),
                if (youtubeBusy) stringResource(R.string.youtube_subscriptions_refreshing) else stringResource(R.string.youtube_subscriptions_on),
            ) {
                if (!youtubeBusy) youtubeMenuOpen = true
            }
        } else {
            SettingItem(
                stringResource(R.string.connect_youtube),
                youtubeStatus ?: stringResource(R.string.connect_youtube_about),
                if (youtubeBusy) stringResource(R.string.youtube_subscriptions_connecting) else "",
            ) {
                if (!youtubeBusy) connectYouTube(accountName = null, originProfileId = state.activeProfileId)
            }
        }
        val items = listOf(
            subscriptions,
            SettingItem(
                stringResource(R.string.followed_channels),
                stringResource(R.string.followed_channels_about),
                summarizeList(state.followedYouTubeChannels.map { it.name }),
                opens = Opens.PAGE,
            ) { go(Page.FOLLOWED_CHANNELS) },
            SettingItem(
                stringResource(R.string.youtube_playlist),
                stringResource(R.string.youtube_playlist_about),
                when {
                    state.youtubePlaylistId == null -> stringResource(R.string.none)
                    !state.youtubePlaylistName.isNullOrBlank() -> state.youtubePlaylistName
                    else -> stringResource(R.string.youtube_playlist_linked)
                },
                opens = Opens.PAGE,
            ) { go(Page.YOUTUBE_PLAYLIST) },
            switch(stringResource(R.string.show_shorts), stringResource(R.string.show_shorts_about), state.showShorts) {
                app.home.setShowShorts(!state.showShorts)
            },
            youtubeKeyItem(state),
        )
        Box(Modifier.fillMaxSize()) {
            // Starts again once the menu closes, to select the row it came from.
            key(youtubeMenuOpen) { GroupPage(R.string.youtube_videos, items) }
            if (youtubeMenuOpen) {
                SideMenu(
                    stringResource(R.string.youtube_subscriptions),
                    listOf(
                        MenuItem(stringResource(R.string.youtube_subscriptions_refresh_now)) {
                            youtubeMenuOpen = false
                            connectYouTube(accountName = state.youtubeAccount, originProfileId = state.activeProfileId)
                        },
                        MenuItem(stringResource(R.string.youtube_subscriptions_switch_account)) {
                            youtubeMenuOpen = false
                            connectYouTube(accountName = null, originProfileId = state.activeProfileId)
                        },
                        MenuItem(stringResource(R.string.youtube_subscriptions_disconnect)) {
                            youtubeMenuOpen = false
                            youtubeStatus = null
                            app.home.disconnectYouTubeAccount()
                        },
                    ),
                    onDismiss = { youtubeMenuOpen = false },
                )
            }
        }
    }

    @Composable
    private fun FollowedShowsPage(state: SavedState) = FollowedPage(
        R.string.followed_shows,
        R.string.followed_shows_about,
        R.string.no_followed_shows,
        state.followedSeries,
        name = { it.name },
        source = { it.serviceName },
        unfollowing = unfollowingSeries,
        setUnfollowing = { unfollowingSeries = it },
        unfollow = { app.home.unfollowSeries(it.tmdbId) },
    )

    @Composable
    private fun FollowedChannelsPage(state: SavedState) = FollowedPage(
        R.string.followed_channels,
        R.string.followed_channels_about,
        R.string.no_followed_channels,
        state.followedYouTubeChannels,
        name = { it.name },
        source = { null },
        unfollowing = unfollowingYouTubeChannel,
        setUnfollowing = { unfollowingYouTubeChannel = it },
        unfollow = { app.home.unfollowYouTubeChannel(it.channelId) },
    )

    /** What's [followed], each with a menu to unfollow it, or [empty] if there's nothing. */
    @Composable
    private fun <T : Any> FollowedPage(
        @androidx.annotation.StringRes title: Int,
        @androidx.annotation.StringRes about: Int,
        @androidx.annotation.StringRes empty: Int,
        followed: List<T>,
        name: (T) -> String,
        source: (T) -> String?,
        unfollowing: T?,
        setUnfollowing: (T?) -> Unit,
        unfollow: (T) -> Unit,
    ) {
        val items = if (followed.isEmpty()) {
            listOf(SettingItem(stringResource(R.string.none), stringResource(empty), "") { page = parent })
        } else {
            followed.map { item -> SettingItem(name(item), source(item), stringResource(R.string.following)) { setUnfollowing(item) } }
        }
        Box(Modifier.fillMaxSize()) {
            key(unfollowing == null, followed.size) {
                SettingsScreen(stringResource(title), items, about = stringResource(about))
            }
            if (unfollowing != null) {
                SideMenu(
                    name(unfollowing),
                    listOf(
                        MenuItem(stringResource(R.string.unfollow)) {
                            setUnfollowing(null)
                            unfollow(unfollowing)
                        },
                    ),
                    onDismiss = { setUnfollowing(null) },
                )
            }
        }
    }

    @Composable
    private fun sectionName(section: HomeSection) = stringResource(
        when (section) {
            HomeSection.CONTINUE_WATCHING -> R.string.continue_watching
            HomeSection.DOCK -> R.string.dock
            HomeSection.APPS -> R.string.apps
            else -> section.kindName
        },
    )

    /** Turns a button on or off, first explaining the access it needs if Tellypad hasn't got it. */
    private fun button(isOn: Boolean, set: (Boolean) -> Unit) {
        if (isOn || usesButtons) {
            set(!isOn)
        } else {
            onAgree = { set(true) }
            go(Page.BUTTONS)
        }
    }

    @Composable
    private fun consent(): List<SettingItem> {
        val returnPage = parent
        return listOf(
            SettingItem(stringResource(R.string.buttons_agree), null, "") {
                onAgree()
                pendingAccess = SetupAccess.ACCESSIBILITY
                page = returnPage
                opening(getString(R.string.setting_accessibility)) {
                    app.opener.open(TvSetting.ACCESSIBILITY).also { if (!it && pendingAccess == SetupAccess.ACCESSIBILITY) pendingAccess = null }
                }
            },
            SettingItem(stringResource(R.string.buttons_decline), null, "") { page = returnPage },
        )
    }

    @Composable
    private fun phoneKeysItem(state: SavedState): SettingItem {
        val count = listOf(state.usableKey, state.streamingAvailabilityKey, state.omdbKey, state.youtubeKey).count { !it.isNullOrBlank() }
        val summary = if (count == 0) "" else "$count / 4"
        return SettingItem(
            stringResource(R.string.phone_keys_title),
            stringResource(R.string.phone_keys_about),
            summary,
            opens = Opens.PAGE,
        ) { go(Page.PHONE_KEYS) }
    }

    @Composable
    private fun setupItems(state: SavedState, home: HomeState?): List<SettingItem> {
        val missing = missingRuntimePermissions()
        return buildList {
            if (missing.isNotEmpty()) {
                val aboutId = if (opensInRegion?.second == false) {
                    R.string.allow_permissions_about_tellyport
                } else {
                    R.string.allow_permissions_about
                }
                add(
                    SettingItem(stringResource(R.string.allow_permissions), stringResource(aboutId), stringResource(R.string.allow)) {
                        val summary = missing.joinToString { "$it(rationale=${shouldShowRequestPermissionRationale(it)})" }
                        TellypadLog.event("permissions: requesting batch [%s]", safe(summary))
                        askForPermissions.launch(missing.toTypedArray())
                    },
                )
            }
            add(homeButtonItem(state))
            add(micButtonItem(state))
            add(listingsItem())
            add(playingItem())
            add(batteryItem())
            opensInRegion?.let { (install, allowed) -> add(openInRegionItem(install, allowed)) }
            add(yourServicesItem(state, home))
            add(phoneKeysItem(state))
            add(tmdbKeyItem(state))
            add(streamingAvailabilityKeyItem(state))
            add(omdbKeyItem(state))
            add(youtubeKeyItem(state))
            add(libraryItem(state))
            if (app.sync.available) add(syncItem())
            add(transferItem())
            add(
                SettingItem(stringResource(R.string.done), null, "") {
                    if (rootPage == Page.SETUP) finish() else page = setupFrom
                },
            )
        }.returningTo { leftSetup = it }
    }

    private fun missingRuntimePermissions(): List<String> = Setup.missingRuntimePermissions(
        sharesWatching = sharesWatching || !watchingAvailable,
        showsBattery = showsBattery,
        usesVoice = usesVoice,
        tellyportPermission = opensInRegion?.first?.permission,
        tellyportAllowed = opensInRegion?.second == true,
    )

    private fun nextSetupRow(state: SavedState): Int {
        val completed = buildList {
            if (missingRuntimePermissions().isNotEmpty()) add(false)
            add(usesButtons && state.homeButton)
            add(true) // Mic button (optional)
            add(sharesWatching || !watchingAvailable)
            add(remembersPlaying)
            add(showsBattery)
            opensInRegion?.let { (_, allowed) -> add(allowed) }
            add(true) // Your services (optional)
            add(true) // Set up API keys on your phone (optional)
            add(true) // TMDB key (optional)
            add(true) // Streaming Availability key (optional)
            add(true) // OMDb key (optional)
            add(true) // YouTube key (optional)
            add(true) // Personal library (optional)
            if (app.sync.available) add(true) // Sync settings (optional)
            add(true) // Transfer settings (optional)
        }
        return Setup.nextFocusIndex(completed, fallback = completed.size)
    }

    private fun hintString(hint: SetupHint): Int = when (hint) {
        SetupHint.ACCESSIBILITY_STILL_OFF -> R.string.accessibility_still_off
        SetupHint.ACCESSIBILITY_STILL_OFF_SIDELOAD -> R.string.accessibility_still_off_sideload
        SetupHint.NOTIFICATION_STILL_OFF -> R.string.notification_still_off
        SetupHint.NOTIFICATION_STILL_OFF_SIDELOAD -> R.string.notification_still_off_sideload
    }

    /** The rows of Your services, and which is each service's, by its ID. */
    @Composable
    private fun services(state: SavedState, home: HomeState?): Pair<List<SettingItem>, Map<String, Int>> {
        val rows = mutableListOf<SettingItem>()
        val rowOf = mutableMapOf<String, Int>()
        val services = servicesOf(state, home)
        for ((service, tvApp) in services) {
            val mine = service.id !in state.notMyServices
            rowOf[service.id] = rows.size
            val move = { movingService = service.id }.takeIf { services.size > 1 }
            rows += switch(tvApp.label, null, mine, onLongClick = move) { app.home.setMine(service.id, !mine) }
            // An app that's off offers nothing, so neither do its plan and channels.
            if (!mine) continue
            service.plan?.let { plan ->
                val has = plan.id in state.myPlans
                rows += switch(plan.name, stringResource(R.string.plan_about), has) { app.home.setHasPlan(plan.id, !has) }
            }
            val channels = Services.channelsIn(service.id)
            if (channels.isNotEmpty()) {
                val row = rows.size
                val chosen = channels.filter { it.id in state.myChannels }.joinToString { it.name }.ifEmpty { stringResource(R.string.none) }
                rows += SettingItem(stringResource(R.string.app_channels, tvApp.label), null, chosen, opens = Opens.PAGE) {
                    channelsApp = service.id to tvApp.label
                    lastMovedService = null
                    leftServices = row
                    page = Page.CHANNELS
                }
            }
        }
        return rows to rowOf
    }

    @Composable
    private fun channels(state: SavedState): List<SettingItem> = Services.channelsIn(channelsApp.first).map { channel ->
        val mine = channel.id in state.myChannels
        switch(channel.name, null, mine) { app.home.setChannel(channel.id, !mine) }
    }

    private fun servicesOf(state: SavedState, home: HomeState?) = installedServices(home?.apps?.all.orEmpty(), state.serviceOrder)

    private fun otherAppsOf(state: SavedState, home: HomeState?): List<tv.tellypad.core.TvApp> {
        val all = home?.apps?.all ?: state.apps
        return all
            .filter { it.packageName != tv.tellypad.core.Home.LIVE_TV && (!it.hasTvIcon || it.packageName in state.hiddenApps) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, tv.tellypad.core.TvApp::label))
    }

    @Composable
    private fun otherAppsItems(state: SavedState, home: HomeState?): List<SettingItem> {
        val hiddenPackages = home?.apps?.hidden?.mapTo(HashSet()) { it.packageName }
        return otherAppsSnapshot.map { tvApp ->
            val visible = if (hiddenPackages != null) {
                tvApp.packageName !in hiddenPackages
            } else {
                tv.tellypad.core.Home.isVisible(tvApp, state.shownApps, state.hiddenApps)
            }
            switch(tvApp.label, null, visible) {
                app.home.setAppVisible(tvApp, !visible)
            }
        }
    }

    private fun go(to: Page) {
        // With no services there'd be nothing to select.
        if (to == Page.SERVICES && installedServices(app.home.home.value?.apps?.all.orEmpty()).isEmpty()) return
        // A group opens on its first row, and keeps its place while one of its settings is open.
        if (page == Page.MAIN) left = 0
        if (to == Page.SETUP) {
            leftSetup = 0
            setupFrom = page
        }
        if (to == Page.MIC_BUTTON) {
            leftMic = 0
            micFrom = page
        }
        leftServices = 0
        lastMovedService = null
        parent = page
        page = to
    }

    private fun toggleWatching() {
        when {
            !watchingAvailable -> {
                TellypadLog.warning("permissions: %s unavailable on this device", safe(SharedWatching.PERMISSION))
                Toast.makeText(this, R.string.shared_watching_tv_only, Toast.LENGTH_LONG).show()
            }
            // Android only lets the user take a permission back on the app's own page.
            sharesWatching -> {
                TellypadLog.event("permissions: %s already granted, opening app info", safe(SharedWatching.PERMISSION))
                openAppInfo(R.string.app_info_watching)
            }
            else -> requestRuntimePermission(SharedWatching.PERMISSION, askForWatching)
        }
    }

    private fun openDefaultAssistant() {
        TellypadLog.event("settings: opening default assistant (current=%s)", safe(isDefaultAssistant))
        lifecycleScope.launch {
            val isTv = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
            if (isTv) {
                val voiceInput = android.content.Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS)
                val hasDirectVoiceInput = withContext(Dispatchers.IO) {
                    voiceInput.resolveActivity(packageManager) != null
                }
                if (hasDirectVoiceInput && app.opener.open(TvSetting.ASSISTANT)) return@launch
                TellypadLog.event("assistant: no direct voice-input screen on TV, showing ADB instructions")
                go(Page.DEFAULT_ASSISTANT)
                return@launch
            }
            if (!app.opener.open(TvSetting.ASSISTANT)) {
                Toast.makeText(
                    this@SettingsActivity,
                    getString(R.string.could_not_open, getString(R.string.setting_assistant)),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    @Composable
    private fun DefaultAssistantPage() {
        val targetPackage = if (isDefaultAssistant) GOOGLE_TV_ASSISTANT_PACKAGE else packageName
        val adbCommand = "adb shell cmd role add-role-holder android.app.role.ASSISTANT $targetPackage"
        val copiedMessage = stringResource(R.string.default_assistant_adb_copied)
        val aboutText = stringResource(
            if (isDefaultAssistant) R.string.default_assistant_tv_active_about else R.string.default_assistant_tv_about,
        )
        SettingsScreen(
            stringResource(R.string.setting_assistant),
            listOf(
                SettingItem(
                    stringResource(R.string.default_assistant_adb_title),
                    adbCommand,
                    "",
                ) {
                    val clipboard = getSystemService(android.content.ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("ADB command", adbCommand))
                    Toast.makeText(this, copiedMessage, Toast.LENGTH_SHORT).show()
                    refresh()
                },
                SettingItem(
                    stringResource(R.string.default_assistant_open_apps),
                    stringResource(R.string.default_assistant_open_apps_about),
                    "",
                    opens = Opens.ANDROID,
                ) {
                    opening(getString(R.string.apps)) { app.opener.open(TvSetting.APPS) }
                },
                SettingItem(stringResource(R.string.done), null, "") { page = parent },
            ),
            about = aboutText,
        )
    }

    private fun requestRuntimePermission(
        permission: String,
        launcher: androidx.activity.result.ActivityResultLauncher<String>,
    ) {
        val rationale = shouldShowRequestPermissionRationale(permission)
        TellypadLog.event("permissions: requesting %s (rationale=%s)", safe(permission), safe(rationale))
        launcher.launch(permission)
    }

    private fun handlePermissionResult(permission: String?, allowed: Boolean, fallbackHintRes: Int) {
        val rationale = permission != null && shouldShowRequestPermissionRationale(permission)
        val fallback = !allowed && permission != null && !rationale
        TellypadLog.event(
            "permissions: %s allowed=%s (rationale=%s, fallbackAppInfo=%s)",
            safe(permission ?: "unknown"),
            safe(allowed),
            safe(rationale),
            safe(fallback),
        )
        if (fallback) openAppInfo(fallbackHintRes)
        refresh(advanceSetup = allowed)
    }

    private fun openAppInfo(hintRes: Int? = null) {
        val reason = hintRes?.let {
            try {
                resources.getResourceEntryName(it)
            } catch (e: android.content.res.Resources.NotFoundException) {
                TellypadLog.failure(e, "permissions: unknown app info hint resource")
                null
            }
        } ?: "about"
        TellypadLog.event("permissions: opening app info (reason=%s)", safe(reason))
        if (hintRes != null) Toast.makeText(this, hintRes, Toast.LENGTH_LONG).show()
        opening(getString(R.string.app_info)) { app.opener.openAppInfo(packageName) }
    }

    internal var deliverBugReport: (com.mikelward.androidlog.android.CollectedReport) -> ShareOutcome = { report ->
        DebugReport.deliver(
            context = this,
            log = TellypadLog,
            report = report,
            subject = getString(R.string.bug_report_subject),
            chooserTitle = getString(R.string.bug_report),
            clipboardLabel = getString(R.string.bug_report_subject),
        )
    }

    /** Shares the bug report via Android's share sheet and clipboard on non-TV devices, falling back to QR. */
    private fun shareBugReport(state: SavedState, home: HomeState?) {
        val snapshot = features(state)
        val appCount = home?.apps?.run { dock.size + others.size } ?: 0
        lifecycleScope.launch {
            val report = withContext(Dispatchers.IO) { app.collectBugReport(snapshot, appCount) }
            val outcome = deliverBugReport(report)
            TellypadLog.event("report: %s", safe(outcome))
            when (outcome) {
                ShareOutcome.SHARED -> Unit
                ShareOutcome.COPIED_ONLY -> {
                    Toast.makeText(this@SettingsActivity, R.string.bug_report_copied, Toast.LENGTH_LONG).show()
                    page = Page.BUG_REPORT
                }
                ShareOutcome.FAILED -> {
                    Toast.makeText(this@SettingsActivity, R.string.bug_report_failed, Toast.LENGTH_LONG).show()
                    page = Page.BUG_REPORT
                }
            }
        }
    }

    private fun handleUpdateAction(current: tv.tellypad.apps.UpdateState) {
        lifecycleScope.launch {
            when (current) {
                is tv.tellypad.apps.UpdateState.Available -> {
                    if (!app.updater.install(current.update)) {
                        Toast.makeText(this@SettingsActivity, getString(R.string.could_not_open, getString(R.string.updates)), Toast.LENGTH_LONG).show()
                    }
                }
                tv.tellypad.apps.UpdateState.Checking, tv.tellypad.apps.UpdateState.Downloading -> Unit
                else -> app.updater.check()
            }
        }
    }

    /** Runs [open], and says so if nothing opened. */
    private fun opening(what: String, open: suspend () -> Boolean) {
        lifecycleScope.launch {
            if (!open()) Toast.makeText(this@SettingsActivity, getString(R.string.could_not_open, what), Toast.LENGTH_LONG).show()
        }
    }

    @Composable
    private fun PhoneKeyEntry(
        label: String,
        initial: String = "",
        secret: Boolean = true,
        validate: (String) -> String? = { null },
        onSave: (String) -> Unit,
    ) {
        val currentValidate by androidx.compose.runtime.rememberUpdatedState(validate)
        val currentOnSave by androidx.compose.runtime.rememberUpdatedState(onSave)
        val phone = tv.tellypad.ui.rememberPhonePage(label, secret) { lan, ifShowing, onStopped ->
            tv.tellypad.core.PhoneEntryServer(
                bindAddress = lan,
                title = label,
                secret = secret,
                validate = { currentValidate(it) },
                onSubmit = { value -> ifShowing { currentOnSave(value) } },
                onStopped = onStopped,
            )
        } as? tv.tellypad.ui.PhonePage.Showing
        KeyEntry(
            label = label,
            initial = initial,
            secret = secret,
            phoneUrl = phone?.url,
            phoneQr = phone?.qr,
            vpnOn = phone?.vpnOn == true,
            validate = validate,
            onSave = onSave,
        )
    }

    /** Serves an all-in-one API key form to a phone while this screen is showing. */
    @Composable
    private fun PhoneKeysSetup(state: SavedState) {
        val title = stringResource(R.string.phone_keys_title)
        val tmdbStatus = stringResource(keyStatusLabel(state.usableKey, keyStatus[tv.tellypad.data.ApiKeyKind.TMDB]))
        val saStatus = stringResource(keyStatusLabel(state.streamingAvailabilityKey, keyStatus[tv.tellypad.data.ApiKeyKind.STREAMING_AVAILABILITY]))
        val omdbStatus = stringResource(keyStatusLabel(state.omdbKey, keyStatus[tv.tellypad.data.ApiKeyKind.OMDB]))
        val youtubeStatus = stringResource(keyStatusLabel(state.youtubeKey, keyStatus[tv.tellypad.data.ApiKeyKind.YOUTUBE]))
        val tmdbLabel = stringResource(R.string.tmdb_key)
        val saLabel = stringResource(R.string.streaming_availability_key)
        val omdbLabel = stringResource(R.string.omdb_key)
        val youtubeLabel = stringResource(R.string.youtube_key)
        val tmdbShort = stringResource(R.string.phone_keys_tmdb_short)
        val saShort = stringResource(R.string.phone_keys_sa_short)
        val omdbShort = stringResource(R.string.phone_keys_omdb_short)
        val youtubeShort = stringResource(R.string.phone_keys_youtube_short)
        val currentFields by androidx.compose.runtime.rememberUpdatedState(
            listOf(
                tv.tellypad.core.PhoneFormField(
                    name = "tmdb",
                    label = tmdbLabel,
                    description = tmdbShort,
                    signupUrl = "https://www.themoviedb.org/settings/api",
                    status = tmdbStatus,
                ),
                tv.tellypad.core.PhoneFormField(
                    name = "streaming_availability",
                    label = saLabel,
                    description = saShort,
                    signupUrl = "https://www.movieofthenight.com/about/api",
                    status = saStatus,
                ),
                tv.tellypad.core.PhoneFormField(
                    name = "omdb",
                    label = omdbLabel,
                    description = omdbShort,
                    signupUrl = "https://www.omdbapi.com/apikey.aspx",
                    status = omdbStatus,
                ),
                tv.tellypad.core.PhoneFormField(
                    name = "youtube",
                    label = youtubeLabel,
                    description = youtubeShort,
                    signupUrl = "https://console.cloud.google.com/apis/library/youtube.googleapis.com",
                    status = youtubeStatus,
                ),
            ),
        )
        val phone = tv.tellypad.ui.rememberPhonePage(title) { lan, ifShowing, onStopped ->
            tv.tellypad.core.PhoneEntryServer(
                bindAddress = lan,
                title = title,
                onSubmit = {},
                onStopped = onStopped,
                fields = { currentFields },
                onSubmitFields = { submitted ->
                    ifShowing {
                        submitted["tmdb"]?.let { key ->
                            app.home.setTmdbKey(key)
                            checkSavedKey(tv.tellypad.data.ApiKeyKind.TMDB, key)
                        }
                        submitted["streaming_availability"]?.let { key ->
                            app.home.setStreamingAvailabilityKey(key)
                            checkSavedKey(tv.tellypad.data.ApiKeyKind.STREAMING_AVAILABILITY, key)
                        }
                        submitted["omdb"]?.let { key ->
                            app.home.setOmdbKey(key)
                            checkSavedKey(tv.tellypad.data.ApiKeyKind.OMDB, key)
                        }
                        submitted["youtube"]?.let { key ->
                            app.home.setYoutubeKey(key)
                            checkSavedKey(tv.tellypad.data.ApiKeyKind.YOUTUBE, key)
                        }
                    }
                },
            )
        }
        tv.tellypad.ui.PhoneKeysScreen(
            keys = listOf(
                tv.tellypad.ui.PhoneKeyStatus(tmdbLabel, tmdbShort, tmdbStatus),
                tv.tellypad.ui.PhoneKeyStatus(saLabel, saShort, saStatus),
                tv.tellypad.ui.PhoneKeyStatus(omdbLabel, omdbShort, omdbStatus),
                tv.tellypad.ui.PhoneKeyStatus(youtubeLabel, youtubeShort, youtubeStatus),
            ),
            page = phone,
            onDone = { page = parent },
        )
    }

    /** Serves a bug report to a phone while this is showing. */
    @Composable
    private fun PhoneBugReport(state: SavedState, home: HomeState?) {
        val title = stringResource(R.string.bug_report)
        val build by androidx.compose.runtime.rememberUpdatedState { app.bugReport(features(state), home?.apps?.run { dock.size + others.size } ?: 0) }
        val phone = tv.tellypad.ui.rememberPhonePage(title) { lan, _, onStopped ->
            tv.tellypad.core.PhoneEntryServer(
                bindAddress = lan,
                title = title,
                onSubmit = {},
                onStopped = onStopped,
                report = { build() },
            )
        }
        tv.tellypad.ui.BugReportScreen(phone, onDone = ::leaveBugReport)
    }

    private fun leaveBugReport() {
        leftAbout = AboutScreenRows.BUG_REPORT
        page = Page.ABOUT
    }

    private fun clearKeyChecks() {
        keyCheckJobs.values.forEach { it.cancel() }
        keyCheckJobs.clear()
        keyStatus = emptyMap()
    }

    private fun checkSavedKey(kind: tv.tellypad.data.ApiKeyKind, rawKey: String) {
        keyCheckJobs.remove(kind)?.cancel()
        val cleaned = rawKey.trim()
        if (cleaned.isEmpty()) {
            keyStatus = keyStatus - kind
            return
        }
        app.refreshForKey(kind, cleaned)
        keyStatus = keyStatus + (kind to CheckedKey(cleaned, tv.tellypad.data.KeyCheckResult.CHECKING))
        keyCheckJobs[kind] = lifecycleScope.launch {
            val result = app.verifyApiKey(kind, cleaned)
            if (keyStatus[kind]?.key != cleaned) return@launch
            keyStatus = keyStatus + (kind to CheckedKey(cleaned, result))
            val toast = when (result) {
                tv.tellypad.data.KeyCheckResult.REFUSED -> refusedMessage(kind)
                tv.tellypad.data.KeyCheckResult.QUOTA_EXCEEDED -> quotaMessage(kind)
                else -> null
            }
            if (toast != null) Toast.makeText(this@SettingsActivity, toast, Toast.LENGTH_LONG).show()
        }
    }

    @androidx.annotation.StringRes
    private fun keyStatusLabel(currentKey: String?, checked: CheckedKey?): Int = when {
        currentKey.isNullOrBlank() -> R.string.none
        checked == null || checked.key != currentKey.trim() -> R.string.added
        checked.result == tv.tellypad.data.KeyCheckResult.CHECKING -> R.string.key_checking
        checked.result == tv.tellypad.data.KeyCheckResult.WORKING -> R.string.key_working
        checked.result == tv.tellypad.data.KeyCheckResult.REFUSED -> R.string.key_status_refused
        checked.result == tv.tellypad.data.KeyCheckResult.QUOTA_EXCEEDED -> R.string.key_status_limit
        checked.result == tv.tellypad.data.KeyCheckResult.UNREACHABLE -> R.string.key_status_unreachable
        else -> R.string.added
    }

    @androidx.annotation.StringRes
    private fun refusedMessage(kind: tv.tellypad.data.ApiKeyKind): Int = when (kind) {
        tv.tellypad.data.ApiKeyKind.TMDB -> R.string.key_refused
        tv.tellypad.data.ApiKeyKind.OMDB -> R.string.omdb_key_refused
        tv.tellypad.data.ApiKeyKind.YOUTUBE -> R.string.youtube_key_refused
        tv.tellypad.data.ApiKeyKind.STREAMING_AVAILABILITY -> R.string.streaming_availability_key_refused
    }

    @androidx.annotation.StringRes
    private fun quotaMessage(kind: tv.tellypad.data.ApiKeyKind): Int? = when (kind) {
        tv.tellypad.data.ApiKeyKind.TMDB -> null
        tv.tellypad.data.ApiKeyKind.OMDB -> R.string.omdb_limit_reached
        tv.tellypad.data.ApiKeyKind.YOUTUBE -> R.string.youtube_quota_exceeded
        tv.tellypad.data.ApiKeyKind.STREAMING_AVAILABILITY -> R.string.streaming_availability_quota_exceeded
    }

    /** What's on, in English for whoever reads the report. */
    private fun features(state: SavedState): List<Pair<String, Boolean>> = listOf(
        "Continue watching" to sharesWatching,
        "Remember what's playing" to remembersPlaying,
        "Search movies and shows" to state.canSearchTitles,
        "OMDb key" to !state.omdbKey.isNullOrBlank(),
        "YouTube key" to !state.youtubeKey.isNullOrBlank(),
        "Streaming Availability key" to !state.streamingAvailabilityKey.isNullOrBlank(),
        "Home button" to (usesButtons && state.homeButton),
        "Mic button" to (usesButtons && state.micButton),
        "Default assistant" to isDefaultAssistant,
        "Sort apps by name" to (state.appSort == AppSort.NAME),
        "Open rows on Home" to state.openingRows,
        "Show Shorts" to state.showShorts,
        "Hide when scrolled past" to state.effectiveHideScrolledMode.isEnabled,
        "Hide when scrolled past immediately" to (state.effectiveHideScrolledMode == tv.tellypad.core.HideScrolledMode.RIGHT_AWAY),
        "TMDB recommendations" to state.tmdbRecommendations,
        "Headphone battery" to showsBattery,
        "Reminders over other apps" to remindsOverApps,
        "Media server search" to state.canSearchLibrary,
        "UK channels" to (state.listings(UkGuide) != null),
        "Australian channels" to (state.listings(AustralianGuide) != null),
        "Austrian channels" to (state.listings(AustrianGuide) != null),
        "German channels" to (state.listings(GermanGuide) != null),
        "New Zealand channels" to (state.listings(NewZealandGuide) != null),
        "PBS" to (state.listings(PbsGuide) != null),
        "Open in region" to (opensInRegion?.second == true),
        "Check for updates automatically" to state.checksForUpdates,
    )

    /** Every guide that can be added, and the place chosen for it, plus a local server or tuner. */
    @Composable
    private fun moreChannelsItems(state: SavedState): List<SettingItem> = ListedGuide.all.mapIndexed { index, guide ->
        val address = state.listings(guide)
        val place = guide.places.find { it.address == address }
        val value = when {
            address == null -> stringResource(R.string.off)
            place == null -> stringResource(R.string.listings_own)
            guide.places.size == 1 -> stringResource(R.string.on)
            else -> place.name
        }
        SettingItem(stringResource(guide.title), stringResource(guide.about), value, opens = Opens.PAGE) {
            selectedGuide = guide
            selectedGroup = place?.group
            leftMoreChannels = index
            page = Page.GUIDE
        }
    } + SettingItem(
        stringResource(R.string.personal_library),
        stringResource(R.string.media_server_live_about),
        state.activeLocalTuner?.mediaServer?.label ?: stringResource(R.string.off),
        opens = Opens.PAGE,
    ) {
        leftMoreChannels = ListedGuide.all.size
        openLibrary(state)
    } + SettingItem(
        stringResource(R.string.local_tuner),
        stringResource(R.string.local_tuner_about),
        standaloneTuner(state)?.kind?.label ?: stringResource(R.string.off),
        opens = Opens.PAGE,
    ) {
        leftMoreChannels = ListedGuide.all.size + 1
        leftLocalTuner = 0
        page = Page.LOCAL_TUNER
    }

    @Composable
    private fun localTunerItems(state: SavedState): List<SettingItem> {
        val tuner = standaloneTuner(state)
        val kinds = tv.tellypad.core.LocalTunerKind.entries.filter { it.mediaServer == null }
        return buildList {
            add(
                SettingItem(stringResource(R.string.local_tuner_source), instead(state.activeLocalTuner?.label, tuner != null), tuner?.kind?.label ?: stringResource(R.string.off)) {
                    val nextKind = when (val current = tuner?.kind) {
                        null -> kinds.first()
                        else -> kinds.getOrNull(kinds.indexOf(current) + 1)
                    }
                    app.home.setActiveLocalTuner(nextKind)
                },
            )
            if (tuner != null) {
                add(
                    SettingItem(
                        stringResource(R.string.local_tuner_address),
                        null,
                        tuner.normalizedUrl ?: stringResource(R.string.none),
                        opens = Opens.PAGE,
                    ) {
                        leftLocalTuner = 1
                        page = Page.LOCAL_TUNER_URL
                    },
                )
                if (tuner.kind.acceptsCredentials) {
                    val value = stringResource(if (tuner.token.isNotBlank()) R.string.added else R.string.optional)
                    add(
                        SettingItem(stringResource(R.string.local_tuner_login), null, value, opens = Opens.PAGE) {
                            leftLocalTuner = 2
                            page = Page.LOCAL_TUNER_TOKEN
                        },
                    )
                }
            }
        }
    }

    /** Where [selectedGuide]'s listings come from, [address] now: off, one of its places, or somewhere of the user's own. */
    @Composable
    private fun GuidePage(address: String?) {
        val places = selectedGuide.places
        val chosen = places.find { it.address == address }
        val groups = places.mapNotNull { it.group }.distinct()
        val rows = buildList {
            add(choice(stringResource(R.string.off), address == null) { chooseListings(null) })
            if (groups.isEmpty()) {
                val on = stringResource(R.string.on).takeIf { places.size == 1 }
                places.forEach { place -> add(choice(on ?: place.name, place == chosen) { chooseListings(place.address) }) }
            } else {
                groups.forEach { group ->
                    add(
                        SettingItem(group, null, chosen?.takeIf { it.group == group }?.name.orEmpty(), opens = Opens.PAGE) {
                            selectedGroup = group
                            page = Page.GUIDE_GROUP
                        },
                    )
                }
            }
            add(
                choice(stringResource(R.string.listings_own), address != null && chosen == null, stringResource(R.string.listings_own_about)) {
                    selectedGroup = null
                    page = Page.GUIDE_ADDRESS
                },
            )
        }
        val start = when {
            // Back from a state returns to it, chosen or not.
            groups.isNotEmpty() && selectedGroup != null -> groups.indexOf(selectedGroup) + 1
            address == null -> 0
            chosen == null -> rows.lastIndex
            else -> places.indexOf(chosen) + 1
        }
        SettingsScreen(stringResource(selectedGuide.title), rows, start)
    }

    /** One of several to choose from, with a tick if it's [chosen]. */
    private fun choice(title: String, chosen: Boolean, about: String? = null, onClick: () -> Unit) =
        SettingItem(title, about, "", chosen = chosen, onClick = onClick)

    private fun chooseListings(address: String?) {
        val guide = selectedGuide
        lifecycleScope.launch {
            // Saved first, as Live TV reads it on coming back.
            app.home.setListings(guide, address)
            page = Page.MORE_CHANNELS
        }
    }

    /** Runs a temporary local-Wi-Fi server for exporting or importing a JSON settings bundle from a phone. */
    @Composable
    private fun PhoneTransferSettings(
        state: SavedState,
        onImported: (tv.tellypad.core.SettingsBundle) -> Unit,
        onDone: () -> Unit,
    ) {
        val currentState by androidx.compose.runtime.rememberUpdatedState(state)
        val currentOnImported by androidx.compose.runtime.rememberUpdatedState(onImported)
        val title = stringResource(R.string.transfer_settings)
        val invalidError = stringResource(R.string.transfer_settings_invalid)
        val phone = tv.tellypad.ui.rememberPhonePage(title) { lan, ifShowing, onStopped ->
            tv.tellypad.core.PhoneEntryServer(
                bindAddress = lan,
                title = title,
                secret = false,
                maxBodyBytes = 64 * 1024,
                downloadFilename = tv.tellypad.core.SettingsBundle.DEFAULT_FILENAME,
                exportContent = { tv.tellypad.core.SettingsBundle.encode(currentState.toSettingsBundle()) },
                multiline = true,
                validate = { raw ->
                    if (tv.tellypad.core.SettingsBundle.decode(raw) == null) invalidError else null
                },
                onSubmit = { raw ->
                    val decoded = tv.tellypad.core.SettingsBundle.decode(raw)
                    if (decoded != null) ifShowing { currentOnImported(decoded) }
                },
                onStopped = onStopped,
            )
        }
        tv.tellypad.ui.TransferScreen(phone, onDone)
    }
    companion object {
        private const val GOOGLE_TV_ASSISTANT_PACKAGE = "com.google.android.katniss"
        private const val EXTRA_SETUP = "tv.tellypad.SETUP"
        private const val EXTRA_UPDATE = "tv.tellypad.UPDATE"
        private const val EXTRA_MORE_CHANNELS = "tv.tellypad.MORE_CHANNELS"
        private const val EXTRA_PROFILES = "tv.tellypad.PROFILES"
        private const val STATE_PAGE = "tv.tellypad.STATE_PAGE"
        private const val STATE_PENDING_YOUTUBE_ACCOUNT = "tv.tellypad.STATE_PENDING_YOUTUBE_ACCOUNT"
        private const val STATE_PENDING_YOUTUBE_PROFILE = "tv.tellypad.STATE_PENDING_YOUTUBE_PROFILE"
        private val PASS_THROUGH_CAPTURE_KEYS = setOf(
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_HOME,
            KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_SLEEP,
            KeyEvent.KEYCODE_WAKEUP,
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_MUTE,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
        )

        fun setupIntent(context: android.content.Context): android.content.Intent =
            android.content.Intent(context, SettingsActivity::class.java).putExtra(EXTRA_SETUP, true)

        /** Opens on Profiles management. */
        fun profilesIntent(context: android.content.Context): android.content.Intent =
            android.content.Intent(context, SettingsActivity::class.java).putExtra(EXTRA_PROFILES, true)

        /** Opens on More channels. */
        fun moreChannelsIntent(context: android.content.Context): android.content.Intent =
            android.content.Intent(context, SettingsActivity::class.java).putExtra(EXTRA_MORE_CHANNELS, true)

        /** Opens on About Tellypad's update. */
        fun updateIntent(context: android.content.Context): android.content.Intent =
            android.content.Intent(context, SettingsActivity::class.java).putExtra(EXTRA_UPDATE, true)
    }
}

@Composable
private fun onOff(on: Boolean) = stringResource(if (on) R.string.on else R.string.off)
