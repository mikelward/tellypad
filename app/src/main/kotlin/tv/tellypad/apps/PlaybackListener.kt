package tv.tellypad.apps

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import tv.tellypad.TellypadApp
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.WatchItem
import tv.tellypad.core.YouTubeVideos

/**
 * Remembers what was playing, for apps that don't share it with the TV. Android gives this only
 * to an app with notification access; Tellypad reads no notifications.
 */
class PlaybackListener : NotificationListenerService() {
    // Asking other apps what's playing can take a while, so it all happens on a thread of its own,
    // the only one to touch what's below.
    private val thread by lazy { HandlerThread("playing").apply { start() } }
    private val worker by lazy { Handler(thread.looper) }
    private val watched = mutableMapOf<MediaController, Followed>()
    private class Followed(val playing: Playing, val callback: MediaController.Callback)

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }

    override fun onListenerConnected() {
        worker.post {
            TellypadLog.event("playing: connected")
            val sessions = getSystemService(MediaSessionManager::class.java)
            val self = ComponentName(this, PlaybackListener::class.java)
            try {
                sessions.addOnActiveSessionsChangedListener(sessionsChanged, self, worker)
                follow(sessions.getActiveSessions(self))
            } catch (e: SecurityException) {
                TellypadLog.failure(e, "playing: access was taken away")
            }
        }
    }

    override fun onListenerDisconnected() {
        worker.post { stopFollowing() }
    }

    override fun onDestroy() {
        super.onDestroy()
        worker.post { stopFollowing() }
        thread.quitSafely()
    }

    private fun stopFollowing() {
        TellypadLog.event("playing: disconnected")
        getSystemService(MediaSessionManager::class.java).removeOnActiveSessionsChangedListener(sessionsChanged)
        follow(emptyList())
    }

    private fun follow(controllers: List<MediaController>) {
        val tokens = controllers.mapTo(HashSet()) { it.sessionToken }
        watched.entries.removeAll { (controller, followed) ->
            (controller.sessionToken !in tokens).also { gone ->
                if (gone) {
                    controller.unregisterCallback(followed.callback)
                    // It can go without saying it stopped.
                    followed.playing.ended()
                }
            }
        }
        val known = watched.keys.mapTo(HashSet()) { it.sessionToken }
        for (controller in controllers) {
            if (controller.sessionToken in known || controller.packageName == packageName) continue
            val tellypad = application as TellypadApp
            val playing = Playing(
                packageName = controller.packageName,
                saveBitmap = tellypad.art::cacheBitmap,
            ) { item, preserveWatchLater -> tellypad.home.sawPlaying(item, preserveWatchLater) }
            val callback = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    playing.metadata(metadata)
                    publishCurrentPlaying()
                }

                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    playing.state(state)
                    publishCurrentPlaying()
                }

                override fun onSessionDestroyed() {
                    playing.ended()
                    publishCurrentPlaying()
                }
            }
            controller.registerCallback(callback, worker)
            watched[controller] = Followed(playing, callback)
            playing.metadata(controller.metadata)
            playing.state(controller.playbackState)
            TellypadLog.event("playing: following %s", controller.packageName)
        }
        publishCurrentPlaying()
    }

    private fun publishCurrentPlaying() {
        val active = watched.entries
            .firstOrNull { (controller, followed) ->
                controller.playbackState?.state == PlaybackState.STATE_PLAYING && followed.playing.currentItem() != null
            }?.value?.playing
            ?: watched.values.firstOrNull { it.playing.currentItem() != null }?.playing
        currentSession = active
        currentPlaying = active?.currentItem()
    }

    companion object {
        @Volatile
        private var currentSession: Playing? = null

        /** Most recent active playback item seen by [PlaybackListener], or null when nothing is playing. */
        @Volatile
        internal var currentPlaying: WatchItem? = null

        /**
         * Returns the currently playing item and marks its active session so subsequent updates or
         * stopping that same session won't clear the newly saved Watch later entry.
         */
        internal fun takeCurrentPlayingForWatchLater(): WatchItem? {
            currentSession?.markSavedToWatchLater()
            return currentPlaying
        }

        fun isAllowed(context: Context): Boolean = context.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(context, PlaybackListener::class.java))
    }
}

/**
 * One app's playback. Android says when it starts, pauses, jumps or stops, not every second, so
 * the position in between is worked out from the last one and how fast it was playing.
 */
internal class Playing(
    private val packageName: String,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    private val now: () -> Long = System::currentTimeMillis,
    private val saveBitmap: (key: String, Bitmap) -> String? = { _, _ -> null },
    private val report: (WatchItem, Boolean) -> Unit,
) {
    constructor(
        packageName: String,
        elapsed: () -> Long = SystemClock::elapsedRealtime,
        now: () -> Long = System::currentTimeMillis,
        saveBitmap: (key: String, Bitmap) -> String? = { _, _ -> null },
        report: (WatchItem) -> Unit,
    ) : this(packageName, elapsed, now, saveBitmap, { item, _ -> report(item) })

    private var title: String? = null
    private var duration = 0L
    private var art: String? = null

    /** Whether the app itself said where [art] is, which beats a picture that came with the title. */
    private var hasAddress = false
    private var link: String? = null
    private var channel: String? = null

    /** The last picture that came with a title, rather than as an address, and the title it's for. */
    private var picture: Pair<Bitmap, String>? = null
    private var state: PlaybackState? = null

    /** True after the user saved this playing title to Watch later, until the title changes or ends. */
    @Volatile
    private var savedToWatchLater = false

    /** When it last moved, while it isn't playing: sitting paused isn't watching. */
    private var stoppedAt = 0L

    /** How far it had got when it last went back to the start, and when: maybe the next thing, not yet named. */
    private var beforeJump: Pair<WatchItem, Long>? = null

    fun markSavedToWatchLater() {
        savedToWatchLater = true
    }

    fun metadata(metadata: MediaMetadata?) {
        val newTitle = metadata?.run { getString(MediaMetadata.METADATA_KEY_TITLE) ?: getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) }?.trim()
        // Some players start before they say what they're playing; that's still how far it got.
        if (newTitle != title && title != null) {
            // Something else came on: keep how far the last one got.
            val started = beforeJump?.takeIf { (_, at) -> elapsed() - at < NAMING_MILLIS }
            if (started == null) {
                report()
                state = null
            } else {
                // It started before it was named, so the state is already the new one's.
                report(started.first, savedToWatchLater)
            }
            savedToWatchLater = false
            beforeJump = null
            art = null
            hasAddress = false
            link = null
            channel = null
        }
        title = newTitle
        duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0
        if (metadata != null) {
            val foundChannel = listOf(
                metadata.getString(MediaMetadata.METADATA_KEY_ARTIST),
                metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
                metadata.getString(MediaMetadata.METADATA_KEY_AUTHOR),
            ).firstNotNullOfOrNull { it?.trim()?.ifEmpty { null } }
            if (foundChannel != null) channel = foundChannel

            val artUris = listOf(
                metadata.getString(MediaMetadata.METADATA_KEY_ART_URI),
                metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI),
                metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI),
            )
            val mediaUri = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_URI)
            val mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
            val foundLink = tv.tellypad.core.Watching.mediaLink(packageName, artUris, mediaUri, mediaId)
            if (foundLink != null) link = foundLink

            val uriArt = tv.tellypad.core.Watching.mediaArt(
                packageName = packageName,
                artUris = artUris,
                mediaUri = mediaUri,
                mediaId = mediaId,
            )
            if (uriArt != null) {
                art = uriArt
                hasAddress = true
            } else if (!hasAddress && !newTitle.isNullOrBlank()) {
                val bitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                if (bitmap != null) picture(bitmap, newTitle)
            }
        }
        report()
    }

    /**
     * A player can name the next thing before it has its picture, and send the last one's until then.
     * So a later picture replaces an earlier one.
     */
    private fun picture(bitmap: Bitmap, title: String) {
        val last = picture
        if (last != null && last.first.sameAs(bitmap)) {
            if (last.second == title && art != null) return
            // Episodes of a show can share a picture, but every YouTube video has its own.
            if (last.second != title && YouTubeVideos.isYouTubePackage(packageName)) {
                TellypadLog.event("playing: left out a picture, as it's the last video's")
                return
            }
        }
        picture = bitmap to title
        art = saveBitmap("$packageName/$title", bitmap)
    }

    fun state(new: PlaybackState?) {
        if (new == null || new.state in Over) {
            // A stopped player often reports position zero; the last real one is what counts.
            report()
            state = null
            savedToWatchLater = false
        } else {
            val last = state
            val before = item()
            if (before != null && new.position in 0 until START_MILLIS && before.positionMillis > START_MILLIS) beforeJump = before to elapsed()
            val stillStopped = last != null && last.state != PlaybackState.STATE_PLAYING && last.position == new.position
            if (!stillStopped) stoppedAt = now() - sinceUpdate(new)
            state = new
            report()
        }
    }

    fun ended() = state(null)

    internal fun currentItem(): WatchItem? = item()

    private fun report() {
        item()?.let { report(it, savedToWatchLater) }
    }

    /** What's on now and how far it's got, if the player has said enough. */
    private fun item(): WatchItem? {
        val title = title ?: return null
        val state = state ?: return null
        if (state.position < 0) return null
        val isPlaying = state.state == PlaybackState.STATE_PLAYING
        val moved = if (isPlaying) (sinceUpdate(state) * state.playbackSpeed).toLong() else 0
        val position = (state.position + moved).let { if (duration > 0) it.coerceIn(0, duration) else it }
        return WatchItem(packageName, title, position, duration, if (isPlaying) now() else stoppedAt, art = art, link = link, channel = channel)
    }

    /** Some players leave out when they reported it, which reads as zero. */
    private fun sinceUpdate(state: PlaybackState): Long =
        if (state.lastPositionUpdateTime > 0) (elapsed() - state.lastPositionUpdateTime).coerceAtLeast(0) else 0

    private companion object {
        val Over = setOf(PlaybackState.STATE_NONE, PlaybackState.STATE_STOPPED, PlaybackState.STATE_ERROR)

        /** How long after starting something a player may take to name it. */
        const val NAMING_MILLIS = 5_000L

        /** Positions before this are the start: smaller steps back are only the player being imprecise. */
        const val START_MILLIS = 10_000L
    }
}
