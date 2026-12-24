package tv.tellypad.apps

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.WorkerThread
import com.mikelward.androidlog.safe
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.TvApp

/** An app that can be asked to search. */
data class SearchTarget(val packageName: String, val label: String)

/** The apps that a search can be repeated in, and how to ask each. */
class SearchIn(private val context: Context) {

    /** The [apps] that take a search, in the order given, after the Play Store and before Google TV. */
    @WorkerThread
    fun targets(apps: List<TvApp>): List<SearchTarget> {
        val found = apps.map { SearchTarget(it.packageName, it.label) }
            .filter { it.packageName !in listOf(PLAY_STORE, GOOGLE_TV) && canOpen(it) }
        val google = listOf(SearchTarget(PLAY_STORE, "Play Store"), SearchTarget(GOOGLE_TV, "Google TV")).filter(::canOpen)
        TellypadLog.event("search: %s apps take a search", safe(found.size + google.size))
        return google.filter { it.packageName == PLAY_STORE } + found + google.filter { it.packageName == GOOGLE_TV }
    }

    private fun canOpen(target: SearchTarget): Boolean = intents(target.packageName, "a").any { intent ->
        intent.resolveActivityInfo(context.packageManager, 0)?.exported == true
    }

    /** What searches for [query] in [packageName], best first. */
    fun intents(packageName: String, query: String): List<Intent> {
        val address = when (packageName) {
            PLAY_STORE -> "market://search?c=apps&q="
            "com.google.android.youtube.tv" -> "https://www.youtube.com/results?search_query="
            "com.netflix.ninja" -> "https://www.netflix.com/search?q="
            "com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient" -> "https://app.primevideo.com/search?phrase="
            else -> null
        }
        val action = if (packageName == GOOGLE_TV) "android.search.action.GLOBAL_SEARCH" else Intent.ACTION_SEARCH
        return listOfNotNull(
            address?.let { Intent(Intent.ACTION_VIEW, Uri.parse(it + Uri.encode(query))) },
            Intent(action).putExtra(SearchManager.QUERY, query),
        ).map { it.setPackage(packageName) }
    }

    companion object {
        const val PLAY_STORE = "com.android.vending"

        /** The app that runs Google TV's own search. */
        const val GOOGLE_TV = "com.google.android.katniss"
    }
}
