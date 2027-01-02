package tv.tellypad

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import tv.tellypad.core.AppRegion
import tv.tellypad.core.CatalogEntry
import tv.tellypad.core.CatalogSort
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.TvApp
import tv.tellypad.core.WikidataLinks
import tv.tellypad.data.LocalArt
import tv.tellypad.ui.CatalogActions
import tv.tellypad.ui.CatalogScreen
import tv.tellypad.ui.LocalAppArt
import tv.tellypad.ui.TellypadTheme
import java.io.IOException

/** Browses films and shows for one streaming service (TMDB discover + on-TV shared rows). */
class CatalogActivity : ComponentActivity(), CatalogActions {
    class Holder : ViewModel() {
        private var model: CatalogModel? = null
        fun model(create: (CoroutineScope) -> CatalogModel): CatalogModel =
            model ?: create(viewModelScope + Dispatchers.Default).also { model = it }
    }

    private val app get() = application as TellypadApp
    private val holder by viewModels<Holder>()
    private val packageNameArg by lazy { intent.getStringExtra(EXTRA_PACKAGE).orEmpty() }
    private val appLabelArg by lazy { intent.getStringExtra(EXTRA_LABEL).orEmpty() }
    private val model by lazy {
        holder.model {
            CatalogModel(
                packageName = packageNameArg,
                appLabel = appLabelArg,
                titles = app.titles,
                watchable = app.watchable,
                sharedCatalog = app.catalog,
                scope = it,
                profiles = app.tellyport.profiles.map { list ->
                    list.map { region -> AppRegion(region.country, region.name, region.profileId, region.icon) }
                },
                streamingLinks = app.streamingLinksFlow,
            )
        }
    }
    internal var openingTitle: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (packageNameArg.isBlank()) {
            finish()
            return
        }
        setContent {
            val savedState by app.home.state.collectAsStateWithLifecycle(null)
            TellypadTheme(
                profileColorSlot = savedState?.activeProfile?.colorSlot,
                lightTheme = savedState?.activeProfile?.lightTheme == true,
            ) {
                CompositionLocalProvider(LocalAppArt provides app.appArt, LocalArt provides app.art) {
                    val state by model.state.collectAsStateWithLifecycle()
                    val followedIds = androidx.compose.runtime.remember(savedState?.followedSeries) {
                        savedState?.followedSeries.orEmpty().mapTo(HashSet()) { it.tmdbId }
                    }
                    val laterKeys = androidx.compose.runtime.remember(savedState?.watchLater) {
                        savedState?.watchLater.orEmpty().filterNot { it.done }.mapTo(HashSet()) { it.key }
                    }
                    CatalogScreen(
                        state,
                        this,
                        followedIds,
                        laterKeys = laterKeys,
                        regionBadgeStyle = savedState?.regionBadgeStyle ?: tv.tellypad.core.RegionBadgeStyle.ICON,
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.home.needed()
        app.refreshCatalog()
        lifecycleScope.launch { app.tellyport.prepare() }
    }

    override fun watch(entry: CatalogEntry) {
        if (openingTitle?.isActive == true) return
        openingTitle = lifecycleScope.launch {
            val title = entry.title
            val option = entry.option
            var link = option.directLink
            if (link == null && !title.id.startsWith("shared/")) {
                link = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    app.streamingLinksSource()?.deepLink(title.id, option.packageName, option.country.ifBlank { tv.tellypad.apps.homeCountry() })
                        ?.takeIf { app.opener.takesLink(option.packageName, it) }
                        ?: if (WikidataLinks.supportsPackage(option.packageName)) {
                            val qid = title.details?.wikidataId ?: try {
                                app.titles.value?.details(title.id)?.wikidataId
                            } catch (e: IOException) {
                                TellypadLog.failure(e, "catalog: couldn't look up direct link")
                                null
                            }
                            qid?.let { app.directLinks.deepLink(it, option.packageName, isMovie = title.id.startsWith("movie/")) }
                        } else {
                            null
                        }
                }
            }
            val opened = app.opener.openTitle(option.packageName, title.name, link, option.profileId)
            if (opened) {
                app.home.opened(option.packageName)
            } else {
                Toast.makeText(this@CatalogActivity, getString(R.string.could_not_open, option.serviceName), Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun searchInApp(entry: CatalogEntry) {
        lifecycleScope.launch {
            val option = entry.option
            val opened = app.opener.searchIn(option.packageName, entry.title.name, option.profileId)
            if (opened) {
                app.home.opened(option.packageName)
            } else {
                Toast.makeText(this@CatalogActivity, getString(R.string.could_not_open, option.serviceName), Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun toggleFollow(entry: CatalogEntry) {
        val title = entry.title
        if (!tv.tellypad.core.Following.canFollow(title.id)) return
        val option = entry.option
        val series = tv.tellypad.core.FollowedSeries(
            tmdbId = title.id,
            name = title.name,
            art = title.art,
            packageName = option.packageName,
            serviceName = option.serviceName,
            regionName = option.regionName,
            regionCountry = option.country.takeIf { option.regionName != null || option.profileId != null },
            regionIcon = option.regionIcon,
            profileId = option.profileId,
            wikidataId = title.details?.wikidataId,
            lastEpisode = title.details?.lastEpisode,
            nextEpisode = title.details?.nextEpisode,
        )
        lifecycleScope.launch {
            val watchable = app.watchable.firstOrNull()
            app.home.toggleFollow(series, app.titles.value, watchable, app.episodeFallback)
        }
    }

    override fun watchLater(item: tv.tellypad.core.LaterItem) = app.home.watchLater(item)

    override fun removeFromWatchLater(key: String) = app.home.removeFromWatchLater(key)

    override fun openApp(profileId: String?) {
        lifecycleScope.launch {
            val opened = app.opener.openApp(packageNameArg, profileId)
            if (opened) {
                app.home.opened(packageNameArg)
            } else {
                Toast.makeText(this@CatalogActivity, getString(R.string.could_not_open, appLabelArg), Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun setSort(sort: CatalogSort) = model.setSort(sort)

    override fun setGenre(genre: tv.tellypad.core.CatalogGenre?) = model.setGenre(genre)

    override fun selectRegion(region: AppRegion) = model.selectRegion(region)

    override fun retry() = model.retry()

    override fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    override fun close() = finish()

    companion object {
        private const val EXTRA_PACKAGE = "package"
        private const val EXTRA_LABEL = "label"

        fun intent(context: Context, app: TvApp): Intent =
            Intent(context, CatalogActivity::class.java)
                .putExtra(EXTRA_PACKAGE, app.packageName)
                .putExtra(EXTRA_LABEL, app.label)
    }
}
