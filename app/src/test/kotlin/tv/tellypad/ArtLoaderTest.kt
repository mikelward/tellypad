package tv.tellypad

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Color
import android.media.tv.TvContract
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.core.TellypadLog
import tv.tellypad.data.ArtLoader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArtLoaderTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private var downloads = 0
    private var offline = false

    private fun loader() = object : ArtLoader(context) {
        override fun download(address: String): ByteArray {
            if (offline) throw IOException("offline")
            downloads++
            return ByteArrayOutputStream().also { createBitmap(1400, 800).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }
    }

    @Test
    fun `a picture is fetched once, shrunk, and kept for next time`() = runTest {
        val address = "https://example.com/a.png"
        val picture = loader().load(address)!!
        assertEquals(350, picture.width)
        offline = true
        assertNotNull(loader().load(address))
        assertEquals(1, downloads)
    }

    @Test
    fun `a large picture is sharper, and TMDB's comes from its larger copy`() = runTest {
        val asked = mutableListOf<String>()
        val loader = object : ArtLoader(context) {
            override fun download(address: String): ByteArray {
                asked += address
                return ByteArrayOutputStream().also { createBitmap(780, 440).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            }
        }
        val address = "https://image.tmdb.org/t/p/w300/a.jpg"
        assertEquals(390, loader.load(address)!!.width)
        val large = loader.loadLarge(address)!!
        assertEquals(780, large.width)
        assertSame(large, loader.cachedLarge(address))
        assertEquals(390, loader.cached(address)!!.width)
        loader.loadLarge("https://example.com/b.png")
        assertEquals(listOf(address, "https://image.tmdb.org/t/p/w780/a.jpg", "https://example.com/b.png"), asked)
    }

    @Test
    fun `a badge loses its empty margins, and one the server doesn't have is asked for once`() = runTest {
        val asked = mutableListOf<String>()
        val loader = object : ArtLoader(context) {
            override fun download(address: String): ByteArray {
                asked += address
                if ("dark" in address) throw FileNotFoundException("HTTP 404")
                val badge = createBitmap(200, 200)
                for (x in 20 until 180) for (y in 60 until 140) badge.setPixel(x, y, Color.RED)
                return ByteArrayOutputStream().also { badge.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            }
        }
        val dark = "https://example.com/dark.png"
        val usual = "https://example.com/usual.png"
        val badge = loader.loadBadge(listOf(dark, usual))!!
        assertEquals(160 to 80, badge.width to badge.height)
        assertSame(badge, loader.cachedBadge(listOf(dark, usual)))
        assertNull(loader.loadBadge(listOf(dark)))
        assertEquals(listOf(dark, usual), asked)
    }

    @Test
    fun `a channel's logo comes from the TV, and one it doesn't have is asked for once until looked for again`() = runTest {
        val asked = mutableListOf<Long>()
        val info = ProviderInfo().apply { authority = TvContract.AUTHORITY }
        Logos.asked = asked
        Robolectric.buildContentProvider(Logos::class.java).create(info)
        val loader = loader()
        val logo = loader.loadLogo(1)!!
        assertEquals(100, logo.width)
        assertSame(logo, loader.cachedLogo(1))
        assertNull(loader.loadLogo(2))
        assertNull(loader.loadLogo(2))
        assertEquals(listOf(1L, 2L), asked)
        assertNull(loader.loadLogo(3))
        assertTrue("A real failure is logged, whatever was missing before", logged("couldn't read channel 3's logo"))
        asked -= 3L
        loader.lookForLogosAgain()
        assertNull(loader.loadLogo(2))
        assertEquals(listOf(1L, 2L, 2L), asked)
        // Regular content:// thumbnails loaded via load() cache to disk across restarts.
        val contentUri = TvContract.buildChannelLogoUri(1).toString()
        assertNotNull(loader().load(contentUri))
        assertEquals(listOf(1L, 2L, 2L, 1L), asked)
        assertNotNull(loader().load(contentUri))
        assertEquals(listOf(1L, 2L, 2L, 1L), asked)
        assertEquals(0, downloads)
    }

    private fun logged(what: String) = TellypadLog.snapshot().any { what in it.toString() }

    /** Only channel 1 has a logo, and channel 3 can't be read. */
    class Logos : ContentProvider() {
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val id = uri.pathSegments[1].toLong()
            assertEquals(TvContract.buildChannelLogoUri(id), uri)
            asked += id
            check(id != 3L) { "Broken" }
            if (id != 1L) throw FileNotFoundException("No logo")
            val file = File.createTempFile("logo", null)
            file.outputStream().use { createBitmap(400, 200).compress(Bitmap.CompressFormat.PNG, 100, it) }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun onCreate() = true
        override fun query(uri: Uri, a: Array<String>?, b: String?, c: Array<String>?, d: String?): Cursor? = null
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, a: String?, b: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, a: String?, b: Array<String>?) = 0

        companion object {
            var asked = mutableListOf<Long>()
        }
    }

    @Test
    fun `no picture when it can't be reached, or isn't somewhere pictures come from`() = runTest {
        offline = true
        assertNull(loader().load("https://example.com/b.png"))
        assertNull(loader().load("file:///data/data/tv.tellypad/files/state.json"))
        assertNull(loader().load("http://example.com/c.png"))
        assertNull(loader().load("content://nobody/1"))
        assertNull(loader().load("tellypad-art://../state.json"))
        assertNull(loader().load("tellypad-art://not-a-sha256"))
    }

    @Test
    fun `cacheBitmap stores a session thumbnail on disk so a fresh loader reloads it offline`() = runTest {
        val bitmap = createBitmap(1280, 720)
        bitmap.eraseColor(Color.BLUE)
        val first = loader()
        val address = first.cacheBitmap("com.google.android.youtube.tv/Test Video", bitmap)!!
        assertTrue(address.startsWith("tellypad-art://"))
        assertNotNull(first.cached(address))

        offline = true
        val reloaded = loader().load(address)
        assertNotNull(reloaded)
        assertEquals(0, downloads)
    }

    @Test
    fun `another picture for the same thing gets an address of its own`() {
        val loader = loader()
        fun save(color: Int) = loader.cacheBitmap("app/Video", createBitmap(320, 180).apply { eraseColor(color) })
        val red = save(Color.RED)
        assertNotEquals(red, save(Color.BLUE))
        assertEquals(red, save(Color.RED))
    }

    @Test
    fun `session thumbnails survive download cache eviction and hasArt detects missing files`() = runTest {
        val smallCacheLoader = object : ArtLoader(context, maxFiles = 4) {
            override fun download(address: String): ByteArray =
                ByteArrayOutputStream().also { createBitmap(400, 200).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }
        val bitmap = createBitmap(640, 360).apply { eraseColor(Color.GREEN) }
        val sessionUri = smallCacheLoader.cacheBitmap("com.google.android.youtube.tv/Survives", bitmap)!!
        assertTrue(smallCacheLoader.hasArt(sessionUri))

        // Fill and evict the download cache several times over.
        for (i in 1..12) {
            assertNotNull(smallCacheLoader.load("https://example.com/poster-$i.png"))
        }

        offline = true
        val fresh = loader()
        assertTrue(fresh.hasArt(sessionUri))
        assertNotNull(fresh.load(sessionUri))

        // A tellypad-art:// address whose backing file was removed reports hasArt = false.
        val missingUri = "tellypad-art://${"0".repeat(64)}"
        assertTrue(!fresh.hasArt(missingUri))
        assertTrue(fresh.hasArt("https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg"))
    }

    @Test
    fun `legacy session thumbnail in cacheDir is still loaded and migrated to persistent storage`() = runTest {
        val bytes = ByteArrayOutputStream().also { createBitmap(320, 180).compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        val hash = "a".repeat(64)
        val legacyDir = File(context.cacheDir, "art").apply { mkdirs() }
        File(legacyDir, hash).writeBytes(bytes)
        val address = "tellypad-art://$hash"

        offline = true
        val fresh = loader()
        assertTrue(fresh.hasArt(address))
        assertNotNull(fresh.load(address))
        // Deleting the legacy copy should not lose the migrated thumbnail.
        assertTrue(File(legacyDir, hash).delete())
        assertTrue(loader().hasArt(address))
        assertNotNull(loader().load(address))
    }

    @Test
    fun `concurrent downloads past the cache limit do not fail with TimSort errors`() = runTest {
        val png = ByteArrayOutputStream().also { createBitmap(400, 200).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val loader = object : ArtLoader(context, Dispatchers.IO, maxFiles = 8) {
            override fun download(address: String): ByteArray = png
        }
        val results = coroutineScope {
            (1..32).map { i ->
                async(Dispatchers.IO) {
                    loader.load("https://example.com/concurrent-$i.png")
                }
            }.map { it.await() }
        }
        assertTrue(results.all { it != null })
    }
}
