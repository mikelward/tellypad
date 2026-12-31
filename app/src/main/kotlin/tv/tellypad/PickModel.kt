package tv.tellypad

import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tv.tellypad.core.LaterItem
import tv.tellypad.core.Pick
import tv.tellypad.core.PickKind
import tv.tellypad.core.Picks
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.Title
import tv.tellypad.core.WatchItem
import tv.tellypad.core.Watchable
import tv.tellypad.data.KeyRefusedException
import tv.tellypad.data.TitleSource
import java.io.IOException
import kotlin.random.Random

/** What **Pick for me** picks from, as it stood when it came up. */
data class PickLineup(
    /** The user's own lists. */
    val own: List<Pick> = emptyList(),
    /** What's in Continue watching, which is never picked. */
    val watching: List<WatchItem> = emptyList(),
    /** Everything saved for later, started or not. */
    val saved: List<LaterItem> = emptyList(),
    val hiddenIds: Set<String> = emptySet(),
    val followedIds: Set<String> = emptySet(),
    val watchable: Watchable = Watchable(home = ""),
    val appNames: Map<String, String> = emptyMap(),
)

/** Why the pick on screen is still the last one. */
enum class PickNotice { NOTHING_SHORTER, NOTHING_ELSE, UNREACHABLE, KEY_REFUSED }

/** Why there's no pick at all. */
enum class PickProblem { NOTHING, UNREACHABLE, KEY_REFUSED }

data class PickUiState(
    /** Stays on screen until there's another. */
    val pick: Pick? = null,
    /** The app that opens it. */
    val appName: String? = null,
    val looking: Boolean = true,
    val notice: PickNotice? = null,
    val problem: PickProblem? = null,
)

/** Picks something of one [kind] to watch: from the user's own lists first, then well-rated titles on their services. */
class PickModel(
    private val kind: PickKind,
    private val readLineup: suspend () -> PickLineup,
    /** Null while searching films and shows is off. */
    private val titles: suspend () -> TitleSource?,
    private val scope: CoroutineScope,
    private val random: Random = Random.Default,
) {
    /** The well-rated films, or else shows, on the user's services in one country. */
    private class Shelf(val services: Set<String>, val country: String, val isMovie: Boolean) {
        /** Null until the first page is in. */
        var pages: Int? = null
        val read = mutableSetOf<Int>()
        val hasMore: Boolean get() = pages.let { it == null || read.size < it }
    }

    private val _state = MutableStateFlow(PickUiState())
    val state: StateFlow<PickUiState> = _state

    // Only [rolling] touches these, and there's only ever one of it.
    private var lineup: PickLineup? = null
    private val own = ArrayDeque<Pick>()
    private var shelves = emptyList<Shelf>()
    private val offered = mutableSetOf<String>()
    private val pool = ArrayDeque<Title>()
    private val ready = ArrayDeque<Pick>()
    private var failure: IOException? = null

    /** Picks take less than this, once the user has asked for something shorter. */
    private var limit: Int? = null

    private var rolling: Job? = null
    private var describing: Job? = null

    init {
        roll()
    }

    /** Picks something else. */
    fun roll() = pick(shorter = false)

    /** Picks something that takes less time than what's on screen. So do later rolls. */
    fun shorter() = pick(shorter = true)

    private fun pick(shorter: Boolean) {
        if (rolling?.isActive == true) return
        _state.update { it.copy(looking = true, notice = null, problem = null) }
        rolling = scope.launch { find(shorter) }
    }

    private suspend fun find(shorter: Boolean) {
        val current = _state.value.pick
        failure = null
        // With nothing found, there may be something by now.
        val lineup = lineup?.takeIf { current != null } ?: readLineup().also(::start)
        val limit = if (shorter) current?.minutes else limit
        var next = nextOwn(lineup, limit) ?: nextFromServices(lineup, limit)
        if (next == null && !shorter) {
            // They've all been picked: go round again.
            refillOwn(lineup, except = current)
            restartServices(except = current)
            next = nextOwn(lineup, limit) ?: nextFromServices(lineup, limit)
        }
        if (next != null) this.limit = limit
        TellypadLog.event(
            "pick: %s %s, shorter %s, from %s",
            safe(kind.name), safe(if (next == null) "found nothing" else "found one"), safe(limit != null), safe(next?.source?.name),
        )
        val problem = when (failure) {
            null -> null
            is KeyRefusedException -> PickProblem.KEY_REFUSED
            else -> PickProblem.UNREACHABLE
        }
        _state.value = when {
            next != null -> PickUiState(next, appName(next, lineup), looking = false, notice = problem?.notice())
            current != null -> _state.value.copy(
                looking = false,
                notice = problem?.notice() ?: if (shorter) PickNotice.NOTHING_SHORTER else PickNotice.NOTHING_ELSE,
            )
            else -> PickUiState(looking = false, problem = problem ?: PickProblem.NOTHING)
        }
        if (next != null) describe(next, lineup)
    }

    private fun PickProblem.notice() = if (this == PickProblem.KEY_REFUSED) PickNotice.KEY_REFUSED else PickNotice.UNREACHABLE

    private fun appName(pick: Pick, lineup: PickLineup): String? =
        pick.item.serviceName?.ifBlank { null } ?: pick.item.packageName?.let(lineup.appNames::get)

    private fun start(lineup: PickLineup) {
        refillOwn(lineup, except = null)
        pool.clear()
        ready.clear()
        offered.clear()
        shelves = if (kind == PickKind.VIDEO) {
            emptyList()
        } else {
            Picks.servicesByCountry(lineup.watchable).flatMap { (country, services) ->
                listOf(true, false)
                    .filter { isMovie -> kind == PickKind.ANYTHING || isMovie == (kind == PickKind.MOVIE) }
                    .map { isMovie -> Shelf(services, country, isMovie) }
            }
        }
        this.lineup = lineup
    }

    private fun refillOwn(lineup: PickLineup, except: Pick?) {
        own.clear()
        own += lineup.own.filter { it.isKind(kind) && it.item.key != except?.item?.key }.shuffled(random)
    }

    /** Offers what's on the services again, once there's none left that hasn't been. */
    private fun restartServices(except: Pick?) {
        if (pool.isNotEmpty() || shelves.any { it.hasMore }) return
        ready.clear()
        offered.clear()
        except?.tmdbId?.let(offered::add)
        shelves.forEach { it.read.clear() }
    }

    private suspend fun nextOwn(lineup: PickLineup, limit: Int?): Pick? {
        val passed = mutableListOf<Pick>()
        var lookedUp = 0
        while (own.isNotEmpty() && lookedUp < MAX_LOOKUPS) {
            // With no limit, one there's an app for can show before it's looked up.
            if (limit == null && !own.first().needsService) return own.removeFirst()
            val batch = List(minOf(own.size, if (limit == null) 1 else LOOKUPS_AT_ONCE)) { own.removeFirst() }
            lookedUp += batch.count { needsDetails(it) }
            val found = lookUp(batch, lineup)
            val next = found.firstOrNull { it.isShorterThan(limit) }
            if (next != null) {
                found.filter { it !== next && it.isShorterThan(limit) }.asReversed().forEach(own::addFirst)
                return next
            }
            passed += found
        }
        // Too long this time, but there's nothing else to go on to.
        own += passed
        return null
    }

    private suspend fun nextFromServices(lineup: PickLineup, limit: Int?): Pick? {
        if (shelves.isEmpty()) return null
        val source = titles() ?: return null
        val passed = mutableListOf<Pick>()
        var lookedUp = 0
        var refills = 0
        while (true) {
            while (ready.isNotEmpty()) {
                val next = ready.removeFirst()
                if (next.isShorterThan(limit)) return next
                passed += next
            }
            if (lookedUp >= MAX_LOOKUPS) break
            if (pool.isEmpty()) {
                if (refills++ >= MAX_REFILLS || !refill(source, lineup)) break
                continue
            }
            val batch = List(minOf(pool.size, if (limit == null) FEW_LOOKUPS else LOOKUPS_AT_ONCE)) { pool.removeFirst() }
            lookedUp += batch.size
            val before = failure
            ready += lookUp(batch.map(Picks::fromServices), lineup)
            if (failure !== before && ready.isEmpty()) {
                // Can't be reached: they're still worth trying next time.
                pool += batch
                break
            }
        }
        ready += passed
        return null
    }

    private fun needsDetails(pick: Pick) = pick.tmdbId != null && (pick.needsService || pick.minutes == null)

    /** [picks] with their lengths, and an app to open each, less those with none. */
    private suspend fun lookUp(picks: List<Pick>, lineup: PickLineup): List<Pick> = coroutineScope {
        val source = if (picks.any(::needsDetails)) titles() else null
        val answers = picks.map { pick ->
            async {
                val id = pick.tmdbId
                if (source == null || id == null || !needsDetails(pick)) return@async pick.takeUnless { it.needsService } to null
                try {
                    Picks.withDetails(pick, source.details(id), lineup.watchable) to null
                } catch (e: IOException) {
                    TellypadLog.failure(e, "pick: couldn't look up a title")
                    pick.takeUnless { it.needsService } to e
                }
            }
        }.awaitAll()
        answers.firstNotNullOfOrNull { it.second }?.let { failure = it }
        answers.mapNotNull { it.first }
    }

    /** Gets another page of films and one of shows. False if there are no more, or none could be read. */
    private suspend fun refill(source: TitleSource, lineup: PickLineup): Boolean = coroutineScope {
        val next = shelves.filter { it.hasMore }.groupBy { it.isMovie }.values.map { it.random(random) }
        val pages = next.map { shelf ->
            async {
                try {
                    readPage(source, shelf, lineup) to null
                } catch (e: IOException) {
                    TellypadLog.failure(e, "pick: couldn't read a page of titles")
                    null to e
                }
            }
        }.awaitAll()
        pages.firstNotNullOfOrNull { it.second }?.let { failure = it }
        val found = pages.mapNotNull { it.first }.flatten().filter { offered.add(it.id) }
        pool += Picks.unseen(found, lineup.own, lineup.watching, lineup.saved, lineup.hiddenIds, lineup.followedIds).shuffled(random)
        pages.any { it.first != null }
    }

    /** A page at random, so it isn't the same favorites every time. */
    private suspend fun readPage(source: TitleSource, shelf: Shelf, lineup: PickLineup): List<Title> {
        val watchable = lineup.watchable
        suspend fun read(page: Int) =
            source.wellRated(shelf.services, shelf.country, watchable.plans, watchable.channels, shelf.isMovie, page)
        val known = shelf.pages
        val first = if (known == null) read(1) else null
        val pages = known ?: first!!.pages.coerceIn(0, MAX_PAGES).also { shelf.pages = it }
        val page = (1..pages).filter { it !in shelf.read }.randomOrNull(random) ?: return emptyList()
        val titles = if (page == 1 && first != null) first.titles else read(page).titles
        shelf.read += page
        return titles
    }

    /** Fills in what [pick] is about and how long it is, once it's on screen. */
    private fun describe(pick: Pick, lineup: PickLineup) {
        describing?.cancel()
        val id = pick.tmdbId?.takeIf { pick.minutes == null || pick.overview == null } ?: return
        describing = scope.launch {
            val source = titles() ?: return@launch
            val described = try {
                Picks.withDetails(pick, source.details(id), lineup.watchable)
            } catch (e: IOException) {
                TellypadLog.failure(e, "pick: couldn't look up what's on screen")
                null
            } ?: return@launch
            _state.update { if (it.pick === pick) it.copy(pick = described) else it }
        }
    }

    private companion object {
        /** TMDB takes about 40 requests a second. */
        const val MAX_LOOKUPS = 40
        const val LOOKUPS_AT_ONCE = 8
        const val FEW_LOOKUPS = 4
        const val MAX_REFILLS = 6

        /** TMDB answers no further than this. */
        const val MAX_PAGES = 500
    }
}
