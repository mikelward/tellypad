package tv.tellypad.data

import android.content.Context
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import tv.tellypad.core.Guide
import tv.tellypad.core.LocalChannel
import tv.tellypad.core.LocalGuideData
import tv.tellypad.core.LocalLiveTv
import tv.tellypad.core.LocalTunerConfig
import tv.tellypad.core.LocalTunerKind
import tv.tellypad.core.PersonalLibrary
import tv.tellypad.core.TellypadLog
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads live TV channels and EPG from a configured home server or tuner (Plex, Jellyfin, Emby,
 * HDHomeRun, or Tvheadend) and caches the last snapshot in the app's cache folder.
 * Never logs the server URL, API token, or credentials.
 */
open class LocalGuideSource(
    private val context: Context,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val file get() = File(context.cacheDir, "local-guide.json")

    /** Returns the cached guide for [config], or null if none is saved or it's for a different server. */
    open suspend fun saved(config: LocalTunerConfig): LocalGuideData? = withContext(dispatcher) {
        val url = config.normalizedUrl ?: return@withContext null
        if (!file.exists()) return@withContext null
        try {
            Json.decodeFromString(LocalGuideData.serializer(), file.readText())
                .takeIf { it.kind == config.kind && it.url == url }
        } catch (e: IOException) {
            TellypadLog.failure(e, "local-guide: couldn't open the saved guide")
            null
        } catch (e: SerializationException) {
            TellypadLog.failure(e, "local-guide: couldn't read the saved guide")
            null
        }
    }

    /**
     * Fetches channels and upcoming EPG from [config], caches them, and returns the snapshot.
     * @throws IOException if the server/tuner can't be reached, rejects auth, or returns unreadable JSON.
     */
    open suspend fun read(config: LocalTunerConfig): LocalGuideData = runInterruptible(dispatcher) {
        val baseUrl = config.normalizedUrl ?: throw IOException("No valid server address")
        val nowMillis = now()
        val fromMillis = Guide.startAt(nowMillis)
        val untilMillis = fromMillis + LocalLiveTv.WINDOW
        val channels = try {
            when (config.kind) {
                LocalTunerKind.PLEX -> readPlex(config, fromMillis, untilMillis)
                LocalTunerKind.JELLYFIN, LocalTunerKind.EMBY -> readJellyfin(config, fromMillis, untilMillis)
                LocalTunerKind.HDHOMERUN -> readHdHomeRun(config)
                LocalTunerKind.TVHEADEND -> readTvheadend(config, baseUrl, fromMillis, untilMillis)
            }
        } catch (e: SerializationException) {
            throw IOException("${config.kind.label} answer wasn't readable: ${e.javaClass.simpleName}")
        }
        val data = LocalGuideData(config.kind, baseUrl, nowMillis, channels)
        TellypadLog.event("local-guide: read %s channels from %s", safe(channels.size), safe(config.kind.name))
        save(data)
        data
    }

    private fun readPlex(config: LocalTunerConfig, fromMillis: Long, untilMillis: Long): List<LocalChannel> {
        val dvrsReq = LocalLiveTv.plexDvrsRequest(config) ?: throw IOException("Missing Plex address or token")
        val epgId = LocalLiveTv.parsePlexEpgIdentifier(fetchChecked(config.kind, dvrsReq))
        val channels = if (epgId != null) {
            val primary = LocalLiveTv.plexChannelsRequest(config, epgId)?.let { req ->
                try {
                    LocalLiveTv.parsePlexChannels(fetchChecked(config.kind, req))
                } catch (e: IOException) {
                    TellypadLog.failure(e, "local-guide: Plex lineup channels failed, trying fallback")
                    emptyList()
                }
            }.orEmpty()
            primary.ifEmpty {
                LocalLiveTv.plexFallbackChannelsRequest(config)?.let { LocalLiveTv.parsePlexChannels(fetchChecked(config.kind, it)) }.orEmpty()
            }
        } else {
            LocalLiveTv.plexFallbackChannelsRequest(config)?.let { LocalLiveTv.parsePlexChannels(fetchChecked(config.kind, it)) }.orEmpty()
        }
        if (channels.isEmpty() || epgId == null) return channels
        val gridReq = LocalLiveTv.plexGridRequest(config, epgId, fromMillis, untilMillis) ?: return channels
        return LocalLiveTv.attachPlexPrograms(channels, fetchChecked(config.kind, gridReq), fromMillis, untilMillis)
    }

    private fun readJellyfin(config: LocalTunerConfig, fromMillis: Long, untilMillis: Long): List<LocalChannel> {
        val chReq = LocalLiveTv.jellyfinChannelsRequest(config) ?: throw IOException("Missing server address or token")
        val channels = LocalLiveTv.parseJellyfinChannels(fetchChecked(config.kind, chReq))
        if (channels.isEmpty()) return emptyList()
        val progReq = LocalLiveTv.jellyfinProgramsRequest(config, fromMillis, untilMillis) ?: return channels
        val programsByChannel = LocalLiveTv.parseJellyfinPrograms(fetchChecked(config.kind, progReq), fromMillis, untilMillis)
        return channels.map { ch -> ch.copy(programs = programsByChannel[ch.id].orEmpty()) }
    }

    private fun readHdHomeRun(config: LocalTunerConfig): List<LocalChannel> {
        val req = LocalLiveTv.hdHomeRunLineupRequest(config) ?: throw IOException("Missing HDHomeRun address")
        return LocalLiveTv.parseHdHomeRunLineup(fetchChecked(config.kind, req))
    }

    private fun readTvheadend(config: LocalTunerConfig, baseUrl: String, fromMillis: Long, untilMillis: Long): List<LocalChannel> {
        val chReq = LocalLiveTv.tvheadendChannelsRequest(config) ?: throw IOException("Missing Tvheadend address")
        val channels = LocalLiveTv.parseTvheadendChannels(fetchChecked(config.kind, chReq), baseUrl)
        if (channels.isEmpty()) return emptyList()
        val progReq = LocalLiveTv.tvheadendProgramsRequest(config) ?: return channels
        val programsByChannel = LocalLiveTv.parseTvheadendPrograms(fetchChecked(config.kind, progReq), fromMillis, untilMillis)
        return channels.map { ch -> ch.copy(programs = programsByChannel[ch.id].orEmpty()) }
    }

    private fun fetchChecked(kind: LocalTunerKind, request: PersonalLibrary.Request): String {
        if (!request.headers.values.all(::isHeaderSafe)) {
            TellypadLog.warning("local-guide: %s credentials contain an invalid header character", safe(kind.name))
            throw LibraryTokenRefusedException()
        }
        return fetch(kind, request)
    }

    /** Separate so tests can answer without the network. */
    protected open fun fetch(kind: LocalTunerKind, request: PersonalLibrary.Request): String {
        val connection = URL(request.url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = TIMEOUT_MILLIS
            connection.readTimeout = TIMEOUT_MILLIS
            request.headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                // Never log the address, token, or credentials.
                TellypadLog.warning("local-guide: %s answered HTTP %s", safe(kind.name), safe(code))
                throw if (code == HttpURLConnection.HTTP_UNAUTHORIZED || code == HttpURLConnection.HTTP_FORBIDDEN) {
                    LibraryTokenRefusedException()
                } else {
                    IOException("HTTP $code")
                }
            }
            return connection.inputStream.use { it.readUpTo(MAX_BYTES).decodeToString() }
        } finally {
            connection.disconnect()
        }
    }

    private fun save(data: LocalGuideData) {
        try {
            val partial = File.createTempFile("local-guide", null, context.cacheDir)
            try {
                partial.writeText(Json.encodeToString(LocalGuideData.serializer(), data))
                if (!partial.renameTo(file)) TellypadLog.warning("local-guide: couldn't replace the saved guide")
            } finally {
                partial.delete()
            }
        } catch (e: IOException) {
            TellypadLog.failure(e, "local-guide: couldn't save the guide")
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 5_000
        const val MAX_BYTES = 8 * 1024 * 1024
    }
}
