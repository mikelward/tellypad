package tv.tellypad

import android.app.Application
import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.data.ArtLoader
import java.io.ByteArrayOutputStream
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
    fun `no picture when it can't be reached, or isn't somewhere pictures come from`() = runTest {
        offline = true
        assertNull(loader().load("https://example.com/b.png"))
        assertNull(loader().load("file:///data/data/tv.tellypad/files/state.json"))
        assertNull(loader().load("http://example.com/c.png"))
        assertNull(loader().load("content://nobody/1"))
    }
}
