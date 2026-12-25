package tv.tellypad.apps

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import tv.tellypad.BuildConfig
import tv.tellypad.core.AvailableUpdate
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.UpdateCheck
import tv.tellypad.core.UpdateRecord
import tv.tellypad.core.Updates
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Current state of the in-app update flow shown in About Tellypad. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val update: AvailableUpdate) : UpdateState
    data object Downloading : UpdateState
    data object PermissionNeeded : UpdateState
    data object Failed : UpdateState
}

/** Where [AppUpdater] keeps what it found. Only in memory unless told otherwise. */
class UpdateMemory(val saved: Flow<UpdateRecord>, val save: suspend ((UpdateRecord) -> UpdateRecord) -> Unit) {
    private constructor(state: MutableStateFlow<UpdateRecord>) : this(state, { change -> state.update(change) })
    constructor() : this(MutableStateFlow(UpdateRecord()))
}

/**
 * Checks GitHub Releases for newer builds and updates Tellypad:
 * - Play / release builds open Google Play (`market://details?id=tv.tellypad`, since Play's
 *   In-App Updates API is not supported on Android TV).
 * - Builds from GitHub (debug and sideload) download `tellypad-debug.apk` from the latest GitHub release and hand it to
 *   Android's package installer via their FileProvider.
 *
 * Sends no user, app, or device identifiers.
 */
open class AppUpdater(
    private val context: Context,
    val isDebug: Boolean = BuildConfig.FROM_GITHUB,
    private val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val fetchText: (String) -> String? = ::httpGetText,
    private val downloadFile: (String, File) -> Boolean = ::httpDownloadFile,
    private val uriForFile: (File) -> Uri = { file -> FileProvider.getUriForFile(context, "${context.packageName}.updates", file) },
    private val canInstallPackages: () -> Boolean = { context.packageManager.canRequestPackageInstalls() },
    private val now: () -> Long = System::currentTimeMillis,
    private val memory: UpdateMemory = UpdateMemory(),
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** The newer version last found, which a check that fails doesn't take back. Null once it's installed. */
    val newVersion: Flow<AvailableUpdate?> = memory.saved.map { it.newer() }.distinctUntilChanged()

    private fun UpdateRecord.newer() = found?.takeIf { it.versionCode > currentVersionCode }

    private val checkingInBackground = Mutex()

    /**
     * Checks without being asked: once a day, or an hour after a check that failed, however often
     * Android closes Tellypad in between. Only what it finds shows, so a failure doesn't replace
     * what About Tellypad says.
     */
    suspend fun checkInBackground() {
        if (!checkingInBackground.tryLock()) return
        try {
            val last = memory.saved.first()
            // Found before Tellypad was last closed.
            last.newer()?.let { _state.compareAndSet(UpdateState.Idle, UpdateState.Available(it)) }
            val started = now()
            // Further off than it's ever set means the TV's clock has been put back since.
            if (started < last.nextCheckAt && last.nextCheckAt - started <= CHECK_EVERY_MILLIS) return
            // Before asking, so being closed halfway doesn't mean asking again at once.
            memory.save { it.copy(nextCheckAt = started + RETRY_MILLIS) }
            val before = _state.value
            val result = withContext(dispatcher) { checkPages() }
            TellypadLog.event("update: checked by itself, %s", safe(result.javaClass.simpleName))
            if (result == UpdateCheck.Failed) return
            remember(result)
            memory.save { it.copy(nextCheckAt = started + CHECK_EVERY_MILLIS) }
            // Not over a check, download or question the user started.
            if (before is UpdateState.Idle || before is UpdateState.UpToDate || before is UpdateState.Available || before is UpdateState.Failed) {
                _state.compareAndSet(before, shownAs(result))
            }
        } finally {
            checkingInBackground.unlock()
        }
    }

    private suspend fun remember(result: UpdateCheck) {
        when (result) {
            is UpdateCheck.Available -> memory.save { it.copy(found = result.update) }
            UpdateCheck.UpToDate -> memory.save { it.copy(found = null) }
            UpdateCheck.Failed -> Unit
        }
    }

    private fun shownAs(result: UpdateCheck): UpdateState = when (result) {
        is UpdateCheck.Available -> UpdateState.Available(result.update)
        UpdateCheck.UpToDate -> UpdateState.UpToDate
        UpdateCheck.Failed -> UpdateState.Failed
    }

    suspend fun check(): UpdateCheck {
        val previous = _state.value
        _state.value = UpdateState.Checking
        return try {
            val result = withContext(dispatcher) { checkPages() }
            remember(result)
            _state.value = shownAs(result)
            result
        } catch (e: kotlinx.coroutines.CancellationException) {
            _state.value = previous
            throw e
        }
    }

    private fun checkPages(): UpdateCheck {
        if (currentVersionCode <= 0) return UpdateCheck.Failed
        val requirePlay = !isDebug
        var best: AvailableUpdate? = null
        for (page in 1..MAX_RELEASE_PAGES) {
            val body = try {
                fetchText(Updates.releasesUrl(page))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                TellypadLog.failure(e, "update: failed to fetch GitHub releases")
                null
            }
            if (body.isNullOrBlank()) return UpdateCheck.Failed
            val parsed = Updates.parsePage(body, requirePlayPublished = requirePlay)
                ?: return UpdateCheck.Failed
            val candidate = parsed.newestMatching
            if (candidate != null && (best == null || candidate.versionCode > best.versionCode)) {
                best = candidate
            }
            if (best != null && best.versionCode > currentVersionCode) {
                return UpdateCheck.Available(best)
            }
            if (!requirePlay || parsed.itemCount < Updates.PAGE_SIZE) break
            val minCode = parsed.minVersionCode
            if (minCode != null && minCode <= currentVersionCode) break
        }
        return if (best != null && best.versionCode > currentVersionCode) {
            UpdateCheck.Available(best)
        } else {
            UpdateCheck.UpToDate
        }
    }

    /** Opens Tellypad's Google Play listing, falling back to the web URL if Play Store isn't present. */
    open fun openPlayStore(): Boolean {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PLAY_PACKAGE"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (startActivity(market, "Play Store")) return true
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$PLAY_PACKAGE"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return startActivity(web, "Play Store web page")
    }

    /**
     * Installs [update]: in release builds opens Google Play; in debug builds downloads
     * `tellypad-debug.apk` and launches Android's installer (or prompts for install permission).
     */
    open suspend fun install(update: AvailableUpdate): Boolean {
        if (!isDebug) return openPlayStore()
        if (_state.value == UpdateState.Downloading) return false
        val apkUrl = update.debugApkUrl?.takeIf(Updates::isTrustedDownloadUrl)
        if (apkUrl == null) {
            TellypadLog.warning("update: release %s has no trusted debug APK asset", safe(update.tagName))
            _state.value = UpdateState.Failed
            return false
        }
        _state.value = UpdateState.Downloading
        val allowed = try {
            withContext(dispatcher) { canInstallPackages() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            _state.value = UpdateState.Available(update)
            throw e
        }
        if (!allowed) {
            _state.value = UpdateState.PermissionNeeded
            val grant = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return startActivity(grant, "install unknown apps settings")
        }
        val uri = try {
            withContext(dispatcher) {
                val dir = File(context.cacheDir, "updates").apply { mkdirs() }
                val target = File(dir, Updates.DEBUG_APK_NAME)
                val temp = File(dir, "${Updates.DEBUG_APK_NAME}.part")
                val saved = try {
                    if (!downloadFile(apkUrl, temp)) return@withContext null
                    if (target.exists() && !target.delete()) {
                        TellypadLog.warning("update: could not delete previous cached APK")
                    }
                    if (!temp.renameTo(target)) {
                        temp.copyTo(target, overwrite = true)
                        temp.delete()
                    }
                    target
                } catch (e: IOException) {
                    TellypadLog.failure(e, "update: failed to save debug APK")
                    null
                } finally {
                    if (temp.exists()) temp.delete()
                } ?: return@withContext null
                try {
                    uriForFile(saved)
                } catch (e: IllegalArgumentException) {
                    TellypadLog.failure(e, "update: FileProvider failed for downloaded APK")
                    null
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            _state.value = UpdateState.Available(update)
            throw e
        }
        if (uri == null) {
            _state.value = UpdateState.Failed
            return false
        }
        val installIntent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val launched = startActivity(installIntent, "package installer")
        _state.value = if (launched) UpdateState.Available(update) else UpdateState.Failed
        return launched
    }

    private fun startActivity(intent: Intent, what: String): Boolean = try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        TellypadLog.failure(e, "update: nothing handled %s", safe(what))
        false
    } catch (e: SecurityException) {
        TellypadLog.failure(e, "update: refused to open %s", safe(what))
        false
    }

    companion object {
        const val PLAY_PACKAGE = "tv.tellypad"
        internal const val CHECK_EVERY_MILLIS = 24 * 60 * 60_000L
        internal const val RETRY_MILLIS = 60 * 60_000L
        private const val APK_MIME = "application/vnd.android.package-archive"
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val READ_TIMEOUT_MS = 15_000
        private const val MAX_REDIRECTS = 5
        private const val MAX_RELEASE_PAGES = 5

        private fun httpGetText(url: String): String? {
            var connection: HttpURLConnection? = null
            return try {
                connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "Tellypad")
                }
                val code = connection.responseCode
                if (code !in 200..299) {
                    TellypadLog.warning("update: GitHub releases returned HTTP %s", safe(code))
                    return null
                }
                connection.inputStream.bufferedReader().use { it.readText() }
            } catch (e: IOException) {
                TellypadLog.failure(e, "update: HTTP error checking GitHub releases")
                null
            } finally {
                connection?.disconnect()
            }
        }

        private fun httpDownloadFile(startUrl: String, destination: File): Boolean {
            var current = startUrl
            for (hop in 0..MAX_REDIRECTS) {
                if (!Updates.isTrustedDownloadUrl(current)) {
                    TellypadLog.warning("update: refused untrusted download URL at hop %s", safe(hop))
                    return false
                }
                var connection: HttpURLConnection? = null
                try {
                    connection = (URL(current).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        instanceFollowRedirects = false
                        connectTimeout = CONNECT_TIMEOUT_MS
                        readTimeout = READ_TIMEOUT_MS
                        setRequestProperty("User-Agent", "Tellypad")
                    }
                    val code = connection.responseCode
                    if (code in 300..399) {
                        val location = connection.getHeaderField("Location")?.trim()?.ifEmpty { null } ?: return false
                        current = URL(URL(current), location).toString()
                        continue
                    }
                    if (code !in 200..299) {
                        TellypadLog.warning("update: APK download returned HTTP %s", safe(code))
                        return false
                    }
                    connection.inputStream.use { input ->
                        destination.outputStream().use { output -> input.copyTo(output) }
                    }
                    return destination.length() > 0
                } catch (e: IOException) {
                    TellypadLog.failure(e, "update: HTTP error downloading debug APK")
                    return false
                } finally {
                    connection?.disconnect()
                }
            }
            TellypadLog.warning("update: too many redirects downloading debug APK")
            return false
        }
    }
}
