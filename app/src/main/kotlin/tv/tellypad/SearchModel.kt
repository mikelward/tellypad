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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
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
) {
    /** More than one service has it, and all of them charge for it, so OK asks which to open. */
    val asksWhere: Boolean get() = options.none { it.included } && options.distinctBy { it.packageName }.size > 1
}

/** Why films and shows are missing from TMDB. */
enum class TitleProblem { UNREACHABLE, KEY_REFUSED }

/** Why personal library results are missing. */
enum class LibraryProblem { UNREACHABLE, TOKEN_REFUSED }

/** Why YouTube video results are missing. */
enum class YouTubeProblem { UNREACHABLE, KEY_REFUSED, QUOTA_EXCEEDED }

data class SearchResults(
    /** What these are the results for: a newer search may still be under way. */
    val query: String = "",
    val apps: List<TvApp> = emptyList(),
    val settings: List<TvSetting> = emptyList(),
    val watching: List<WatchItem> = emptyList(),
    val titles: List<FoundTitle> = emptyList(),
    val liveChannels: List<tv.tellypad.core.LiveChannel> = emptyList(),
    val youtubeVideos: List<tv.tellypad.core.YouTubeVideo> = emptyList(),
    val moreYouTubeVideos: List<tv.tellypad.core.YouTubeVideo> = emptyList(),
    /** Films and shows are still being looked for. */
    val searching: Boolean = false,
    val problem: TitleProblem? = null,
    val libraryProblem: LibraryProblem? = null,
    val youtubeProblem: YouTubeProblem? = null,
    val searchIn: List<SearchTarget> = emptyList(),
    /** The [resultKey] of what's called exactly what was searched for, if anything is. */
    val exact: Any? = null,
    /** The [resultKey] of the likeliest thing meant: [exact], or a film before an app that's only a near miss. */
    val best: Any? = null,
) {
    /** The [resultKey] of the first result on the page. */
    val first: Any? get() = (apps.firstOrNull() ?: settings.firstOrNull() ?: watching.firstOrNull() ?: titles.firstOrNull() ?: liveChannels.firstOrNull() ?: youtubeVideos.firstOrNull())?.let(::resultKey)
    val isEmpty get() = apps.isEmpty() && settings.isEmpty() && watching.isEmpty() && titles.isEmpty() && liveChannels.isEmpty() && youtubeVideos.isEmpty()
    val hasTmdbTitles get() = titles.any { it.title.details != null || it.title.id.startsWith("movie/") || it.title.id.startsWith("tv/") }
}

/** Tells a result apart from the others on the page, whichever section it's in. */
fun resultKey(result: Any): Any = when (result) {
    is TvApp -> result.packageName
    is WatchItem -> result.key
    is FoundTitle -> result.title.id
    is tv.tellypad.core.LiveChannel -> "live/${result.id}"
    is tv.tellypad.core.YouTubeVideo -> "yt/${result.id}"
    else -> result
}

/** One visit to the search page. [source] is null while TMDB search is off; [library] is null without a media server; [youtube] is null without a YouTube key. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchModel(
    home: Flow<HomeState?>,
    searchable: Flow<Searchable>,
    source: Flow<TitleSource?>,
    watchable: Flow<Watchable>,
    scope: CoroutineScope,
    library: Flow<tv.tellypad.data.LibrarySource?> = kotlinx.coroutines.flow.flowOf(null),
    sharedPrograms: Flow<List<tv.tellypad.core.SharedProgram>> = kotlinx.coroutines.flow.flowOf(emptyList()),
    liveChannels: Flow<List<tv.tellypad.core.LiveChannel>> = kotlinx.coroutines.flow.flowOf(emptyList()),
    youtube: Flow<tv.tellypad.data.YouTubeSource?> = kotlinx.coroutines.flow.flowOf(null),
) {
    val query = MutableStateFlow("")

    /** The last search that was spoken, which is finished as soon as it's heard. */
    private val heard = MutableStateFlow<String?>(null)

    private data class Online(
        val query: String,
        val titles: List<Title> = emptyList(),
        val library: List<tv.tellypad.core.LibraryItem> = emptyList(),
        val youtubeVideos: List<tv.tellypad.core.YouTubeVideo> = emptyList(),
        val searching: Boolean = false,
        val locating: Boolean = false,
        val problem: TitleProblem? = null,
        val libraryProblem: LibraryProblem? = null,
        val youtubeProblem: YouTubeProblem? = null,
        /** Something was found for [query] itself, rather than kept from the search before. */
        val fresh: Boolean = false,
    )

    private var last = emptyList<Title>()
    private var lastLibrary = emptyList<tv.tellypad.core.LibraryItem>()
    private var lastYouTube = emptyList<tv.tellypad.core.YouTubeVideo>()

    /** The films and shows last on the page, and the search whose own answers put them in order. */
    private var shown = emptyList<tv.tellypad.core.PersonalLibrary.MergedTitle>()
    private var orderedFor: String? = null

    /** The live channels last on the page, and the search they're for. */
    private var shownLive = emptyList<tv.tellypad.core.LiveChannel>()
    private var liveFor: String? = null

    private data class OnlineInputs(
        val query: String,
        val source: TitleSource?,
        val library: tv.tellypad.data.LibrarySource?,
        val youtube: tv.tellypad.data.YouTubeSource?,
    )

    private val online: Flow<Online> = combine(
        query.map { it.trim() }.distinctUntilChanged(),
        source,
        library,
        youtube,
        ::OnlineInputs,
    ).transformLatest { (query, source, lib, yt) ->
        if (query.isEmpty() || (source == null && lib == null && yt == null)) {
            last = emptyList()
            lastLibrary = emptyList()
            lastYouTube = emptyList()
            emit(Online(query))
        } else {
            emitAll(look(query, source, lib, yt))
        }
    }

    private fun look(
        query: String,
        source: TitleSource?,
        lib: tv.tellypad.data.LibrarySource?,
        yt: tv.tellypad.data.YouTubeSource?,
    ): Flow<Online> = channelFlow {
        val prevTitles = last.filter { Search.rank(query, it.name, allowFuzzy = false) != null }
        val prevLibrary = lastLibrary.filter { Search.rank(query, it.name, allowFuzzy = false) != null }
        val prevYouTube = lastYouTube.filter { Search.rank(query, it.title, allowFuzzy = false) != null }
        // What still fits stays up, so the row doesn't blink with each letter.
        send(Online(query, prevTitles, prevLibrary, prevYouTube, searching = true))
        delay(TYPING_PAUSE_MILLIS)

        val lock = Mutex()
        var tmdbDone = source == null
        var libDone = lib == null
        var ytDone = yt == null
        var tmdbTitles = if (source == null) emptyList() else prevTitles
        var libItems = if (lib == null) emptyList() else prevLibrary
        var ytVideos = if (yt == null) emptyList() else prevYouTube
        var locating = false
        var problem: TitleProblem? = null
        var libProblem: LibraryProblem? = null
        var ytProblem: YouTubeProblem? = null

        suspend fun publish() {
            val allDone = tmdbDone && libDone && ytDone
            val freshResults = (tmdbDone && tmdbTitles.isNotEmpty()) || (libDone && libItems.isNotEmpty()) || (ytDone && ytVideos.isNotEmpty())
            send(
                Online(
                    query = query,
                    titles = tmdbTitles,
                    library = libItems,
                    youtubeVideos = ytVideos,
                    searching = !allDone && !freshResults,
                    locating = locating,
                    problem = problem,
                    libraryProblem = libProblem,
                    youtubeProblem = ytProblem,
                    fresh = (tmdbDone && tmdbTitles.isNotEmpty()) || (libDone && libItems.isNotEmpty()),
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
                    publish()
                }
            }
        }
        if (yt != null) {
            launch {
                withTimeoutOrNull(YOUTUBE_PAUSE_MILLIS - TYPING_PAUSE_MILLIS) { heard.first { it == query } }
                val (found, error) = searchYouTube(yt, query)
                lock.withLock {
                    lastYouTube = found
                    ytVideos = found
                    ytProblem = error
                    ytDone = true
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

    private suspend fun searchYouTube(yt: tv.tellypad.data.YouTubeSource?, query: String): Pair<List<tv.tellypad.core.YouTubeVideo>, YouTubeProblem?> {
        if (yt == null) return emptyList<tv.tellypad.core.YouTubeVideo>() to null
        return try {
            yt.search(query) to null
        } catch (e: IOException) {
            TellypadLog.failure(e, "youtube: search failed")
            val problem = when (e) {
                is tv.tellypad.data.YouTubeQuotaExceededException -> YouTubeProblem.QUOTA_EXCEEDED
                is KeyRefusedException -> YouTubeProblem.KEY_REFUSED
                else -> YouTubeProblem.UNREACHABLE
            }
            emptyList<tv.tellypad.core.YouTubeVideo>() to problem
        }
    }

    /** Null if it can't be looked up: the title still shows, without where to watch it. */
    private suspend fun details(source: TitleSource, title: Title) = try {
        source.details(title.id)
    } catch (e: IOException) {
        TellypadLog.failure(e, "titles: couldn't look up a title")
        null
    }

    val results: StateFlow<SearchResults> = combine(
        query,
        home.filterNotNull(),
        combine(searchable, sharedPrograms, liveChannels) { s, p, l -> Triple(s, p, l) },
        online,
        watchable,
    ) { query, home, (searchable, catalog, live), online, watchable ->
        if (query.isBlank()) {
            shown = emptyList()
            orderedFor = null
            shownLive = emptyList()
            liveFor = null
            return@combine SearchResults(query)
        }
        val watching = Search.find(query, home.watching) { it.title }
        val current = online.query == query.trim()
        // Already in order: the dock, then the most used, then hidden apps ranked lower.
        val visibleApps = home.apps.dock + home.apps.others
        val hiddenPackages = home.apps.hidden.mapTo(HashSet()) { it.packageName }
        val apps = Search.findApps(query, visibleApps + home.apps.hidden, hidden = hiddenPackages)
        val settings = Search.findSettings(query, searchable.settings.keys.toList()) { searchable.settings.getValue(it) }
        val appLabels = (visibleApps + home.apps.hidden).associate { it.packageName to it.label }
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
        val allowedServicePackages = watchable.packages.values.toSet()
        val eligibleCatalog = catalog.filter { item ->
            item.packageName in appLabels &&
                (tv.tellypad.core.Services.forPackage(item.packageName) == null || item.packageName in allowedServicePackages) &&
                watching.none { Titles.sameName(it.title, item.title) }
        }
        val sharedItems = Search.find(query, eligibleCatalog) { it.title }
        // A program ending mustn't take away the channel that's selected.
        val matchedLive = tv.tellypad.core.LiveTv.holdStill(
            shownLive.takeIf { liveFor == query.trim() }.orEmpty(),
            tv.tellypad.core.LiveTv.find(query, live),
            live,
        )
        shownLive = matchedLive
        liveFor = query.trim()
        val merged = tv.tellypad.core.SharedCatalog.merge(
            sharedItems,
            tv.tellypad.core.PersonalLibrary.merge(libraryItems, onlineTitles, appLabels),
            appLabels,
            watchable.appRegions,
            allowedServicePackages = allowedServicePackages,
            currentCountry = watchable.activeCountry?.takeIf { it.isNotBlank() } ?: watchable.home,
            currentProfileId = watchable.activeProfileId?.takeIf { it.isNotBlank() },
            rank = watchable::rank,
        )
        // The first answer to a new search may put things in a new order. After that, nothing on the page moves.
        // Shared rows only lock the order when no online search is still running, so TMDB results aren't pushed behind them.
        val onlineFinished = current && !online.searching
        val firstAnswer = ((online.fresh && current) || (sharedItems.isNotEmpty() && onlineFinished)) && orderedFor != query.trim()
        shown = tv.tellypad.core.PersonalLibrary.holdStill(
            shown,
            merged,
            keepOrder = !firstAnswer,
        )
        if (firstAnswer) orderedFor = query.trim()
        val titles = shown.map { FoundTitle(it.title, it.age, it.options, it.locating) }
        val rankedYouTube = if (current) tv.tellypad.core.YouTubeVideos.rank(query, online.youtubeVideos) else tv.tellypad.core.RankedYouTubeVideos(emptyList())
        val youtubeVideos = rankedYouTube.visible
        val page = apps.map { app ->
            val match = Search.matchApp(query, app)?.let { m ->
                if (app.packageName in hiddenPackages && m == tv.tellypad.core.Match.PLAIN) tv.tellypad.core.Match.NEAR_MISS else m
            }
            Candidate(resultKey(app), match)
        } +
            settings.map { Candidate(resultKey(it), Search.matchSetting(query, it, searchable.settings.getValue(it))) } +
            watching.map { Candidate(resultKey(it), Search.match(query, it.title)) } +
            titles.map { Candidate(resultKey(it), Search.match(query, it.title.name), online = true) } +
            matchedLive.map { Candidate(resultKey(it), tv.tellypad.core.LiveTv.match(query, it)) } +
            youtubeVideos.map { Candidate(resultKey(it), Search.match(query, it.title), online = true) }
        SearchResults(
            query,
            apps,
            settings,
            watching,
            titles,
            liveChannels = matchedLive,
            youtubeVideos = youtubeVideos,
            moreYouTubeVideos = rankedYouTube.more,
            searching = online.searching || !current,
            problem = online.problem.takeIf { current },
            libraryProblem = online.libraryProblem.takeIf { current },
            youtubeProblem = online.youtubeProblem.takeIf { current },
            searchIn = searchable.targets,
            exact = Search.exact(page),
            best = Search.best(page),
        )
    }.stateIn(scope, SharingStarted.Eagerly, SearchResults())

    fun type(text: String) {
        query.value = (query.value + text).trimStart()
    }

    /** Searches for all of what a text field now has in it, instead of adding to the search. */
    fun edit(text: String) {
        query.value = text.trimStart()
    }

    /** Searches for something spoken. */
    fun hear(text: String) {
        heard.value = text.trim()
        query.value = text
    }

    fun delete() {
        query.value = query.value.dropLast(1)
    }

    private companion object {
        /** Long enough that typing a word isn't a search for each letter. */
        const val TYPING_PAUSE_MILLIS = 350L

        /**
         * Longer than moving between letters with a remote usually takes: YouTube allows only about 100
         * searches a day.
         */
        const val YOUTUBE_PAUSE_MILLIS = 2_000L
    }
}
