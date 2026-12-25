package tv.tellypad

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import tv.tellypad.core.AppRegion
import tv.tellypad.core.CatalogGenre
import tv.tellypad.core.CatalogSections
import tv.tellypad.core.CatalogSort
import tv.tellypad.core.ServiceCatalog
import tv.tellypad.core.Services
import tv.tellypad.core.SharedProgram
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.Watchable
import tv.tellypad.data.KeyRefusedException
import tv.tellypad.data.TitleSource
import java.io.IOException

/** State rendered by [tv.tellypad.ui.CatalogScreen]. */
data class CatalogUiState(
    val appLabel: String,
    val packageName: String,
    val regions: List<AppRegion> = emptyList(),
    val selectedRegion: AppRegion? = null,
    val sort: CatalogSort = CatalogSort.POPULAR,
    val genre: CatalogGenre? = null,
    val supportsTmdbFilters: Boolean = true,
    val sections: CatalogSections = CatalogSections(),
    val loading: Boolean = false,
    val needsKey: Boolean = false,
    val problem: TitleProblem? = null,
    val fromTmdb: Boolean = false,
)

/** Loads and merges TMDB discover titles and on-TV shared rows for one streaming app. */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogModel(
    private val packageName: String,
    private val appLabel: String,
    titles: StateFlow<TitleSource?>,
    watchable: Flow<Watchable>,
    sharedCatalog: StateFlow<List<SharedProgram>>,
    scope: CoroutineScope,
    profiles: Flow<List<AppRegion>> = MutableStateFlow(emptyList()),
) {
    private val sort = MutableStateFlow(CatalogSort.POPULAR)
    private val genre = MutableStateFlow<CatalogGenre?>(null)
    private val chosenRegion = MutableStateFlow<AppRegion?>(null)
    private val retries = MutableStateFlow(0)

    private data class Request(
        val source: TitleSource?,
        val watchable: Watchable,
        val shared: List<SharedProgram>,
        val profiles: List<AppRegion>,
        val sort: CatalogSort,
        val genre: CatalogGenre?,
        val chosenRegion: AppRegion?,
        val attempt: Int,
    )

    private data class ViewKey(
        val country: String,
        val profileId: String?,
        val sort: CatalogSort,
        val genre: CatalogGenre?,
    )

    private var shownKey: ViewKey? = null
    private var shownSections = CatalogSections()
    private var shownFromTmdb = false

    val state: StateFlow<CatalogUiState> = combine(
        titles,
        watchable,
        sharedCatalog,
        profiles,
        sort,
    ) { source, watch, shared, allProfiles, currentSort ->
        Request(source, watch, shared, allProfiles, currentSort, null, null, 0)
    }.combine(genre) { req, selectedGenre ->
        req.copy(genre = selectedGenre)
    }.combine(chosenRegion) { req, region ->
        req.copy(chosenRegion = region)
    }.combine(retries) { req, attempt ->
        req.copy(attempt = attempt)
    }.transformLatest { req ->
        val mapped = req.watchable.appRegions[packageName].orEmpty().filter { it.country.isNotBlank() }
        val regions = ServiceCatalog.availableRegions(mapped, req.profiles, req.watchable.home)
        val defaultPool = mapped.ifEmpty { regions }
        val selectedRegion = when {
            req.chosenRegion != null -> regions.firstOrNull {
                val id = req.chosenRegion.profileId
                if (id != null) it.profileId == id else it == req.chosenRegion
            }
            else -> null
        } ?: defaultPool.firstOrNull {
            req.watchable.activeProfileId != null && it.profileId == req.watchable.activeProfileId
        } ?: defaultPool.firstOrNull {
            req.watchable.activeCountry != null && it.country == req.watchable.activeCountry
        } ?: defaultPool.firstOrNull()
        val country = selectedRegion?.country ?: req.watchable.home
        val regionName = selectedRegion?.name?.ifBlank { null }
        val regionIcon = selectedRegion?.icon?.trim()?.ifBlank { null }
        val profileId = selectedRegion?.profileId
        val service = Services.forPackage(packageName)?.takeIf { it.providerNames.isNotEmpty() }
        val effectiveGenre = if (service != null) req.genre else null
        val useShared = selectedRegion == null ||
            selectedRegion in mapped ||
            (mapped.isEmpty() && selectedRegion.country == req.watchable.home)
        val regionalShared = if (useShared) req.shared else emptyList()
        val seedShared = effectiveGenre == null && req.sort != CatalogSort.TOP_RATED
        val localSections = ServiceCatalog.build(
            packageName = packageName,
            serviceName = appLabel,
            country = country,
            regionName = regionName,
            profileId = profileId,
            sharedPrograms = if (seedShared) regionalShared else emptyList(),
            sort = req.sort,
            genre = effectiveGenre,
            regionIcon = regionIcon,
        )
        val viewKey = ViewKey(country, profileId, req.sort, effectiveGenre)
        val retainedSections = if (shownKey == viewKey && !shownSections.isEmpty) {
            ServiceCatalog.holdStill(shownSections, localSections)
        } else {
            shownFromTmdb = false
            localSections
        }
        val base = CatalogUiState(
            appLabel = appLabel,
            packageName = packageName,
            regions = regions,
            selectedRegion = selectedRegion,
            sort = req.sort,
            genre = effectiveGenre,
            supportsTmdbFilters = service != null,
            sections = retainedSections,
            fromTmdb = shownFromTmdb,
        )
        if (service == null) {
            shownKey = viewKey
            shownSections = retainedSections
            emit(base)
            return@transformLatest
        }
        val source = req.source
        if (source == null) {
            shownKey = viewKey
            shownSections = retainedSections
            emit(base.copy(needsKey = true))
            return@transformLatest
        }
        shownKey = viewKey
        shownSections = retainedSections
        emit(base.copy(loading = true))
        try {
            val discovered = source.discover(service.id, country, req.watchable.plans, req.sort, effectiveGenre)
            val merged = ServiceCatalog.build(
                packageName = packageName,
                serviceName = appLabel,
                country = country,
                regionName = regionName,
                profileId = profileId,
                tmdbFilms = discovered.films,
                tmdbShows = discovered.shows,
                sharedPrograms = regionalShared,
                sort = req.sort,
                genre = effectiveGenre,
                regionIcon = regionIcon,
            )
            val held = ServiceCatalog.holdStill(retainedSections, merged)
            val hasTmdb = discovered.films.isNotEmpty() || discovered.shows.isNotEmpty() || shownFromTmdb
            shownKey = viewKey
            shownSections = held
            shownFromTmdb = hasTmdb
            emit(
                base.copy(
                    sections = held,
                    loading = false,
                    problem = if (discovered.partialFailure) TitleProblem.UNREACHABLE else null,
                    fromTmdb = hasTmdb,
                ),
            )
        } catch (_: KeyRefusedException) {
            emit(base.copy(loading = false, problem = TitleProblem.KEY_REFUSED))
        } catch (e: IOException) {
            TellypadLog.failure(e, "catalog: couldn't load service catalog")
            emit(base.copy(loading = false, problem = TitleProblem.UNREACHABLE))
        }
    }.stateIn(scope, SharingStarted.Lazily, CatalogUiState(appLabel, packageName, loading = true))

    fun setSort(next: CatalogSort) {
        sort.value = next
    }

    fun setGenre(next: CatalogGenre?) {
        genre.value = next
    }

    fun selectRegion(region: AppRegion) {
        chosenRegion.value = region
    }

    fun retry() {
        retries.value++
    }
}
