package tv.tellypad.data

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.tv.TvContract
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.Tmdb
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Loads the pictures of shows and films, keeping them in memory and in the app's cache folder. */
open class ArtLoader(
    private val context: Context,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxFiles: Int = MAX_FILES,
    private val maxSessionFiles: Int = MAX_SESSION_FILES,
) {
    private val loaded = object : LruCache<String, ImageBitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4 / 1024
    }
    private val folder get() = File(context.cacheDir, "art")
    private val sessionFolder get() = File(context.filesDir, "session-art")
    private val diskLock = Any()

    fun cached(address: String): ImageBitmap? = loaded.get(address)

    /**
     * False when [address] is a `tellypad-art://` session thumbnail whose backing file is no
     * longer present, so callers can recover artwork from another source.
     */
    open fun hasArt(address: String): Boolean {
        val uri = Uri.parse(address)
        if (uri.scheme != CACHED_SCHEME) return true
        if (loaded.get(address) != null) return true
        val host = uri.host.orEmpty()
        if (!CACHED_NAME.matches(host)) return false
        return File(sessionFolder, host).exists() || File(folder, host).exists()
    }

    /** Null if there's no picture there, or it can't be reached. */
    open suspend fun load(address: String): ImageBitmap? = load(address, address, WIDTH)

    /** [load], but sharp enough for a third of the screen. */
    open suspend fun loadLarge(address: String): ImageBitmap? = load(Tmdb.largePicture(address), "large:$address", LARGE_WIDTH)

    fun cachedLarge(address: String): ImageBitmap? = loaded.get("large:$address")

    private suspend fun load(address: String, key: String, width: Int): ImageBitmap? = loaded.get(key) ?: withContext(dispatcher) {
        try {
            decode(read(address), width)?.asImageBitmap()?.also { loaded.put(key, it) }
        } catch (e: IOException) {
            TellypadLog.failure(e, "art: couldn't load a picture")
            null
        } catch (e: RuntimeException) {
            // Another app's address can be malformed, or not ours to read.
            TellypadLog.failure(e, "art: couldn't read a picture")
            null
        }
    }

    private val noBadge = ConcurrentHashMap.newKeySet<String>()

    fun cachedBadge(addresses: List<String>): ImageBitmap? = addresses.firstNotNullOfOrNull { loaded.get(badgeKey(it)) }

    /**
     * The first of [addresses] there's a picture at, without its empty margins. One the server says
     * it doesn't have isn't asked for again while Tellypad is running.
     */
    open suspend fun loadBadge(addresses: List<String>): ImageBitmap? = cachedBadge(addresses) ?: withContext(dispatcher) {
        addresses.firstNotNullOfOrNull { address ->
            if (address in noBadge) return@firstNotNullOfOrNull null
            try {
                decode(read(address), BADGE_WIDTH)?.withoutMargins()?.asImageBitmap()?.also { loaded.put(badgeKey(address), it) }
            } catch (e: FileNotFoundException) {
                TellypadLog.failure(e, "art: no such badge")
                noBadge += address
                null
            } catch (e: IOException) {
                TellypadLog.failure(e, "art: couldn't load a badge")
                null
            } catch (e: RuntimeException) {
                TellypadLog.failure(e, "art: couldn't read a badge")
                null
            }
        }
    }

    private fun badgeKey(address: String) = "badge:$address"

    /** Null if there's nothing in it at all. */
    private fun Bitmap.withoutMargins(): Bitmap? {
        val pixels = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) for (x in 0 until width) {
            if (pixels[y * width + x] ushr 24 <= FAINT) continue
            left = minOf(left, x)
            right = maxOf(right, x)
            top = minOf(top, y)
            bottom = maxOf(bottom, y)
        }
        return if (right < 0) null else Bitmap.createBitmap(this, left, top, right - left + 1, bottom - top + 1)
    }

    @Volatile private var noLogo = ConcurrentHashMap.newKeySet<Long>()

    fun cachedLogo(channelId: Long): ImageBitmap? = loaded.get(logoAddress(channelId))

    /** The logo the TV has for a channel. Null if it has none, which is remembered until [lookForLogosAgain]. */
    open suspend fun loadLogo(channelId: Long): ImageBitmap? = cachedLogo(channelId) ?: withContext(dispatcher) {
        // The TV has nothing about a channel that isn't its own.
        if (channelId < 0) return@withContext null
        val missing = noLogo
        if (channelId in missing) return@withContext null
        val address = logoAddress(channelId)
        try {
            decode(read(address, cacheContent = false), LOGO_WIDTH)?.asImageBitmap()?.also { loaded.put(address, it) }
        } catch (e: IOException) {
            // Mostly that the channel has none.
            TellypadLog.failure(e, "art: couldn't load channel %s's logo", channelId)
            null
        } catch (e: RuntimeException) {
            TellypadLog.failure(e, "art: couldn't read channel %s's logo", channelId)
            null
        } ?: null.also { missing += channelId }
    }

    /** An app may have added logos since. A new set, as emptying one takes longer the more is in it. */
    fun lookForLogosAgain() {
        noLogo = ConcurrentHashMap.newKeySet()
    }

    private fun logoAddress(channelId: Long) = TvContract.buildChannelLogoUri(channelId).toString()

    /**
     * Saves an in-memory [bitmap] (such as a MediaSession thumbnail) to Tellypad's persistent
     * session-art folder and memory LRU, returning a `tellypad-art://` address that [load] can
     * read back across restarts without being evicted by the download cache.
     * A different picture for the same [key] gets a different address, so what shows the old one changes.
     * Call off the main thread.
     */
    open fun cacheBitmap(key: String, bitmap: Bitmap): String? {
        if (bitmap.width <= 0 || bitmap.height <= 0 || bitmap.isRecycled) return null
        val scaled = if (bitmap.width > WIDTH * 2) {
            val targetWidth = WIDTH * 2
            val targetHeight = (bitmap.height.toLong() * targetWidth / bitmap.width).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
        } else {
            bitmap
        }
        val bytes = try {
            ByteArrayOutputStream().use { out ->
                if (!scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) return null
                out.toByteArray()
            }
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        val fileName = name("session:$key".encodeToByteArray() + bytes)
        val address = "$CACHED_SCHEME://$fileName"
        save(File(sessionFolder, fileName), bytes, sessionFolder, maxSessionFiles)
        decode(bytes)?.asImageBitmap()?.let { loaded.put(address, it) }
        return address
    }

    private fun read(address: String, cacheContent: Boolean = true): ByteArray {
        val uri = Uri.parse(address)
        return when (uri.scheme) {
            "https" -> {
                val file = File(folder, name(address))
                if (file.exists()) {
                    try {
                        file.setLastModified(System.currentTimeMillis())
                        return file.readBytes()
                    } catch (e: FileNotFoundException) {
                        // Evicted between exists() and readBytes(); download again below.
                        TellypadLog.event("art: cached picture evicted during read, re-downloading")
                    }
                }
                download(address).also { save(file, it) }
            }
            CACHED_SCHEME -> {
                val host = uri.host.orEmpty()
                if (!CACHED_NAME.matches(host)) throw IOException("Invalid cached art address")
                val persistent = File(sessionFolder, host)
                if (persistent.exists()) {
                    persistent.setLastModified(System.currentTimeMillis())
                    persistent.readBytes()
                } else {
                    val legacy = File(folder, host)
                    if (legacy.exists()) {
                        legacy.readBytes().also { save(persistent, it, sessionFolder, maxSessionFiles) }
                    } else {
                        throw FileNotFoundException("Cached art expired")
                    }
                }
            }
            ContentResolver.SCHEME_CONTENT -> {
                fun readProvider() = context.contentResolver.openInputStream(uri)?.use { it.readUpTo(MAX_BYTES) }
                    ?: throw IOException("Nothing there")
                if (!cacheContent) {
                    readProvider()
                } else {
                    val file = File(folder, name(address))
                    val age = System.currentTimeMillis() - file.lastModified()
                    if (file.exists() && age in 0 until CONTENT_CACHE_MAX_AGE_MILLIS) {
                        file.readBytes()
                    } else {
                        try {
                            readProvider().also { save(file, it) }
                        } catch (e: IOException) {
                            if (file.exists()) {
                                TellypadLog.failure(e, "art: using cached content art after read failure")
                                file.readBytes()
                            } else {
                                throw e
                            }
                        } catch (e: RuntimeException) {
                            if (file.exists()) {
                                TellypadLog.failure(e, "art: using cached content art after read error")
                                file.readBytes()
                            } else {
                                throw e
                            }
                        }
                    }
                }
            }
            ContentResolver.SCHEME_ANDROID_RESOURCE ->
                context.contentResolver.openInputStream(uri)?.use { it.readUpTo(MAX_BYTES) } ?: throw IOException("Nothing there")
            else -> throw IOException("Not a kind of address Tellypad loads")
        }
    }

    protected open fun download(address: String): ByteArray {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MILLIS
        connection.readTimeout = TIMEOUT_MILLIS
        try {
            if (connection.responseCode == HttpURLConnection.HTTP_NOT_FOUND) throw FileNotFoundException("HTTP 404")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.use { it.readUpTo(MAX_BYTES) }
        } finally {
            connection.disconnect()
        }
    }

    private fun save(
        file: File,
        bytes: ByteArray,
        dir: File = folder,
        limit: Int = maxFiles,
    ) {
        try {
            synchronized(diskLock) {
                dir.mkdirs()
                val files = dir.listFiles().orEmpty().filter { CACHED_NAME.matches(it.name) }
                if (files.size >= limit) {
                    val drop = (limit / 4).coerceAtLeast(1)
                    files.map { it to it.lastModified() }
                        .sortedBy { it.second }
                        .take(drop)
                        .forEach { (old, _) -> old.delete() }
                }
            }
            val partial = File.createTempFile("art", null, dir)
            partial.writeBytes(bytes)
            if (!partial.renameTo(file)) partial.delete()
        } catch (e: IOException) {
            // It's only a copy: the picture still shows, and is fetched again next time.
            TellypadLog.failure(e, "art: couldn't keep a picture")
        }
    }

    private fun decode(bytes: ByteArray, width: Int = WIDTH): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        var sample = 1
        while (options.outWidth / (sample * 2) >= width) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun name(address: String): String = name(address.encodeToByteArray())

    private fun name(of: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(of).joinToString("") { String.format(Locale.ROOT, "%02x", it) }

    private companion object {
        const val CACHED_SCHEME = "tellypad-art"
        val CACHED_NAME = Regex("^[0-9a-f]{64}$")
        const val WIDTH = 340
        const val LARGE_WIDTH = 640
        const val JPEG_QUALITY = 85
        const val LOGO_WIDTH = 96
        const val BADGE_WIDTH = 224

        /** How opaque, out of 255, a pixel can be and still count as empty. */
        const val FAINT = 8
        const val MAX_BYTES = 8 * 1024 * 1024
        const val MAX_FILES = 400
        const val MAX_SESSION_FILES = 100
        const val TIMEOUT_MILLIS = 10_000
        const val CONTENT_CACHE_MAX_AGE_MILLIS = 7L * 24 * 60 * 60 * 1000
    }
}

/** Everything in it. @throws IOException past [limit] bytes, so a bad answer can't use up the memory. */
internal fun InputStream.readUpTo(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val count = read(buffer)
        if (count < 0) return out.toByteArray()
        out.write(buffer, 0, count)
        if (out.size() > limit) throw IOException("Too big")
    }
}

val LocalArt = compositionLocalOf<ArtLoader> { error("No ArtLoader") }
