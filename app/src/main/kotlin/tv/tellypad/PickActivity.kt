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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import tv.tellypad.core.Pick
import tv.tellypad.core.PickKind
import tv.tellypad.core.Picks
import tv.tellypad.core.RegionBadgeStyle
import tv.tellypad.core.WatchLater
import tv.tellypad.data.LocalArt
import tv.tellypad.data.TitleSource
import tv.tellypad.ui.LocalAppArt
import tv.tellypad.ui.PickActions
import tv.tellypad.ui.PickScreen
import tv.tellypad.ui.TellypadTheme

/** Picks something to watch. */
class PickActivity : ComponentActivity(), PickActions {
    class Holder : ViewModel() {
        private var model: PickModel? = null
        fun model(create: (CoroutineScope) -> PickModel): PickModel =
            model ?: create(viewModelScope + Dispatchers.Default).also { model = it }
    }

    private val app get() = application as TellypadApp
    private val holder by viewModels<Holder>()
    private val model by lazy {
        val app = app
        val kind = PickKind.valueOf(requireNotNull(intent.getStringExtra(EXTRA_KIND)))
        holder.model { PickModel(kind, app::pickLineup, app::titlesIfOn, it) }
    }
    private var opening: Job? = null

    private val laterKeys by lazy {
        app.home.state.map { it.watchLater }.distinctUntilChanged()
            .map { items -> items.filterNot { it.done }.mapTo(HashSet()) { it.key } }
            .flowOn(Dispatchers.Default)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val saved by app.home.state.collectAsStateWithLifecycle(null)
            TellypadTheme(
                profileColorSlot = saved?.activeProfile?.colorSlot,
                lightTheme = saved?.activeProfile?.lightTheme == true,
            ) {
                CompositionLocalProvider(LocalAppArt provides app.appArt, LocalArt provides app.art) {
                    val state by model.state.collectAsStateWithLifecycle()
                    val later by laterKeys.collectAsStateWithLifecycle(emptySet())
                    PickScreen(state, this, later, saved?.regionBadgeStyle ?: RegionBadgeStyle.ICON)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.home.needed()
        lifecycleScope.launch { app.tellyport.prepare() }
    }

    override fun watch(pick: Pick) {
        if (opening?.isActive == true) return
        opening = lifecycleScope.launch {
            if (!app.openSaved(pick.item)) {
                Toast.makeText(this@PickActivity, getString(R.string.could_not_open, pick.item.title), Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun roll() = model.roll()

    override fun shorter() = model.shorter()

    override fun setLater(pick: Pick, later: Boolean) =
        if (later) app.home.watchLater(pick.item) else app.home.removeFromWatchLater(pick.item.key)

    override fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    companion object {
        private const val EXTRA_KIND = "kind"

        fun intent(context: Context, kind: PickKind): Intent = Intent(context, PickActivity::class.java).putExtra(EXTRA_KIND, kind.name)
    }
}

/** What's on Home to pick from, as it stands now. */
private suspend fun TellypadApp.pickLineup(): PickLineup {
    val shown = home.home.filterNotNull().first()
    val saved = home.state.first()
    val watchable = watchable.first()
    return PickLineup(
        own = Picks.own(
            watching = shown.watching,
            following = shown.following,
            videos = shown.youtubeUpdates,
            recommendations = recommendedOnHome(shown, saved, watchable, catalog.value).filterNot { WatchLater.key(it) in shown.laterKeys },
            later = shown.later,
            watchingIds = saved.watchingTmdbIds,
        ),
        watching = shown.watching,
        finishedMovies = saved.finished.filter { it.isMovie == true },
        saved = saved.watchLater,
        hiddenIds = saved.hiddenRecommendations,
        followedIds = saved.followedSeries.mapTo(HashSet()) { it.tmdbId },
        watchable = watchable,
        appNames = shown.apps.all.associate { it.packageName to it.label },
    )
}

/** Null if searching films and shows is off. Waits for the saved key when Tellypad has only just started. */
private suspend fun TellypadApp.titlesIfOn(): TitleSource? =
    if (home.state.first().canSearchTitles) titles.filterNotNull().first() else null
