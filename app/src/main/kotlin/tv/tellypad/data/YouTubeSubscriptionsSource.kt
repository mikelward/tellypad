package tv.tellypad.data

import android.accounts.Account
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.SerializationException
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.YouTubeChannelRef
import tv.tellypad.core.YouTubeSubscriptions
import tv.tellypad.core.YouTubeVideos
import com.mikelward.androidlog.safe
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Outcome of requesting a read-only YouTube OAuth access token for a Tellypad profile. */
sealed interface YouTubeAuthResult {
    /** Access token granted in memory (never persisted or logged). [accountName] is the chosen on-device Google account when known. */
    data class Authorized(val accessToken: String, val accountName: String?) : YouTubeAuthResult

    /** Interactive account picker or OAuth consent screen must be launched from an Activity. */
    data class NeedsConsent(val intentSender: IntentSender) : YouTubeAuthResult

    /** User dismissed the account picker or consent screen. */
    data object Canceled : YouTubeAuthResult

    /** Google Play Services authorization is unavailable or failed. */
    data object Failed : YouTubeAuthResult
}

/** Requests a `youtube.readonly` OAuth access token via Google Play Services Identity API. */
interface YouTubeAuthClient {
    /**
     * Returns an Intent to pick which on-device Google account to link for a Tellypad profile
     * (so each profile can connect a different Google account without requesting extra OAuth scopes).
     * Returns null when the client handles account selection directly in [authorize].
     */
    fun chooseAccountIntent(): Intent? = null

    /**
     * Requests authorization for [accountName] (or lets the user pick an account when null).
     * Returns [YouTubeAuthResult.NeedsConsent] when interactive consent is required so background
     * refreshes can stop cleanly without interrupting Home.
     */
    suspend fun authorize(context: Context, accountName: String?): YouTubeAuthResult

    /** Extracts the authorization outcome from an interactive consent Activity result [data]. */
    fun fromActivityResult(context: Context, data: Intent?): YouTubeAuthResult
}

/** Production [YouTubeAuthClient] backed by `Identity.getAuthorizationClient`. */
class PlayServicesYouTubeAuthClient : YouTubeAuthClient {
    override fun chooseAccountIntent(): Intent = android.accounts.AccountManager.newChooseAccountIntent(
        null,
        null,
        arrayOf(GOOGLE_ACCOUNT_TYPE),
        null,
        null,
        null,
        null,
    )

    override suspend fun authorize(context: Context, accountName: String?): YouTubeAuthResult {
        val builder = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(YouTubeSubscriptions.READONLY_SCOPE)))
        val cleanAccount = accountName?.trim()?.ifEmpty { null }
        if (cleanAccount != null) {
            builder.setAccount(Account(cleanAccount, GOOGLE_ACCOUNT_TYPE))
        }
        return try {
            val result = Identity.getAuthorizationClient(context)
                .authorize(builder.build())
                .await()
            if (result.hasResolution()) {
                val pending = result.pendingIntent
                if (pending != null) YouTubeAuthResult.NeedsConsent(pending.intentSender) else YouTubeAuthResult.Failed
            } else {
                val token = result.accessToken?.takeIf { it.isNotBlank() } ?: return YouTubeAuthResult.Failed
                val email = cleanAccount ?: result.toGoogleSignInAccount()?.email?.trim()?.ifEmpty { null }
                YouTubeAuthResult.Authorized(token, email)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            TellypadLog.failure(e, "youtube-auth: authorization failed (status %s)", safe(e.statusCode))
            YouTubeAuthResult.Failed
        } catch (e: Exception) {
            TellypadLog.failure(e, "youtube-auth: authorization failed")
            YouTubeAuthResult.Failed
        }
    }

    override fun fromActivityResult(context: Context, data: Intent?): YouTubeAuthResult {
        if (data == null) return YouTubeAuthResult.Canceled
        return try {
            val result = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            val token = result.accessToken?.takeIf { it.isNotBlank() } ?: return YouTubeAuthResult.Canceled
            val email = result.toGoogleSignInAccount()?.email?.trim()?.ifEmpty { null }
            YouTubeAuthResult.Authorized(token, email)
        } catch (e: ApiException) {
            TellypadLog.failure(e, "youtube-auth: consent result failed (status %s)", safe(e.statusCode))
            YouTubeAuthResult.Failed
        } catch (e: Exception) {
            TellypadLog.failure(e, "youtube-auth: consent result failed")
            YouTubeAuthResult.Failed
        }
    }

    private companion object {
        const val GOOGLE_ACCOUNT_TYPE = "com.google"
    }
}

/** Fetches the signed-in user's subscribed YouTube channels using a short-lived OAuth access token. */
interface YouTubeSubscriptionsSource {
    /** @throws IOException on network, auth, quota, or unreadable response errors. */
    suspend fun listSubscriptions(accessToken: String): List<YouTubeChannelRef>
}

/** Production [YouTubeSubscriptionsSource] backed by YouTube Data API v3 `subscriptions.list`. */
class HttpYouTubeSubscriptionsSource(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val timeoutMillis: Int = TIMEOUT_MILLIS,
    private val baseUrl: String = "https://www.googleapis.com/youtube/v3/subscriptions",
) : YouTubeSubscriptionsSource {
    override suspend fun listSubscriptions(accessToken: String): List<YouTubeChannelRef> {
        val out = ArrayList<YouTubeChannelRef>()
        val seenIds = HashSet<String>()
        var pageToken: String? = null
        repeat(YouTubeSubscriptions.MAX_PAGES) {
            val uriBuilder = Uri.parse(baseUrl).buildUpon()
                .appendQueryParameter("part", "snippet")
                .appendQueryParameter("mine", "true")
                .appendQueryParameter("maxResults", YouTubeSubscriptions.PAGE_SIZE.toString())
            if (pageToken != null) {
                uriBuilder.appendQueryParameter("pageToken", pageToken)
            }
            val page = try {
                runInterruptible(dispatcher) {
                    YouTubeSubscriptions.parsePage(fetch(uriBuilder.build().toString(), accessToken))
                }
            } catch (e: SerializationException) {
                throw IOException("YouTube subscriptions response wasn't readable: ${e.javaClass.simpleName}")
            }
            for (channel in page.channels) {
                if (seenIds.add(channel.channelId)) out += channel
            }
            pageToken = page.nextPageToken
            if (pageToken == null) return out
        }
        return out
    }

    private fun fetch(address: String, accessToken: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = timeoutMillis
        connection.readTimeout = timeoutMillis
        connection.setRequestProperty("Authorization", "Bearer $accessToken")
        connection.setRequestProperty("Accept", "application/json")
        return try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                val errorBody = connection.errorStream?.use { it.readUpTo(MAX_ERROR_BYTES).decodeToString() }.orEmpty()
                val reason = YouTubeVideos.parseErrorReason(errorBody)
                TellypadLog.warning("youtube-subs: answered HTTP %s (reason=%s)", safe(code), safe(reason ?: "unknown"))
                when {
                    reason in QUOTA_REASONS -> throw YouTubeQuotaExceededException()
                    code == HttpURLConnection.HTTP_UNAUTHORIZED ||
                        code == HttpURLConnection.HTTP_FORBIDDEN -> throw KeyRefusedException()
                    else -> throw IOException("YouTube subscriptions HTTP $code")
                }
            }
            connection.inputStream.use { it.readUpTo(MAX_BYTES).decodeToString() }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000
        const val MAX_BYTES = 256 * 1024
        const val MAX_ERROR_BYTES = 32 * 1024
        val QUOTA_REASONS = setOf("quotaExceeded", "dailyLimitExceeded", "rateLimitExceeded")
    }
}
