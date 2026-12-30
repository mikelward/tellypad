package tv.tellypad.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import tv.tellypad.core.GuideChannel
import tv.tellypad.core.LocalLiveTv
import tv.tellypad.core.LocalTunerConfig
import tv.tellypad.core.LocalTunerKind
import tv.tellypad.core.LiveChannel
import tv.tellypad.core.TellypadLog
import java.io.IOException

/** Live TV channels from the configured home server or tuner ([config]); none while off or incomplete. */
class AddedLocalGuide(
    private val source: LocalGuideSource,
    private val config: Flow<LocalTunerConfig?>,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _channels = MutableStateFlow<List<GuideChannel>?>(null)

    /** Null until it's known whether a local server or tuner is configured. */
    val channels: StateFlow<List<GuideChannel>?> get() = _channels
    private val _isReading = MutableStateFlow(false)

    /** True while channels or listings are being fetched from the home server or tuner. */
    val isReading: StateFlow<Boolean> get() = _isReading
    internal var reading: Job? = null
    private val _failed = Channel<LocalTunerKind>(Channel.CONFLATED)

    /** Emits the server/tuner kind each time refreshing its local guide fails. */
    val failed: Flow<LocalTunerKind> = _failed.receiveAsFlow()

    /** Shows cached local channels immediately and refreshes from the LAN when stale. Call on the main thread. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun refresh(dispatcher: CoroutineDispatcher) {
        if (reading?.isActive == true) return
        reading = scope.launch(dispatcher) { config.distinctUntilChanged().mapLatest(::read).first() }
    }

    /** Currently-airing local channels from the cached snapshot, for Search and Sports matching. */
    suspend fun live(nowMillis: Long): List<LiveChannel> {
        val current = config.first()?.takeIf { it.isReady } ?: return emptyList()
        return LocalLiveTv.live(source.saved(current), nowMillis)
    }

    private suspend fun read(current: LocalTunerConfig?) {
        _failed.tryReceive()
        if (current == null || !current.isReady) {
            _channels.value = emptyList()
            _isReading.value = false
            return
        }
        val saved = source.saved(current)
        val isFresh = saved?.isFresh(now()) == true
        if (isFresh) {
            _channels.value = LocalLiveTv.guide(saved, now(), reading = false)
            _isReading.value = false
            return
        }
        _isReading.value = true
        try {
            _channels.value = LocalLiveTv.guide(saved, now(), reading = true)
            val read = try {
                source.read(current)
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                TellypadLog.failure(e, "local-guide: couldn't refresh")
                null
            }
            _channels.value = LocalLiveTv.guide(read ?: saved, now(), reading = false)
            if (read == null) _failed.trySend(current.kind)
        } finally {
            _isReading.value = false
        }
    }
}
