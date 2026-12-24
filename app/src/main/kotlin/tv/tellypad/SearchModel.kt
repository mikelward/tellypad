package tv.tellypad

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import tv.tellypad.apps.SearchTarget
import tv.tellypad.core.Candidate
import tv.tellypad.core.Search
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.Title
import tv.tellypad.core.Titles
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.core.WatchItem
import tv.tellypad.core.WatchOption
import tv.tellypad.core.Watchable
import tv.tellypad.data.KeyRefusedException
import tv.tellypad.data.TitleSource
import java.io.IOException

/** What's known on this TV that search can look through. */
data class Searchable(val settings: Map<TvSetting, String> = emptyMap(), val targets: List<SearchTarget> = emptyList())

/** A film or show, and where this TV can watch it, best first. */
data class FoundTitle(
    val title: Title,
    val age: String?,
    val options: List<WatchOption>,
    /** Where to watch it is still being looked up. */
    val locating: Boolean = false,
)

/** Why films and shows are missing. */
enum class TitleProblem { UNREACHABLE, KEY_REFUSED }

data class SearchResults(
    /** What these are the results for: a newer search may still be under way. */
    val query: String = "",
    val apps: List<TvApp> = emptyList(),
    val settings: List<TvSetting> = emptyList(),
    val watching: List<WatchItem> = emptyList(),
    val titles: List<FoundTitle> = emptyList(),
    /** Films and shows are still being looked for. */
    val searching: Boolean = false,
    val problem: TitleProblem? = null,
    val searchIn: List<SearchTarget> = emptyList(),
    /** The [resultKey] of what's called exactly what was searched for, if anything is. */
    val exact: Any? = null,
    /** The [resultKey] of the likeliest thing meant: [exact], or a film before an app that's only a near miss. */
    val best: Any? = null,
) {
    /** The [resultKey] of the first result on the page. */
    val first: Any? get() = (apps.firstOrNull() ?: settings.firstOrNull() ?: watching.firstOrNull() ?: titles.firstOrNull())?.let(::resultKey)
    val isEmpty get() = apps.isEmpty() && settings.isEmpty() && watching.isEmpty() && titles.isEmpty()
}

/** Tells a result apart from the others on the page, whichever section it's in. */
fun resultKey(result: Any): Any = when (result) {
    is TvApp -> result.packageName
    is WatchItem -> result.key
    is FoundTitle -> result.title.id
    else -> result
}

/** One visit to the search page. [source] is null while film and show search is off. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchModel(
    home: Flow<HomeState?>,
    searchable: Flow<Searchable>,
    source: Flow<TitleSource?>,
    watchable: Flow<Watchable>,
    scope: CoroutineScope,
) {
    val query = MutableStateFlow("")

    private data class Online(val query: String, val titles: List<Title> = emptyList(), val searching: Boolean = false, val locating: Boolean = false, val problem: TitleProblem? = null)

    private var last = emptyList<Title>()

    private val online: Flow<Online> = combine(query.map { it.trim() }.distinctUntilChanged(), source) { query, source -> query to source }
        .transformLatest { (query, source) ->
            if (query.isEmpty() || source == null) {
                last = emptyList()
                emit(Online(query))
            } else {
                look(query, source)
            }
        }

    private suspend fun FlowCollector<Online>.look(query: String, source: TitleSource) {
        // What still fits stays up, so the row doesn't blink with each letter.
        emit(Online(query, last.filter { Search.rank(query, it.name, allowFuzzy = false) != null }, searching = true))
        delay(TYPING_PAUSE_MILLIS)
        val found = try {
            source.search(query)
        } catch (e: IOException) {
            TellypadLog.failure(e, "titles: search failed")
            last = emptyList()
            emit(Online(query, problem = if (e is KeyRefusedException) TitleProblem.KEY_REFUSED else TitleProblem.UNREACHABLE))
            return
        }
        last = found
        emit(Online(query, found, locating = true))
        last = coroutineScope { found.map { async { it.copy(details = details(source, it)) } }.awaitAll() }
        emit(Online(query, last))
    }

    /** Null if it can't be looked up: the title still shows, without where to watch it. */
    private suspend fun details(source: TitleSource, title: Title) = try {
        source.details(title.id)
    } catch (e: IOException) {
        TellypadLog.failure(e, "titles: couldn't look up a title")
        null
    }

    val results: StateFlow<SearchResults> = combine(query, home.filterNotNull(), searchable, online, watchable) { query, home, searchable, online, watchable ->
        if (query.isBlank()) return@combine SearchResults(query)
        val watching = Search.find(query, home.watching) { it.title }
        val current = online.query == query.trim()
        // Already in order: the dock, then the most used.
        val apps = Search.find(query, home.apps.dock + home.apps.others) { it.label }
        val settings = Search.findSettings(query, searchable.settings.keys.toList()) { searchable.settings.getValue(it) }
        // Something part-watched goes back to where it was, so it isn't listed twice.
        val titles = online.titles.filter { title -> watching.none { Titles.sameName(it.title, title.name) } }
            .map { FoundTitle(it, it.details?.ages?.get(watchable.home), Titles.options(it, watchable), (online.searching || online.locating) && it.details == null) }
        val page = apps.map { Candidate(resultKey(it), Search.match(query, it.label)) } +
            settings.map { Candidate(resultKey(it), Search.matchSetting(query, it, searchable.settings.getValue(it))) } +
            watching.map { Candidate(resultKey(it), Search.match(query, it.title)) } +
            titles.map { Candidate(resultKey(it), Search.match(query, it.title.name), online = true) }
        SearchResults(
            query,
            apps,
            settings,
            watching,
            titles,
            searching = online.searching || !current,
            problem = online.problem.takeIf { current },
            searchIn = searchable.targets,
            exact = Search.exact(page),
            best = Search.best(page),
        )
    }.stateIn(scope, SharingStarted.Eagerly, SearchResults())

    fun type(text: String) {
        query.value = (query.value + text).trimStart()
    }

    fun delete() {
        query.value = query.value.dropLast(1)
    }

    private companion object {
        /** Long enough that typing a word isn't a search for each letter. */
        const val TYPING_PAUSE_MILLIS = 350L
    }
}
