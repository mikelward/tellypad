package tv.tellypad.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** Metadata for a newer release published on GitHub Releases (and uploaded to Google Play with the same versionCode). */
@Serializable
data class AvailableUpdate(
    val versionCode: Int,
    val tagName: String,
    val releaseUrl: String,
    /** Download URL for the signed debug APK (`tellypad-debug.apk`), when attached to the release. */
    val debugApkUrl: String? = null,
)

/** What outlasts Tellypad being closed: the newer version last found, and when it may next check by itself. */
@Serializable
data class UpdateRecord(val found: AvailableUpdate? = null, val nextCheckAt: Long = 0)

/** Outcome of checking GitHub Releases for a newer build. */
sealed interface UpdateCheck {
    data class Available(val update: AvailableUpdate) : UpdateCheck
    data object UpToDate : UpdateCheck
    data object Failed : UpdateCheck
}

/** Parses GitHub Releases responses to find newer `v<versionCode>` builds. */
object Updates {
    const val PAGE_SIZE = 100
    const val RELEASES_URL = "https://api.github.com/repos/mikelward/tellypad/releases?per_page=$PAGE_SIZE"
    const val RELEASE_BASE_URL = "https://github.com/mikelward/tellypad/releases/tag"
    const val DEBUG_APK_NAME = "tellypad-debug.apk"
    const val PLAY_MARKER_NAME = "on-google-play.txt"
    private val VERSION_TAG = Regex("^v([0-9]+)$")
    private val TRUSTED_PREFIXES = listOf(
        "https://github.com/mikelward/tellypad/releases/download/",
        "https://objects.githubusercontent.com/",
        "https://release-assets.githubusercontent.com/",
    )

    data class ReleasesPage(
        val newestMatching: AvailableUpdate?,
        val minVersionCode: Int?,
        val itemCount: Int,
    )

    fun releasesUrl(page: Int): String = if (page <= 1) RELEASES_URL else "$RELEASES_URL&page=$page"

    fun parseVersionCode(tagName: String): Int? =
        VERSION_TAG.matchEntire(tagName.trim())?.groupValues?.get(1)?.toIntOrNull()

    fun isTrustedDownloadUrl(url: String): Boolean =
        TRUSTED_PREFIXES.any { url.startsWith(it) }

    fun parsePage(json: String, requirePlayPublished: Boolean = false): ReleasesPage? {
        val array = try {
            Json.parseToJsonElement(json) as? JsonArray ?: return null
        } catch (e: SerializationException) {
            TellypadLog.failure(e, "update: failed to parse GitHub releases JSON")
            return null
        } catch (e: IllegalArgumentException) {
            TellypadLog.failure(e, "update: invalid GitHub releases JSON")
            return null
        }

        var minCode: Int? = null
        var newest: AvailableUpdate? = null
        for (element in array) {
            val release = element as? JsonObject ?: continue
            if ((release["draft"] as? JsonPrimitive)?.booleanOrNull == true) continue
            val tag = release.text("tag_name") ?: continue
            val code = parseVersionCode(tag) ?: continue
            if (minCode == null || code < minCode) minCode = code
            val assets = (release["assets"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
            if (requirePlayPublished && assets.none { it.text("name") == PLAY_MARKER_NAME }) continue
            val htmlUrl = release.text("html_url") ?: "$RELEASE_BASE_URL/$tag"
            val apkUrl = assets
                .firstOrNull { it.text("name") == DEBUG_APK_NAME }
                ?.text("browser_download_url")
                ?.takeIf(::isTrustedDownloadUrl)
            if (newest == null || code > newest.versionCode) {
                newest = AvailableUpdate(code, tag, htmlUrl, apkUrl)
            }
        }
        return ReleasesPage(newest, minCode, array.size)
    }

    fun latestUpdate(
        json: String,
        currentVersionCode: Int,
        requirePlayPublished: Boolean = false,
    ): UpdateCheck {
        if (currentVersionCode <= 0) return UpdateCheck.Failed
        val page = parsePage(json, requirePlayPublished) ?: return UpdateCheck.Failed
        val newest = page.newestMatching ?: return UpdateCheck.UpToDate
        return if (newest.versionCode > currentVersionCode) {
            UpdateCheck.Available(newest)
        } else {
            UpdateCheck.UpToDate
        }
    }

    private fun JsonObject.text(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}
