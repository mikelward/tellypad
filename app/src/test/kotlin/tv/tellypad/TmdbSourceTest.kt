package tv.tellypad

import android.net.Uri
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import tv.tellypad.apps.homeCountry
import tv.tellypad.apps.watchable
import tv.tellypad.core.TvApp
import tv.tellypad.core.Watchable
import tv.tellypad.data.TmdbSource
import tv.tellypad.data.readUpTo
import java.io.IOException
import java.io.InputStream
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class TmdbSourceTest {
    private val asked = mutableListOf<Uri>()
    private val authorizations = mutableListOf<String?>()
    private var answer = """{"results": [{"id": 1, "media_type": "movie", "title": "Bears"}]}"""

    private fun source(key: String) = object : TmdbSource(key) {
        override fun fetch(address: String, authorization: String?): String {
            asked += Uri.parse(address)
            authorizations += authorization
            return answer
        }
    }

    @Test
    fun `asks for what was typed, with either kind of key`() = runTest {
        assertEquals(listOf("Bears"), source("short").search("bears & co?").map { it.name })
        assertEquals("/3/search/multi", asked.last().path)
        assertEquals("bears & co?", asked.last().getQueryParameter("query"))
        assertEquals("short", asked.last().getQueryParameter("api_key"))
        assertNull(authorizations.last())

        val token = "a".repeat(200)
        source(token).search("bears")
        assertNull(asked.last().getQueryParameter("api_key"))
        assertEquals("Bearer $token", authorizations.last())
    }

    @Test
    fun `looks up where a title is once`() = runTest {
        answer = """{"watch/providers": {"results": {"GB": {"flatrate": [{"provider_name": "Netflix"}]}}}}"""
        val source = source("k")
        assertEquals(listOf("Netflix"), source.details("tv/9").offers.map { it.provider })
        source.details("tv/9")
        assertEquals("/3/tv/9", asked.single().path)
        assertEquals("watch/providers,content_ratings", asked.single().getQueryParameter("append_to_response"))
    }

    @Test
    fun `an unreadable answer fails without quoting it`() {
        answer = "<html>secret"
        val failure = assertThrows(IOException::class.java) { runTest { source("k").search("bears") } }
        assertFalse(failure.stackTraceToString().contains("secret"))
    }

    @Test
    fun `an answer that never ends is given up on`() {
        val endless = object : InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, off: Int, len: Int) = len
        }
        assertThrows(IOException::class.java) { endless.readUpTo(100_000) }
        assertEquals(3, byteArrayOf(1, 2, 3).inputStream().readUpTo(3).size)
    }

    @Test
    fun `services are the installed ones the user kept`() {
        val apps = listOf(TvApp("com.netflix.ninja", "Netflix"), TvApp("com.disney.disneyplus", "Disney+"), TvApp("com.plexapp.android", "Plex"))
        assertEquals(
            Watchable("GB", mapOf("netflix" to "com.netflix.ninja"), mapOf("com.netflix.ninja" to "Netflix")),
            watchable(apps, setOf("disney"), "GB"),
        )
    }

    @Test
    fun `the TV's country is where its clock is, or else its language's`() {
        assertEquals("GB", homeCountry("Europe/London", Locale.US))
        assertEquals("AU", homeCountry("Etc/UTC", Locale.forLanguageTag("en-AU")))
        assertEquals("US", homeCountry("nonsense", Locale.ENGLISH))
    }
}
