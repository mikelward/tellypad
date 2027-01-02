package tv.tellypad

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import tv.tellypad.core.ListedGuide
import tv.tellypad.core.UkGuide
import tv.tellypad.data.AddedGuide
import tv.tellypad.data.ListingsSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
class ListingsSourceTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private var answer: () -> InputStream = { throw IOException("Can't be reached") }
    private val source = object : ListingsSource(context, UkGuide, "uk-listings") {
        override fun open(address: String) = answer()
    }

    private fun listings(): String {
        val now = System.currentTimeMillis()
        val time = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.ROOT)
        return """<tv><programme channel="5.uk" start="${time.format(now)}" stop="${time.format(now + 3_600_000)}"><title>Coast Road</title></programme></tv>"""
    }

    @Test
    fun `keeps what it read, for that address only, when the next try fails`() = runBlocking {
        assertNull(source.saved("https://example.com/a"))
        answer = { listings().byteInputStream() }
        val read = source.read("https://example.com/a")
        assertEquals("Coast Road", read.programs.getValue("5.uk").single().title)
        answer = { "<html>".byteInputStream() }
        assertThrows(IOException::class.java) { runBlocking { source.read("https://example.com/a") } }
        assertEquals(read, source.saved("https://example.com/a"))
        assertNull(source.saved("https://example.com/b"))
    }

    @Test
    fun `what's on is told without opening the saved listings again, until there are new ones`() = runBlocking {
        val address = "https://example.com/a"
        val now = System.currentTimeMillis()
        var opened = 0
        val counted = object : ListingsSource(context, UkGuide, "uk-listings") {
            override fun open(address: String) = answer()
            override suspend fun saved(address: String) = super.saved(address).also { opened++ }
        }
        val guide = AddedGuide(UkGuide, counted, flowOf(address), this)
        suspend fun on(at: Long) = guide.live(at).mapNotNull { it.nowPlaying }

        assertEquals(emptyList<String>(), on(now))
        answer = { listings().byteInputStream() }
        counted.read(address)
        assertEquals(listOf("Coast Road"), on(now))
        opened = 0
        assertEquals(listOf("Coast Road"), on(now + 60_000))
        assertEquals(emptyList<String>(), on(now + 2 * 3_600_000))
        assertEquals(0, opened)
        on(now + 7 * 3_600_000)
        assertEquals(1, opened)
    }

    @Test
    fun `each guide has its own copy, and those from before More channels are still found`() {
        val names = ListedGuide.all.associate { it.id to ListingsSource.nameFor(it) }
        assertEquals("uk-listings", names["uk"])
        assertEquals("australian-listings", names["au"])
        assertEquals(names.size, names.values.toSet().size)
    }

    @Test
    fun `reads a zipped file, and gives up on one cut short`() = runBlocking {
        val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(listings().toByteArray()) } }.toByteArray()
        answer = { zipped.inputStream() }
        assertEquals("Coast Road", source.read("https://example.com/a.gz").programs.getValue("5.uk").single().title)
        for (size in listOf(0, 1, 2, zipped.size / 2)) {
            answer = { zipped.copyOf(size).inputStream() }
            assertThrows(IOException::class.java) { runBlocking { source.read("https://example.com/a.gz") } }
        }
    }

    @Test
    fun `a damaged copy is as good as none`() = runBlocking {
        File(context.cacheDir, "uk-listings.json").writeText("{")
        assertNull(source.saved("https://example.com/a"))
    }

    @Test
    fun `an answer that never ends is given up on`() {
        val start = "<tv>".toByteArray()
        val more = "<programme/>".toByteArray()
        answer = {
            object : InputStream() {
                private var at = 0
                override fun read(): Int {
                    val next = if (at < start.size) start[at] else more[(at - start.size) % more.size]
                    at++
                    return next.toInt()
                }
            }
        }
        assertThrows(IOException::class.java) { runBlocking { source.read("https://example.com/a") } }
    }
}
