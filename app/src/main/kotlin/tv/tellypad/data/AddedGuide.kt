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
import tv.tellypad.core.ListedGuide
import tv.tellypad.core.Listings
import tv.tellypad.core.LiveChannel
import tv.tellypad.core.TellypadLog
import java.io.IOException

/** The channels of [guide], for Live TV, with listings from [address]; none while that's null. */
class AddedGuide(val guide: ListedGuide, private val source: ListingsSource, private val address: Flow<String?>, private val scope: CoroutineScope) {
    private val _channels = MutableStateFlow<List<GuideChannel>?>(null)

    /** Null until it's known whether the user added them. */
    val channels: StateFlow<List<GuideChannel>?> get() = _channels
    private val _isReading = MutableStateFlow(false)

    /** True while new listings are being fetched for this guide. */
    val isReading: StateFlow<Boolean> get() = _isReading
    internal var reading: Job? = null
    private val _failed = Channel<Unit>(Channel.CONFLATED)

    /** Says each time new listings couldn't be read, once. One that fails before the page listens is kept for it. */
    val failed: Flow<Unit> = _failed.receiveAsFlow()

    /** Shows the listings kept from last time, and reads new ones if those are old. Call on the main thread. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun refresh(dispatcher: CoroutineDispatcher) {
        if (reading?.isActive == true) return
        // Starts again if the address changes before it's done.
        reading = scope.launch(dispatcher) { address.distinctUntilChanged().mapLatest(::read).first() }
    }

    /** The next few hours of the listings kept as [version]. */
    private class Soon(val version: Any, val from: Long, val listings: Listings)
    @Volatile private var soon: Soon? = null

    /** What's on [now], from the listings kept. Opening those takes seconds on a slow TV, so it's only done every few hours, or for new ones. */
    suspend fun live(now: Long): List<LiveChannel> {
        val address = address.first()
        if (address == null) {
            soon = null
            return emptyList()
        }
        val version = source.savedVersion()
        val known = soon?.takeIf { it.version == version && it.listings.address == address && now - it.from in 0 until SOON_MILLIS }
            ?: Soon(version, now, (source.saved(address) ?: Listings.none(address)).between(now, now + SOON_MILLIS)).also { soon = it }
        return guide.live(known.listings, now)
    }

    private suspend fun read(address: String?) {
        // An earlier failure nobody was told of is out of date now.
        _failed.tryReceive()
        if (address == null) {
            _channels.value = emptyList()
            _isReading.value = false
            return
        }
        val saved = source.saved(address)
        if (saved != null && saved.isFresh(System.currentTimeMillis())) {
            _channels.value = guide.guide(saved, System.currentTimeMillis(), reading = false)
            _isReading.value = false
            return
        }
        _isReading.value = true
        try {
            _channels.value = guide.guide(saved ?: Listings.none(address), System.currentTimeMillis(), reading = true)
            val read = try {
                source.read(address)
            } catch (e: IOException) {
                // Stopping for another address isn't a failure.
                currentCoroutineContext().ensureActive()
                TellypadLog.failure(e, "listings: couldn't read new ones")
                null
            }
            _channels.value = guide.guide(read ?: saved ?: Listings.none(address), System.currentTimeMillis(), reading = false)
            if (read == null) _failed.trySend(Unit)
        } finally {
            _isReading.value = false
        }
    }

    private companion object {
        const val SOON_MILLIS = 6 * 60 * 60 * 1000L
    }
}
