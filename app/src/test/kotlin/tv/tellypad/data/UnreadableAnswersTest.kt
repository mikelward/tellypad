package tv.tellypad.data

import androidx.test.core.app.ApplicationProvider
import androidx.datastore.dataStoreFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import tv.tellypad.core.OmdbResult
import tv.tellypad.core.TellypadLog
import java.io.IOException
import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicReference

/** What can't be read is logged without quoting it: it can hold a key, or what someone looked up. */
@RunWith(RobolectricTestRunner::class)
class UnreadableAnswersTest {
    private val broken = """{"tmdbKey":"quoted-secret",,}"""

    @Test
    fun `damaged settings start afresh`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        context.dataStoreFile("state.json").apply { parentFile!!.mkdirs() }.writeText(broken)
        assertEquals(SavedState(), createSavedState(context, backgroundScope).data.first())
        assertLogged("state: saved state was unreadable")
    }

    @Test
    fun `an OMDb answer`() = runTest {
        val source = object : OmdbSource("key") {
            override fun fetch(address: String) = broken
        }
        assertEquals(OmdbResult.NotFound, source.ratings("tt0000001"))
        assertLogged("omdb: unreadable response")
    }

    @Test
    fun `a YouTube answer`() = runTest {
        val source = object : HttpYouTubeSource("key") {
            override fun fetch(address: String) = broken
        }
        try {
            source.search("anything")
            fail("Expected an unreadable answer to fail")
        } catch (e: IOException) {
            TellypadLog.failure(e, "youtube: search failed")
        }
        assertLogged("youtube: search failed")
    }

    @Test
    fun `a Wikidata answer`() = runTest {
        val source = object : WikidataSource(StandardTestDispatcher(testScheduler)) {
            override fun fetch(address: String, active: AtomicReference<HttpURLConnection?>) = broken
        }
        assertNull(source.deepLink("Q1", "com.netflix.ninja", isMovie = true))
        assertLogged("links: Wikidata answer wasn't readable")
    }

    private fun assertLogged(line: String) {
        val log = TellypadLog.snapshot().joinToString("\n")
        assertTrue(log, line in log)
        assertFalse(log, "quoted-secret" in log)
    }
}
