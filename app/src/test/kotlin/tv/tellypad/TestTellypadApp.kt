package tv.tellypad

import tv.tellypad.apps.AppUpdater
import tv.tellypad.core.TellypadLog
import tv.tellypad.ui.isTv
import java.util.concurrent.atomic.AtomicInteger

/**
 * The Application under Robolectric: the debug log records, but without the file sink's crash
 * handler (which would replace the test runner's) and without the binder calls for process exits.
 */
class TestTellypadApp : TellypadApp() {
    /** What GitHub answers, so no test asks the real one; null when it can't be reached. */
    @Volatile var releases: String? = null

    /** How often Tellypad asked for its versions. */
    val checks = AtomicInteger()

    /** Optional fake cloud sync client for Settings UI tests. */
    @Volatile var syncClient: tv.tellypad.data.SettingsSyncClient? = null

    override val sync: tv.tellypad.data.SettingsSyncClient
        get() = syncClient ?: super.sync

    /** Optional fake Bluetooth audio controller for Home UI / MainActivity tests. */
    @Volatile var bluetoothAudioController: tv.tellypad.apps.BluetoothAudioController? = null

    override val bluetoothAudio: tv.tellypad.apps.BluetoothAudioController
        get() = bluetoothAudioController ?: super.bluetoothAudio

    /** Optional override for the TV media output switcher intent in tests. */
    @Volatile var tvMediaOutputIntentOverride: (() -> android.content.Intent?)? = null

    override fun tvMediaOutputIntent(): android.content.Intent? =
        tvMediaOutputIntentOverride?.invoke() ?: super.tvMediaOutputIntent()

    /** Stubbed key verification for Settings UI tests so no test calls external APIs. */
    @Volatile var keyVerifier: suspend (tv.tellypad.data.ApiKeyKind, String) -> tv.tellypad.data.KeyCheckResult =
        { _, _ -> tv.tellypad.data.KeyCheckResult.WORKING }

    override suspend fun verifyApiKey(kind: tv.tellypad.data.ApiKeyKind, key: String): tv.tellypad.data.KeyCheckResult =
        keyVerifier(kind, key)

    /** Stubbed key-triggered refresh for Settings UI tests so no test calls external APIs. */
    @Volatile var onRefreshForKey: ((tv.tellypad.data.ApiKeyKind, String) -> Unit)? = null

    override fun refreshForKey(kind: tv.tellypad.data.ApiKeyKind, key: String) {
        onRefreshForKey?.invoke(kind, key)
    }

    /** In-memory sports source so tests never call ESPN over the network. */
    @Volatile var sportsSource: tv.tellypad.data.SportsSource = object : tv.tellypad.data.SportsSource {
        override suspend fun scoreboard(league: tv.tellypad.core.SportLeague, saved: List<tv.tellypad.core.SportEvent>) = emptyList<tv.tellypad.core.SportEvent>()
        override suspend fun current(league: tv.tellypad.core.SportLeague) = emptyList<tv.tellypad.core.SportEvent>()
        override suspend fun teams(league: tv.tellypad.core.SportLeague) = listOf(
            tv.tellypad.core.SportTeam("359", league.id, "Arsenal", "ARS"),
            tv.tellypad.core.SportTeam("363", league.id, "Chelsea", "CHE"),
        )
    }

    override val sports: tv.tellypad.data.SportsSource
        get() = sportsSource

    /** The live channels, in place of this TV's and the guides' that were added. */
    @Volatile var testLiveChannels: List<tv.tellypad.core.LiveChannel>? = null

    override val liveChannels: kotlinx.coroutines.flow.StateFlow<List<tv.tellypad.core.LiveChannel>>
        get() = testLiveChannels?.let { kotlinx.coroutines.flow.MutableStateFlow(it) } ?: super.liveChannels

    /** Runs as the TV's shared rows are read, so a test can hold that up. */
    @Volatile var onReadingCatalog: () -> Unit = {}

    override val sharedPrograms by lazy {
        object : tv.tellypad.apps.SharedPrograms(this@TestTellypadApp) {
            override fun load() = onReadingCatalog().let { super.load() }
        }
    }

    /** In-memory YouTube RSS feed source so tests never call youtube.com over the network. */
    @Volatile var youtubeFeedSource: tv.tellypad.data.YouTubeFeedSource = object : tv.tellypad.data.YouTubeFeedSource {
        override suspend fun feed(channelId: String) = null
    }

    override val youtubeFeeds: tv.tellypad.data.YouTubeFeedSource
        get() = youtubeFeedSource

    /** What the listings' address answers, so no test asks a real one; null when it can't be reached. */
    @Volatile var listings: String? = null

    override fun listingsSource(guide: tv.tellypad.core.ListedGuide) = object : tv.tellypad.data.ListingsSource(this@TestTellypadApp, guide, tv.tellypad.data.ListingsSource.nameFor(guide)) {
        override fun open(address: String) = (listings ?: throw java.io.IOException("Can't be reached")).byteInputStream()
    }

    override val sharedWatching by lazy {
        object : tv.tellypad.apps.SharedWatching(this@TestTellypadApp) {
            override fun isAvailable(): Boolean = isTv
        }
    }

    override val updater by lazy { AppUpdater(this, isDebug = true, currentVersionCode = 15, fetchText = { checks.incrementAndGet(); releases }, memory = updateMemory) }

    override val shimmerEnabled: Boolean = false

    override fun installDiagnosticLog() {
        TellypadLog.clearSinks()
    }

    override fun logProcessExits() = Unit

    /** Would read the saved state, which some tests open for themselves. */
    override fun rescheduleReminders() = Unit
}
