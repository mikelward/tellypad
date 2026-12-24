package tv.tellypad

import androidx.datastore.core.DataStore
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tv.tellypad.core.Home
import tv.tellypad.core.HomeApps
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.TvApp
import tv.tellypad.core.Usage
import tv.tellypad.data.SavedState
import java.io.IOException

/** What Home shows and the changes it makes. Lives as long as the process, like the launcher itself. */
class HomeModel(
    private val saved: DataStore<SavedState>,
    installedApps: Flow<List<TvApp>>,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /**
     * The opens the order is worked out from, taken when Home comes up. Counting an app as it's
     * opened would shuffle the tiles while the user is still looking at them.
     */
    private val ranking = MutableStateFlow<Pair<Map<String, Usage>, Long>?>(null)

    /** Failing storage reads as nothing saved, so the apps and settings stay in reach. */
    private val state: Flow<SavedState> = saved.data.catch { e ->
        if (e !is IOException) throw e
        TellypadLog.failure(e, "home: couldn't read what was saved")
        emit(SavedState())
    }

    private val apps: Flow<List<TvApp>> = installedApps
        .onEach { apps -> update("the app list") { if (it.apps == apps) it else it.copy(apps = apps) } }
        .onStart { emit(state.first().apps) }

    /** Null until the saved state is read. */
    val home: StateFlow<HomeApps?> = combine(apps, state.map { it.dock }.distinctUntilChanged(), ranking) { apps, dock, ranking ->
        val (usage, at) = ranking ?: return@combine null
        Home.arrange(apps, dock, usage, at)
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** Home came up: put the apps in order of use as of now. */
    fun shown() {
        scope.launch { ranking.value = state.first().usage to now() }
    }

    fun opened(packageName: String) {
        val at = now()
        scope.launch {
            update("an app being opened") {
                it.copy(usage = it.usage + (packageName to (it.usage[packageName] ?: Usage(0.0, at)).opened(at)))
            }
        }
    }

    /** False if the dock is full. */
    fun addToDock(packageName: String): Boolean {
        val home = home.value ?: return false
        if (home.dock.size >= Home.DOCK_SIZE) return false
        changeDock { dock, shown -> Home.addToDock(dock, shown, packageName) ?: dock }
        return true
    }

    fun removeFromDock(packageName: String) = changeDock { dock, _ -> dock - packageName }

    /** Moves an app along the dock: -1 is left, 1 right. */
    fun moveInDock(packageName: String, by: Int) =
        changeDock { dock, shown -> Home.moveInDock(dock, shown, packageName, by) }

    private fun changeDock(change: (dock: List<String>, shown: Set<String>) -> List<String>) {
        val home = home.value ?: return
        val shown = (home.dock + home.others).mapTo(HashSet()) { it.packageName }
        scope.launch {
            update("the dock") { it.copy(dock = change(it.dock ?: Home.defaultDock(shown), shown)) }
        }
    }

    private suspend fun update(what: String, change: (SavedState) -> SavedState) {
        try {
            saved.updateData { change(it) }
        } catch (e: IOException) {
            // Full or failing storage: Home keeps working, and this change is lost.
            TellypadLog.failure(e, "home: couldn't save %s", safe(what))
        }
    }
}
