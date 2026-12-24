package tv.tellypad

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import tv.tellypad.apps.SearchTarget
import tv.tellypad.core.Search
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.core.WatchItem

/** What's known on this TV that search can look through. */
data class Searchable(val settings: Map<TvSetting, String> = emptyMap(), val targets: List<SearchTarget> = emptyList())

data class SearchResults(
    /** What these are the results for: a newer search may still be under way. */
    val query: String = "",
    val apps: List<TvApp> = emptyList(),
    val settings: List<TvSetting> = emptyList(),
    val watching: List<WatchItem> = emptyList(),
    val searchIn: List<SearchTarget> = emptyList(),
) {
    val isEmpty get() = apps.isEmpty() && settings.isEmpty() && watching.isEmpty()
}

/** One visit to the search page. */
class SearchModel(home: Flow<HomeState?>, searchable: Flow<Searchable>, scope: CoroutineScope) {
    val query = MutableStateFlow("")

    val results: StateFlow<SearchResults> = combine(query, home.filterNotNull(), searchable) { query, home, searchable ->
        if (query.isBlank()) return@combine SearchResults(query)
        SearchResults(
            query,
            // Already in order: the dock, then the most used.
            Search.find(query, home.apps.dock + home.apps.others) { it.label },
            Search.findSettings(query, searchable.settings.keys.toList()) { searchable.settings.getValue(it) },
            Search.find(query, home.watching) { it.title },
            searchable.targets,
        )
    }.stateIn(scope, SharingStarted.Eagerly, SearchResults())

    fun type(text: String) {
        query.value = (query.value + text).trimStart()
    }

    fun delete() {
        query.value = query.value.dropLast(1)
    }
}
