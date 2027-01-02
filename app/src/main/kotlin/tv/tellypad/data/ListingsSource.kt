package tv.tellypad.data

import android.content.Context
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import tv.tellypad.core.AustralianGuide
import tv.tellypad.core.ListedGuide
import tv.tellypad.core.Listings
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.UkGuide
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.PushbackInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/** Reads [guide]'s listings from the address the user chose, and keeps the last ones read in the app's cache folder, as [name]. */
open class ListingsSource(private val context: Context, private val guide: ListedGuide, private val name: String, private val dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private val file get() = File(context.cacheDir, "$name.json")

    /** Changes when what's kept does. */
    suspend fun savedVersion(): Any = withContext(dispatcher) { file.lastModified() to file.length() }

    /** What was last read from [address], or null if that was somewhere else or nothing's kept. */
    open suspend fun saved(address: String): Listings? = withContext(dispatcher) {
        if (!file.exists()) return@withContext null
        try {
            Json.decodeFromString(Listings.serializer(), file.readText()).takeIf { it.address == address }
        } catch (e: IOException) {
            TellypadLog.failure(e, "listings: couldn't open the saved ones")
            null
        } catch (e: SerializationException) {
            // They're read again from the address instead.
            TellypadLog.failure(e, "listings: couldn't read the saved ones")
            null
        }
    }

    /** @throws IOException if they can't be reached or don't have [guide]'s channels. */
    suspend fun read(address: String): Listings = runInterruptible(dispatcher) {
        val listings = unzipped(open(address)).use { guide.read(Limited(it, MAX_BYTES), address, System.currentTimeMillis()) }
        TellypadLog.event("listings: read %s channels", safe(listings.programs.size))
        save(listings)
        listings
    }

    /** Separate so tests can answer without the network. */
    protected open fun open(address: String): InputStream {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MILLIS
        connection.readTimeout = TIMEOUT_MILLIS
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            return object : FilterInputStream(connection.inputStream) {
                override fun close() = try {
                    super.close()
                } finally {
                    connection.disconnect()
                }
            }
        } catch (e: IOException) {
            TellypadLog.failure(e, "listings: couldn't get the file")
            connection.disconnect()
            throw e
        }
    }

    /** [input] unzipped, if it's a .gz file, which it says itself by how it starts. */
    private fun unzipped(input: InputStream): InputStream {
        try {
            val start = PushbackInputStream(input, 2)
            val first = start.read()
            val second = if (first < 0) -1 else start.read()
            if (second >= 0) start.unread(second)
            if (first >= 0) start.unread(first)
            return if (first == 0x1f && second == 0x8b) GZIPInputStream(start) else start
        } catch (e: IOException) {
            TellypadLog.failure(e, "listings: couldn't read how the file starts")
            input.close()
            throw e
        }
    }

    private fun save(listings: Listings) {
        try {
            val partial = File.createTempFile(name, null, context.cacheDir)
            try {
                partial.writeText(Json.encodeToString(Listings.serializer(), listings))
                if (!partial.renameTo(file)) TellypadLog.warning("listings: couldn't replace the saved ones")
            } finally {
                partial.delete()
            }
        } catch (e: IOException) {
            // They still show, and are read again next time.
            TellypadLog.failure(e, "listings: couldn't save them")
        }
    }

    /** Fails past [limit] bytes, so a bad answer doesn't go on for ever. */
    private class Limited(input: InputStream, private var limit: Long) : FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it >= 0) count(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count(it) }
        private fun count(bytes: Int) {
            // A socket doesn't notice an interruption by itself.
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            limit -= bytes
            if (limit < 0) throw IOException("Too big")
        }
    }

    companion object {
        /** What [guide]'s saved listings are kept under. The first two are as they were before there were more. */
        fun nameFor(guide: ListedGuide): String = when (guide) {
            UkGuide -> "uk-listings"
            AustralianGuide -> "australian-listings"
            else -> "listings-${guide.id}"
        }

        private const val TIMEOUT_MILLIS = 15_000

        /** Nearly three times the size of a week of UK listings. */
        private const val MAX_BYTES = 60L * 1024 * 1024
    }
}
