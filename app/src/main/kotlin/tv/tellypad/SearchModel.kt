package tv.tellypad

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

/** Why films and shows are missing from TMDB. */
enum class TitleProblem { UNREACHABLE, KEY_REFUSED }

/** Why personal library results are missing. */
enum class LibraryProblem { UNREACHABLE, TOKEN_REFUSED }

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
    val libraryProblem: LibraryProblem? = null,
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

/** One visit to the search page. [source] is null while TMDB search is off; [library] is null without a media server. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchModel(
    home: Flow<HomeState?>,
    searchable: Flow<Searchable>,
    source: Flow<TitleSource?>,
    watchable: Flow<Watchable>,
    scope: CoroutineScope,
    library: Flow<tv.tellypad.data.LibrarySource?> = kotlinx.coroutines.flow.flowOf(null),
) {
    val query = MutableStateFlow("")

    private data class Online(
        val query: String,
        val titles: List<Title> = emptyList(),
        val library: List<tv.tellypad.core.LibraryItem> = emptyList(),
        val searching: Boolean = false,
        val locating: Boolean = false,
        val problem: TitleProblem? = null,
        val libraryProblem: LibraryProblem? = null,
        /** True when TMDB titles were already shown before the personal library answered. */
        val libraryArrivedLate: Boolean = false,
        /** True when personal library titles were already shown before TMDB answered. */
        val libraryArrivedFirst: Boolean = false,
    )

    private var last = emptyList<Title>()
    private var lastLibrary = emptyList<tv.tellypad.core.LibraryItem>()
    private var lastLibraryArrivedFirst = false
    private var lastLibraryArrivedLate = false

    private val online: Flow<Online> = combine(query.map { it.trim() }.distinctUntilChanged(), source, library) { q, s, l -> Triple(q, s, l) }
        .transformLatest { (query, source, lib) ->
            if (query.isEmpty() || (source == null && lib == null)) {
                last = emptyList()
                lastLibrary = emptyList()
                lastLibraryArrivedFirst = false
                lastLibraryArrivedLate = false
                emit(Online(query))
            } else {
                emitAll(look(query, source, lib))
            }
        }

    private fun look(query: String, source: TitleSource?, lib: tv.tellypad.data.LibrarySource?): Flow<Online> = channelFlow {
        val prevTitles = last.filter { Search.rank(query, it.name, allowFuzzy = false) != null }
        val prevLibrary = lastLibrary.filter { Search.rank(query, it.name, allowFuzzy = false) != null }
        var tmdbShownBeforeLibrary = prevTitles.isNotEmpty() && lastLibraryArrivedLate
        var libraryShownBeforeTmdb = prevLibrary.isNotEmpty() && lastLibraryArrivedFirst
        // What still fits stays up, so the row doesn't blink with each letter.
        send(
            Online(
                query,
                prevTitles,
                prevLibrary,
                searching = true,
                libraryArrivedLate = tmdbShownBeforeLibrary && prevLibrary.isNotEmpty(),
                libraryArrivedFirst = libraryShownBeforeTmdb,
            ),
        )
        delay(TYPING_PAUSE_MILLIS)

        val lock = Mutex()
        var tmdbDone = source == null
        var libDone = lib == null
        var tmdbTitles = if (source == null) emptyList() else prevTitles
        var libItems = if (lib == null) emptyList() else prevLibrary
        var locating = false
        var problem: TitleProblem? = null
        var libProblem: LibraryProblem? = null

        suspend fun publish() {
            val bothDone = tmdbDone && libDone
            val freshResults = (tmdbDone && tmdbTitles.isNotEmpty()) || (libDone && libItems.isNotEmpty())
            val arrivedLate = tmdbShownBeforeLibrary && libItems.isNotEmpty()
            lastLibraryArrivedFirst = libraryShownBeforeTmdb
            lastLibraryArrivedLate = arrivedLate
            send(
                Online(
                    query = query,
                    titles = tmdbTitles,
                    library = libItems,
                    searching = !bothDone && !freshResults,
                    locating = locating,
                    problem = problem,
                    libraryProblem = libProblem,
                    libraryArrivedLate = arrivedLate,
                    libraryArrivedFirst = libraryShownBeforeTmdb,
                ),
            )
        }

        if (source != null) {
            launch {
                val (found, tmdbProblem) = searchTmdb(source, query)
                lock.withLock {
                    last = found
                    tmdbTitles = found
                    problem = tmdbProblem
                    tmdbDone = true
                    locating = found.isNotEmpty()
                    if (!libDone && found.isNotEmpty() && libItems.isEmpty()) {
                        tmdbShownBeforeLibrary = true
                    }
                    publish()
                }
                if (found.isNotEmpty()) {
                    val detailed = coroutineScope { found.map { async { it.copy(details = details(source, it)) } }.awaitAll() }
                    lock.withLock {
                        last = detailed
                        tmdbTitles = detailed
                        locating = false
                        publish()
                    }
                }
            }
        }
        if (lib != null) {
            launch {
                val (found, error) = searchLibrary(lib, query)
                lock.withLock {
                    lastLibrary = found
                    libItems = found
                    libProblem = error
                    libDone = true
                    if (!tmdbDone && found.isNotEmpty()) {
                        libraryShownBeforeTmdb = true
                    }
                    publish()
                }
            }
        }
    }

    private suspend fun searchTmdb(source: TitleSource?, query: String): Pair<List<Title>, TitleProblem?> {
        if (source == null) return emptyList<Title>() to null
        return try {
            source.search(query) to null
        } catch (e: IOException) {
            TellypadLog.failure(e, "titles: search failed")
            emptyList<Title>() to if (e is KeyRefusedException) TitleProblem.KEY_REFUSED else TitleProblem.UNREACHABLE
        }
    }

    private suspend fun searchLibrary(lib: tv.tellypad.data.LibrarySource?, query: String): Pair<List<tv.tellypad.core.LibraryItem>, LibraryProblem?> {
        if (lib == null) return emptyList<tv.tellypad.core.LibraryItem>() to null
        return try {
            lib.search(query) to null
        } catch (e: IOException) {
            TellypadLog.failure(e, "library: search failed")
            emptyList<tv.tellypad.core.LibraryItem>() to if (e is tv.tellypad.data.LibraryTokenRefusedException) LibraryProblem.TOKEN_REFUSED else LibraryProblem.UNREACHABLE
        }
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
        val appLabels = (home.apps.dock + home.apps.others).associate { it.packageName to it.label }
        // Something part-watched goes back to where it was, so it isn't listed twice.
        val onlineTitles = online.titles.filter { title -> watching.none { Titles.sameName(it.title, title.name) } }
            .map {
                tv.tellypad.core.PersonalLibrary.MergedTitle(
                    it,
                    it.details?.ages?.get(watchable.home),
                    Titles.options(it, watchable),
                    (online.searching || online.locating) && it.details == null,
                )
            }
        val libraryItems = online.library.filter { item -> watching.none { Titles.sameName(it.title, item.name) } }
        val titles = tv.tellypad.core.PersonalLibrary.merge(
            libraryItems,
            onlineTitles,
            appLabels,
            preserveOrder = online.libraryArrivedLate,
            keepLibraryId = online.libraryArrivedFirst,
        ).map { FoundTitle(it.title, it.age, it.options, it.locating) }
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
            libraryProblem = online.libraryProblem.takeIf { current },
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
