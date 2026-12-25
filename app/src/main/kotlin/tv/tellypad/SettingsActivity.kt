package tv.tellypad

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.tellypad.apps.ButtonService
import tv.tellypad.apps.PlaybackListener
import tv.tellypad.apps.SharedWatching
import tv.tellypad.apps.Tellyport
import tv.tellypad.apps.installedServices
import tv.tellypad.core.AppSort
import tv.tellypad.core.HomeLayout
import tv.tellypad.core.HomeSection
import tv.tellypad.core.Services
import tv.tellypad.core.TvSetting
import tv.tellypad.data.SavedState
import tv.tellypad.ui.AboutScreen
import tv.tellypad.ui.KeyEntry
import tv.tellypad.ui.MenuItem
import tv.tellypad.ui.SettingItem
import tv.tellypad.ui.SettingsScreen
import tv.tellypad.ui.SideMenu
import tv.tellypad.ui.TellypadTheme

class SettingsActivity : ComponentActivity() {
    private val app get() = application as TellypadApp
    private var sharesWatching by mutableStateOf(false)
    private var remembersPlaying by mutableStateOf(false)
    private var showsBattery by mutableStateOf(false)

    /** Null without Tellyport; otherwise whether Tellypad may ask it. */
    private var opensInRegion by mutableStateOf<Pair<Tellyport.Install, Boolean>?>(null)

    private val askForTellyport = registerForActivityResult(RequestPermission()) { allowed ->
        val permission = opensInRegion?.first?.permission
        if (!allowed && permission != null && !shouldShowRequestPermissionRationale(permission)) openAppInfo()
        refresh()
    }

    private val askForBluetooth = registerForActivityResult(RequestPermission()) { allowed ->
        if (!allowed && !shouldShowRequestPermissionRationale(android.Manifest.permission.BLUETOOTH_CONNECT)) openAppInfo()
        refresh()
    }

    private enum class Page { MAIN, SETUP, SERVICES, CHANNELS, KEY, OMDB_KEY, YOUTUBE_KEY, BUTTONS, LAYOUT, LIBRARY, LIBRARY_URL, LIBRARY_TOKEN, ABOUT }

    /** The page Settings opened on, which Back leaves from. */
    private var rootPage = Page.MAIN
    private var page by mutableStateOf(Page.MAIN)
    private var editingSection by mutableStateOf<HomeSection?>(null)
    private var lastEditedSection by mutableStateOf<HomeSection?>(null)

    private var usesButtons by mutableStateOf(false)
    private var isDefaultAssistant by mutableStateOf(false)

    /** Turns on the setting the user asked for, once they agree to what it needs. */
    private var onAgree: () -> Unit = {}

    /** The setting that led to another page, to come back to. */
    private var left = 0

    /** The app whose channels are showing, by service ID and name, and its row in Your services. */
    private var channelsApp by mutableStateOf("" to "")
    private var leftServices = 0
    private var leftLibrary = 0

    private val askForWatching = registerForActivityResult(RequestPermission()) { allowed ->
        // Refused for good, Android stops asking: its own page is then the only way.
        if (!allowed && !shouldShowRequestPermissionRationale(SharedWatching.PERMISSION)) openAppInfo()
        refresh()
    }

    override fun onStart() {
        super.onStart()
        app.home.needed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        rootPage = when {
            intent.getBooleanExtra(EXTRA_SETUP, false) -> Page.SETUP
            intent.getBooleanExtra(EXTRA_UPDATE, false) -> Page.ABOUT
            else -> Page.MAIN
        }
        page = rootPage
        setContent {
            TellypadTheme {
                val state by app.home.state.collectAsStateWithLifecycle(SavedState())
                val home by app.home.home.collectAsStateWithLifecycle()
                val updateState by app.updater.state.collectAsStateWithLifecycle()
                val newVersion by app.newVersion.collectAsStateWithLifecycle()
                BackHandler(page != rootPage) {
                    editingSection = null
                    page = when (page) {
                        Page.CHANNELS -> Page.SERVICES
                        Page.LIBRARY_URL, Page.LIBRARY_TOKEN -> Page.LIBRARY
                        else -> rootPage
                    }
                }
                when (page) {
                    Page.MAIN -> SettingsScreen(stringResource(R.string.tellypad_settings), items(state, home, newVersion != null), left)
                    Page.SETUP -> SettingsScreen(
                        stringResource(R.string.setup_title),
                        setupItems(state),
                        left,
                        about = stringResource(R.string.setup_about),
                    )
                    Page.SERVICES -> {
                        val rows = services(state, home)
                        SettingsScreen(stringResource(R.string.your_services), rows, leftServices.coerceIn(0, rows.lastIndex.coerceAtLeast(0)))
                    }
                    Page.CHANNELS -> SettingsScreen(
                        stringResource(R.string.app_channels, channelsApp.second),
                        channels(state),
                        about = stringResource(R.string.app_channels_about),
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
                    Page.LIBRARY_URL -> {
                        val invalidAddress = stringResource(R.string.media_server_address_invalid)
                        PhoneKeyEntry(
                            label = stringResource(R.string.media_server_address_enter),
                            initial = state.mediaServer?.url.orEmpty(),
                            secret = false,
                            validate = { entered ->
                                if (entered.isNotEmpty() && tv.tellypad.core.PersonalLibrary.normalizeBaseUrl(entered) == null) {
                                    invalidAddress
                                } else {
                                    null
                                }
                            },
                        ) { entered ->
                            val current = state.mediaServer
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
                        val current = state.mediaServer
                        if (current != null && entered.isNotEmpty()) {
                            app.home.setMediaServer(current.copy(token = entered))
                        }
                        page = Page.LIBRARY
                    }
                    Page.ABOUT -> AboutScreen(
                        version = BuildConfig.VERSION_NAME,
                        onVersion = ::openAppInfo,
                        updateState = updateState,
                        isDebug = app.updater.isDebug,
                        onUpdateAction = { handleUpdateAction(updateState) },
                        onOpenPlayStore = { opening(getString(R.string.google_play)) { app.updater.openPlayStore() } },
                        checksForUpdates = state.checksForUpdates,
                        onChecksForUpdates = { app.home.setChecksForUpdates(!state.checksForUpdates) },
                        // Opened for the update, so that's what's selected.
                        start = if (rootPage == Page.ABOUT) 1 else 0,
                    )
                    Page.KEY -> PhoneKeyEntry(
                        label = stringResource(R.string.tmdb_key_enter),
                        secret = true,
                    ) { key ->
                        if (key.isNotEmpty()) app.home.setTmdbKey(key)
                        page = Page.MAIN
                    }
                    Page.OMDB_KEY -> PhoneKeyEntry(
                        label = stringResource(R.string.omdb_key_enter),
                        secret = true,
                    ) { key ->
                        app.home.setOmdbKey(key)
                        page = Page.MAIN
                    }
                    Page.YOUTUBE_KEY -> PhoneKeyEntry(
                        label = stringResource(R.string.youtube_key_enter),
                        secret = true,
                    ) { key ->
                        app.home.setYoutubeKey(key)
                        page = Page.MAIN
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                sharesWatching = app.sharedWatching.isAllowed()
                remembersPlaying = PlaybackListener.isAllowed(app)
                showsBattery = tv.tellypad.apps.hasBluetoothPermission(app)
                usesButtons = ButtonService.isAllowed(app)
                isDefaultAssistant = tv.tellypad.apps.AssistantService.isDefault(app)
                opensInRegion = app.tellyport.installed()?.let { it to app.tellyport.isAllowed(it) }
            }
            app.tellyport.prepare()
        }
    }

    @Composable
    private fun items(state: SavedState, home: HomeState?, updateAvailable: Boolean): List<SettingItem> {
        val choices = choices(state, home)
        val news = if (updateAvailable) stringResource(R.string.update_available) else ""
        return choices + SettingItem(stringResource(R.string.about), stringResource(R.string.about_about), news) { go(Page.ABOUT, choices.size) }
    }

    @Composable
    private fun choices(state: SavedState, home: HomeState?): List<SettingItem> = listOf(
        SettingItem(stringResource(R.string.continue_watching), stringResource(R.string.shared_watching_about), onOff(sharesWatching)) {
            // Android only lets the user take a permission back on the app's own page.
            if (sharesWatching) openAppInfo() else askForWatching.launch(SharedWatching.PERMISSION)
        },
        SettingItem(stringResource(R.string.remember_playing), stringResource(R.string.remember_playing_about), onOff(remembersPlaying)) {
            opening(getString(R.string.notification_access)) { app.opener.openNotificationAccess() }
        },
        SettingItem(stringResource(R.string.search_titles), stringResource(R.string.search_titles_about), onOff(state.canSearchTitles)) {
            if (state.usableKey == null) go(Page.KEY, 2) else app.home.setSearchesTitles(!state.searchesTitles)
        },
        SettingItem(
            stringResource(R.string.your_services),
            stringResource(R.string.your_services_about),
            servicesOf(home).filter { (service, _) -> service.id !in state.notMyServices }.joinToString { (_, app) -> app.label }.ifEmpty { stringResource(R.string.none) },
        ) { go(Page.SERVICES, 3) },
        SettingItem(
            stringResource(R.string.tmdb_key),
            stringResource(R.string.tmdb_key_about),
            stringResource(if (state.usableKey == null) R.string.none else R.string.added),
        ) { go(Page.KEY, 4) },
        SettingItem(
            stringResource(R.string.omdb_key),
            stringResource(R.string.omdb_key_about),
            stringResource(if (state.omdbKey.isNullOrBlank()) R.string.none else R.string.added),
        ) { go(Page.OMDB_KEY, 5) },
        SettingItem(
            stringResource(R.string.youtube_key),
            stringResource(R.string.youtube_key_about),
            stringResource(if (state.youtubeKey.isNullOrBlank()) R.string.none else R.string.added),
        ) { go(Page.YOUTUBE_KEY, 6) },
        SettingItem(stringResource(R.string.home_button), stringResource(R.string.home_button_about), onOff(usesButtons && state.homeButton)) {
            button(usesButtons && state.homeButton, 7, app.home::setHomeButton)
        },
        SettingItem(stringResource(R.string.mic_button), stringResource(R.string.mic_button_about), onOff(usesButtons && state.micButton)) {
            button(usesButtons && state.micButton, 8, app.home::setMicButton)
        },
        SettingItem(stringResource(R.string.setting_assistant), stringResource(R.string.default_assistant_about), onOff(isDefaultAssistant)) {
            opening(getString(R.string.setting_assistant)) { app.opener.open(TvSetting.ASSISTANT) }
        },
        SettingItem(stringResource(R.string.google_home), stringResource(R.string.google_home_about), stringResource(R.string.open)) {
            ButtonService.visitGoogle(true)
            opening(getString(R.string.google_home)) { app.opener.openGoogleHome() }
        },
        SettingItem(
            stringResource(R.string.home_layout),
            stringResource(R.string.home_layout_about),
            state.homeLayout.visible.map { sectionName(it) }.joinToString(" · "),
        ) {
            lastEditedSection = null
            go(Page.LAYOUT, 11)
        },
        SettingItem(
            stringResource(R.string.app_sort),
            null,
            stringResource(if (state.appSort == AppSort.NAME) R.string.app_sort_name else R.string.app_sort_used),
        ) {
            app.home.setAppSort(if (state.appSort == AppSort.NAME) AppSort.MOST_USED else AppSort.NAME)
        },
        SettingItem(stringResource(R.string.headphone_battery), stringResource(R.string.headphone_battery_about), onOff(showsBattery)) {
            if (showsBattery) openAppInfo() else askForBluetooth.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
        },
        SettingItem(
            stringResource(R.string.personal_library),
            stringResource(R.string.personal_library_about),
            state.mediaServer?.kind?.label ?: stringResource(R.string.off),
        ) {
            leftLibrary = 0
            go(Page.LIBRARY, 14)
        },
    ) + listOfNotNull(
        opensInRegion?.let { (install, allowed) ->
            SettingItem(stringResource(R.string.open_in_region), stringResource(R.string.open_in_region_about), onOff(allowed)) {
                if (allowed) openAppInfo() else askForTellyport.launch(install.permission)
            }
        },
    )

    @Composable
    private fun libraryItems(state: SavedState): List<SettingItem> {
        val server = state.mediaServer
        val kinds = tv.tellypad.core.MediaServerKind.entries
        return buildList {
            add(
                SettingItem(stringResource(R.string.media_server), null, server?.kind?.label ?: stringResource(R.string.off)) {
                    val nextKind = when (val current = server?.kind) {
                        null -> kinds.first()
                        else -> kinds.getOrNull(kinds.indexOf(current) + 1)
                    }
                    app.home.setActiveMediaServer(nextKind)
                },
            )
            if (server != null) {
                add(
                    SettingItem(
                        stringResource(R.string.media_server_address),
                        null,
                        server.normalizedUrl ?: stringResource(R.string.none),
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
                    ) {
                        leftLibrary = 2
                        page = Page.LIBRARY_TOKEN
                    },
                )
            }
        }
    }

    @Composable
    private fun LayoutPage(layout: HomeLayout) {
        val start = lastEditedSection?.let { layout.order.indexOf(it).takeIf { i -> i >= 0 } } ?: 0
        Box(Modifier.fillMaxSize()) {
            key(editingSection == null, layout.order) {
                SettingsScreen(
                    stringResource(R.string.home_layout),
                    layout.order.map { section ->
                        val hidden = section in layout.hidden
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
                val index = layout.order.indexOf(section)
                val hidden = section in layout.hidden
                fun action(label: String, run: () -> Unit) = MenuItem(label) {
                    editingSection = null
                    run()
                }
                SideMenu(
                    sectionName(section),
                    buildList {
                        if (index > 0) add(action(stringResource(R.string.move_up)) { app.home.moveHomeSection(section, -1) })
                        if (index in 0 until layout.order.lastIndex) add(action(stringResource(R.string.move_down)) { app.home.moveHomeSection(section, 1) })
                        if (section != HomeSection.APPS) {
                            add(action(stringResource(if (hidden) R.string.show else R.string.hide)) { app.home.setHomeSectionVisible(section, hidden) })
                        }
                    },
                    onDismiss = { editingSection = null },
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
        },
    )

    /** Turns a button on or off, first explaining the access it needs if Tellypad hasn't got it. */
    private fun button(isOn: Boolean, from: Int, set: (Boolean) -> Unit) {
        if (isOn || usesButtons) {
            set(!isOn)
        } else {
            onAgree = { set(true) }
            go(Page.BUTTONS, from)
        }
    }

    @Composable
    private fun consent(): List<SettingItem> {
        val returnPage = rootPage
        return listOf(
            SettingItem(stringResource(R.string.buttons_agree), null, "") {
                onAgree()
                page = returnPage
                opening(getString(R.string.setting_accessibility)) { app.opener.open(TvSetting.ACCESSIBILITY) }
            },
            SettingItem(stringResource(R.string.buttons_decline), null, "") { page = returnPage },
        )
    }

    @Composable
    private fun setupItems(state: SavedState): List<SettingItem> = listOf(
        SettingItem(stringResource(R.string.home_button), stringResource(R.string.home_button_about), onOff(usesButtons && state.homeButton)) {
            button(usesButtons && state.homeButton, 0, app.home::setHomeButton)
        },
        SettingItem(stringResource(R.string.mic_button), stringResource(R.string.mic_button_about), onOff(usesButtons && state.micButton)) {
            button(usesButtons && state.micButton, 1, app.home::setMicButton)
        },
        SettingItem(stringResource(R.string.continue_watching), stringResource(R.string.shared_watching_about), onOff(sharesWatching)) {
            if (sharesWatching) openAppInfo() else askForWatching.launch(SharedWatching.PERMISSION)
        },
        SettingItem(stringResource(R.string.remember_playing), stringResource(R.string.remember_playing_about), onOff(remembersPlaying)) {
            opening(getString(R.string.notification_access)) { app.opener.openNotificationAccess() }
        },
        SettingItem(stringResource(R.string.headphone_battery), stringResource(R.string.headphone_battery_about), onOff(showsBattery)) {
            if (showsBattery) openAppInfo() else askForBluetooth.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
        },
        SettingItem(stringResource(R.string.done), null, "") { finish() },
    )

    @Composable
    private fun services(state: SavedState, home: HomeState?): List<SettingItem> {
        val rows = mutableListOf<SettingItem>()
        for ((service, tvApp) in servicesOf(home)) {
            val mine = service.id !in state.notMyServices
            rows += SettingItem(tvApp.label, null, onOff(mine)) { app.home.setMine(service.id, !mine) }
            // An app that's off offers nothing, so neither do its plan and channels.
            if (!mine) continue
            service.plan?.let { plan ->
                val has = plan.id in state.myPlans
                rows += SettingItem(plan.name, stringResource(R.string.plan_about), onOff(has)) { app.home.setHasPlan(plan.id, !has) }
            }
            val channels = Services.channelsIn(service.id)
            if (channels.isNotEmpty()) {
                val row = rows.size
                val chosen = channels.filter { it.id in state.myChannels }.joinToString { it.name }.ifEmpty { stringResource(R.string.none) }
                rows += SettingItem(stringResource(R.string.app_channels, tvApp.label), null, chosen) {
                    channelsApp = service.id to tvApp.label
                    leftServices = row
                    page = Page.CHANNELS
                }
            }
        }
        return rows
    }

    @Composable
    private fun channels(state: SavedState): List<SettingItem> = Services.channelsIn(channelsApp.first).map { channel ->
        val mine = channel.id in state.myChannels
        SettingItem(channel.name, null, onOff(mine)) { app.home.setChannel(channel.id, !mine) }
    }

    private fun servicesOf(home: HomeState?) = installedServices(home?.apps?.run { dock + others }.orEmpty())

    private fun go(to: Page, from: Int) {
        // With no services there'd be nothing to select.
        if (to == Page.SERVICES && servicesOf(app.home.home.value).isEmpty()) return
        left = from
        leftServices = 0
        page = to
    }

    private fun openAppInfo() = opening(getString(R.string.app_info)) { app.opener.openAppInfo(packageName) }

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
        var phoneUrl by androidx.compose.runtime.remember(label) { androidx.compose.runtime.mutableStateOf<String?>(null) }
        var phoneQr by androidx.compose.runtime.remember(label) { androidx.compose.runtime.mutableStateOf<tv.tellypad.ui.QrCodeMatrix?>(null) }
        var vpnOn by androidx.compose.runtime.remember(label) { androidx.compose.runtime.mutableStateOf(false) }
        val currentValidate by androidx.compose.runtime.rememberUpdatedState(validate)
        val currentOnSave by androidx.compose.runtime.rememberUpdatedState(onSave)
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        androidx.compose.runtime.DisposableEffect(label, secret, lifecycle) {
            val generation = java.util.concurrent.atomic.AtomicLong(0L)
            val serverRef = java.util.concurrent.atomic.AtomicReference<tv.tellypad.core.PhoneEntryServer?>(null)
            var startJob: kotlinx.coroutines.Job? = null

            fun stopAsync(target: tv.tellypad.core.PhoneEntryServer?) {
                if (target != null) kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { target.stop() }
            }

            fun stopServer() {
                generation.incrementAndGet()
                startJob?.cancel()
                startJob = null
                stopAsync(serverRef.getAndSet(null))
                phoneUrl = null
                phoneQr = null
            }

            fun startServer() {
                val myGen = generation.incrementAndGet()
                startJob?.cancel()
                stopAsync(serverRef.getAndSet(null))
                startJob = lifecycleScope.launch {
                    val lan = withContext(Dispatchers.IO) { tv.tellypad.apps.findLanAddress(app) } ?: return@launch
                    if (generation.get() != myGen) return@launch
                    val insideVpn = withContext(Dispatchers.IO) { tv.tellypad.apps.isInsideFullVpn(app) }
                    val started = withContext(Dispatchers.IO) {
                        try {
                            val candidate = tv.tellypad.core.PhoneEntryServer(
                                bindAddress = lan,
                                title = label,
                                secret = secret,
                                validate = { currentValidate(it) },
                                onSubmit = { value ->
                                    if (generation.get() == myGen) {
                                        lifecycleScope.launch {
                                            if (generation.get() == myGen) currentOnSave(value)
                                        }
                                    }
                                },
                                onStopped = {
                                    lifecycleScope.launch {
                                        if (generation.get() == myGen) {
                                            phoneUrl = null
                                            phoneQr = null
                                        }
                                    }
                                },
                            )
                            candidate.start()
                            val qr = tv.tellypad.ui.QrCodeEncoder.encode(candidate.url)
                            if (generation.get() != myGen || !serverRef.compareAndSet(null, candidate)) {
                                candidate.stop()
                                null
                            } else if (generation.get() != myGen) {
                                if (serverRef.compareAndSet(candidate, null)) candidate.stop()
                                null
                            } else {
                                candidate to qr
                            }
                        } catch (e: java.io.IOException) {
                            tv.tellypad.core.TellypadLog.failure(e, "phone: couldn't start entry page")
                            null
                        }
                    }
                    if (started != null && generation.get() == myGen) {
                        vpnOn = insideVpn
                        phoneUrl = started.first.url
                        phoneQr = started.second
                    }
                }
            }

            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                when (event) {
                    androidx.lifecycle.Lifecycle.Event.ON_START -> startServer()
                    androidx.lifecycle.Lifecycle.Event.ON_STOP -> stopServer()
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                startServer()
            }
            onDispose {
                lifecycle.removeObserver(observer)
                stopServer()
            }
        }
        KeyEntry(
            label = label,
            initial = initial,
            secret = secret,
            phoneUrl = phoneUrl,
            phoneQr = phoneQr,
            vpnOn = vpnOn,
            validate = validate,
            onSave = onSave,
        )
    }

    companion object {
        private const val EXTRA_SETUP = "tv.tellypad.SETUP"
        private const val EXTRA_UPDATE = "tv.tellypad.UPDATE"

        fun setupIntent(context: android.content.Context): android.content.Intent =
            android.content.Intent(context, SettingsActivity::class.java).putExtra(EXTRA_SETUP, true)

        /** Opens on About Tellypad's update. */
        fun updateIntent(context: android.content.Context): android.content.Intent =
            android.content.Intent(context, SettingsActivity::class.java).putExtra(EXTRA_UPDATE, true)
    }
}

@Composable
private fun onOff(on: Boolean) = stringResource(if (on) R.string.on else R.string.off)
