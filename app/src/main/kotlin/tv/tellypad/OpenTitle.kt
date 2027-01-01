package tv.tellypad

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.tellypad.core.LaterItem
import tv.tellypad.core.RecommendedTitle
import tv.tellypad.core.WikidataLinks

/** Opens [item] in its app, at the title itself where a link to it is known. False if it wouldn't open. */
internal suspend fun TellypadApp.openRecommended(item: RecommendedTitle, profileId: String?): Boolean {
    val link = item.directLink ?: withContext(Dispatchers.IO) {
        val country = item.regionCountry ?: tv.tellypad.apps.homeCountry()
        val streamingLink = item.tmdbId?.let { id ->
            streamingLinksSource()?.deepLink(id, item.packageName, country)
                ?.takeIf { opener.takesLink(item.packageName, it) }
        }
        val wikidataId = item.wikidataId
        streamingLink ?: if (wikidataId != null && WikidataLinks.supportsPackage(item.packageName)) {
            directLinks.deepLink(wikidataId, item.packageName, isMovie = item.tmdbId?.startsWith("movie/") == true)
        } else {
            null
        }
    }
    return opener.openTitle(item.packageName, item.title, link, profileId).also { if (it) home.opened(item.packageName) }
}

/** Opens [item], which has an app or is a YouTube video, as the row it was saved from would. False if it wouldn't open. */
internal suspend fun TellypadApp.openSaved(item: LaterItem, profileId: String? = item.profileId): Boolean {
    val watching = item.watching
    val video = item.toYouTubeVideo()
    return when {
        watching != null -> opener.resume(watching, profileId).also { if (it) home.opened(watching.packageName) }
        item.packageName != null && !item.link.isNullOrBlank() -> openRecommended(item.toRecommendedTitle(), profileId)
        video != null -> opener.openYouTubeVideo(video)
        else -> openRecommended(item.toRecommendedTitle(), profileId)
    }
}
