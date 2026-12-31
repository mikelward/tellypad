package tv.tellypad

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import tv.tellypad.apps.Playing
import tv.tellypad.core.WatchItem

@RunWith(RobolectricTestRunner::class)
class PlayingTest {
    private var clock = 1L
    private val reported = mutableListOf<WatchItem>()
    private val playing = Playing("app", { clock }, { clock }) { reported += it }

    private fun media(title: String?, duration: Long = 6_000_000) = MediaMetadata.Builder()
        .putString(MediaMetadata.METADATA_KEY_TITLE, title)
        .putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
        .build()

    private fun state(state: Int, position: Long) =
        PlaybackState.Builder().setState(state, position, 1f, clock).build()

    @Test
    fun `stopping keeps how far it got, not the zero the player reports`() {
        playing.metadata(media("A Film"))
        playing.state(state(PlaybackState.STATE_PLAYING, 1000))
        clock = 600_001
        playing.state(state(PlaybackState.STATE_STOPPED, 0))
        assertEquals(WatchItem("app", "A Film", 601_000, 6_000_000, 600_001), reported.last())
        val count = reported.size
        playing.ended()
        assertEquals(count, reported.size)
    }

    @Test
    fun `a player that goes without stopping still counts how far it got`() {
        playing.metadata(media("A Film"))
        playing.state(state(PlaybackState.STATE_PLAYING, 0))
        clock = 300_001
        playing.ended()
        assertEquals(300_000L, reported.last().positionMillis)
    }

    @Test
    fun `a paused film doesn't move on`() {
        playing.metadata(media("A Film"))
        playing.state(state(PlaybackState.STATE_PAUSED, 1000))
        clock = 600_000
        playing.ended()
        assertEquals(1000L, reported.last().positionMillis)
    }

    @Test
    fun `sitting paused isn't watching, however often the player says so`() {
        playing.metadata(media("A Film"))
        playing.state(state(PlaybackState.STATE_PLAYING, 0))
        clock = 60_001
        playing.state(state(PlaybackState.STATE_PAUSED, 60_000))
        clock = 600_001
        playing.state(state(PlaybackState.STATE_PAUSED, 60_000))
        playing.ended()
        assertEquals(60_001L, reported.last().at)
    }

    @Test
    fun `something found already paused counts from when it was paused`() {
        val paused = state(PlaybackState.STATE_PAUSED, 1000)
        clock = 600_001
        playing.metadata(media("A Film"))
        playing.state(paused)
        assertEquals(1L, reported.last().at)
    }

    @Test
    fun `a player that doesn't say when it was asked counts only what it says`() {
        clock = 5_000_000
        playing.metadata(media("A Film"))
        playing.state(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 1000, 1f, 0).build())
        assertEquals(1000L, reported.last().positionMillis)
    }

    @Test
    fun `playback that starts before its title arrives still counts`() {
        playing.state(state(PlaybackState.STATE_PLAYING, 1000))
        playing.metadata(media("A Film"))
        assertEquals("A Film" to 1000L, reported.last().run { title to positionMillis })
    }

    @Test
    fun `the next episode starts afresh`() {
        playing.metadata(media("One"))
        playing.state(state(PlaybackState.STATE_PLAYING, 0))
        clock = 60_001
        playing.metadata(media("Two"))
        assertEquals("One" to 60_000L, reported.last().run { title to positionMillis })
        playing.state(state(PlaybackState.STATE_PLAYING, 5))
        assertEquals("Two" to 5L, reported.last().run { title to positionMillis })
    }

    @Test
    fun `the next episode counts when it starts before its title arrives`() {
        playing.metadata(media("One"))
        playing.state(state(PlaybackState.STATE_PLAYING, 0))
        clock = 60_001
        playing.state(state(PlaybackState.STATE_PLAYING, 0))
        clock = 60_101
        reported.clear()
        playing.metadata(media("Two"))
        assertEquals(listOf("One" to 60_000L, "Two" to 100L), reported.map { it.title to it.positionMillis })
        clock = 90_001
        playing.ended()
        assertEquals("Two" to 30_000L, reported.last().run { title to positionMillis })
    }

    @Test
    fun `pausing just before the next episode isn't taken for its start`() {
        playing.metadata(media("One"))
        playing.state(state(PlaybackState.STATE_PLAYING, 0))
        clock = 60_001
        playing.state(state(PlaybackState.STATE_PAUSED, 59_900))
        playing.metadata(media("Two"))
        assertEquals("One" to 59_900L, reported.last().run { title to positionMillis })
    }

    @Test
    fun `skipping back isn't taken for the next episode`() {
        playing.metadata(media("One"))
        playing.state(state(PlaybackState.STATE_PLAYING, 50_000))
        clock = 10_001
        playing.state(state(PlaybackState.STATE_PLAYING, 0))
        clock = 60_001
        playing.metadata(media("Two"))
        assertEquals("One" to 50_000L, reported.last().run { title to positionMillis })
    }

    @Test
    fun `nothing without a title is reported`() {
        playing.metadata(media(null))
        playing.state(state(PlaybackState.STATE_PLAYING, 5))
        playing.metadata(null)
        assertEquals(emptyList<WatchItem>(), reported)
    }

    @Test
    fun `captures artwork URI, YouTube video ID thumbnail, and bitmap fallback from MediaMetadata`() {
        val savedBitmaps = mutableListOf<String>()
        val ytReported = mutableListOf<WatchItem>()
        val yt = Playing(
            packageName = "com.google.android.youtube.tv",
            elapsed = { clock },
            now = { clock },
            saveBitmap = { key, _ ->
                savedBitmaps += key
                "tellypad-art://cached"
            },
        ) { ytReported += it }

        // 1. Explicit art URI and channel name are captured directly without touching saveBitmap.
        yt.metadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Video With Uri")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Blender Studio")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 900_000)
                .putString(MediaMetadata.METADATA_KEY_ART_URI, "http://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg")
                .build(),
        )
        yt.state(state(PlaybackState.STATE_PLAYING, 120_000))
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", ytReported.last().art)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", ytReported.last().link)
        assertEquals("Blender Studio", ytReported.last().channel)
        assertEquals(emptyList<String>(), savedBitmaps)

        // 2. Switching to a video with only a media ID derives the 16:9 mqdefault thumbnail and watch link, and clears prior channel.
        yt.metadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Video With Id")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 900_000)
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, "abcdefghijk")
                .build(),
        )
        yt.state(state(PlaybackState.STATE_PLAYING, 120_000))
        assertEquals("https://i.ytimg.com/vi/abcdefghijk/mqdefault.jpg", ytReported.last().art)
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk", ytReported.last().link)
        assertEquals(null, ytReported.last().channel)

        // 3. Switching to a video with only an in-memory Bitmap caches it once via saveBitmap.
        val bmp = android.graphics.Bitmap.createBitmap(320, 180, android.graphics.Bitmap.Config.ARGB_8888)
        yt.metadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Video With Bitmap")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 900_000)
                .putBitmap(MediaMetadata.METADATA_KEY_ART, bmp)
                .build(),
        )
        yt.state(state(PlaybackState.STATE_PLAYING, 120_000))
        assertEquals("tellypad-art://cached", ytReported.last().art)
        assertEquals(listOf("com.google.android.youtube.tv/Video With Bitmap"), savedBitmaps)
    }

    private val saved = mutableListOf<String>()

    /** Remembers each picture by its color. */
    private fun withPictures(packageName: String) = Playing(packageName, { clock }, { clock }, { key, bitmap ->
        "$key ${Integer.toHexString(bitmap.getPixel(0, 0))}".also { saved += it }
    }) { reported += it }

    private fun media(title: String, color: Int?) = MediaMetadata.Builder()
        .putString(MediaMetadata.METADATA_KEY_TITLE, title)
        .putLong(MediaMetadata.METADATA_KEY_DURATION, 900_000)
        .apply {
            if (color != null) {
                val picture = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                putBitmap(MediaMetadata.METADATA_KEY_ART, picture)
            }
        }
        .build()

    @Test
    fun `the next video doesn't get the last one's picture while its own is on the way`() {
        val youTube = withPictures("com.google.android.youtube.tv")
        youTube.metadata(media("One", Color.RED))
        youTube.state(state(PlaybackState.STATE_PLAYING, 0))
        youTube.metadata(media("Two", Color.RED))
        youTube.state(state(PlaybackState.STATE_PLAYING, 0))
        assertEquals("Two" to null, reported.last().run { title to art })
        youTube.metadata(media("Two", Color.BLUE))
        assertEquals("Two" to "com.google.android.youtube.tv/Two ff0000ff", reported.last().run { title to art })
        // Back to the first, whose picture is its own again.
        youTube.metadata(media("One", Color.BLUE))
        youTube.metadata(media("One", Color.RED))
        youTube.state(state(PlaybackState.STATE_PLAYING, 0))
        assertEquals("One" to "com.google.android.youtube.tv/One ffff0000", reported.last().run { title to art })
    }

    @Test
    fun `episodes can share a picture, and a later one replaces it`() {
        val app = withPictures("app")
        app.metadata(media("One", Color.RED))
        app.metadata(media("Two", Color.RED))
        app.state(state(PlaybackState.STATE_PLAYING, 0))
        assertEquals("app/Two ffff0000", reported.last().art)
        app.metadata(media("Two", Color.BLUE))
        assertEquals("app/Two ff0000ff", reported.last().art)
        // The same one again, or none, changes nothing.
        app.metadata(media("Two", Color.BLUE))
        app.metadata(media("Two", null))
        assertEquals("app/Two ff0000ff", reported.last().art)
        assertEquals(3, saved.size)
    }

    @Test
    fun `the address an app gave isn't replaced by a picture`() {
        val app = withPictures("app")
        app.metadata(MediaMetadata.Builder(media("One", null)).putString(MediaMetadata.METADATA_KEY_ART_URI, "https://example.com/one.jpg").build())
        app.metadata(media("One", Color.RED))
        app.state(state(PlaybackState.STATE_PLAYING, 0))
        assertEquals("https://example.com/one.jpg", reported.last().art)
        assertEquals(emptyList<String>(), saved)
    }
}
