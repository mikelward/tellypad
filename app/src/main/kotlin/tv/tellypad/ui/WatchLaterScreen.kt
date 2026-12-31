package tv.tellypad.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import tv.tellypad.R
import tv.tellypad.apps.Tellyport
import tv.tellypad.core.LaterItem
import tv.tellypad.core.PickKind
import tv.tellypad.core.TvApp
import tv.tellypad.core.UserProfile

/** Everything in Watch later, a row for each of [kinds]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WatchLaterScreen(
    kinds: List<Pair<PickKind?, List<LaterItem>>>,
    actions: LaterActions,
    labels: LaterLabels = LaterLabels(),
    regions: Map<String, List<Tellyport.Region>> = emptyMap(),
    apps: Map<String, TvApp> = emptyMap(),
    otherUserProfiles: List<UserProfile> = emptyList(),
) {
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    fun requester(key: String) = requesters.getOrPut(key) { FocusRequester() }
    var menuFor by remember { mutableStateOf<LaterItem?>(null) }
    var hasFocus by remember { mutableStateOf(false) }
    val all = remember(kinds) { kinds.flatMap { (_, items) -> items.map { it.focusKey } } }
    // Plain holder, not state: moving the selection needn't draw the page again.
    val selection = remember { arrayOfNulls<String>(1) }
    val place = remember { intArrayOf(0) }

    // Something is always selected: what was, or whatever took its place.
    LaunchedEffect(all, menuFor, hasFocus) {
        if (menuFor != null || hasFocus || all.isEmpty()) return@LaunchedEffect
        requester(selection[0]?.takeIf { it in all } ?: all[place[0].coerceAtMost(all.lastIndex)]).requestFocus()
    }

    Box(Modifier.fillMaxSize().onFocusChanged { hasFocus = it.hasFocus }) {
        val spec = with(LocalDensity.current) { remember { KeepClearOfEdges(44.dp.toPx()) } }
        CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = Overscan.Vertical)) {
                Text(
                    stringResource(R.string.watch_later),
                    fontSize = TextSize.Display,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = Overscan.Horizontal).semantics { heading() },
                )
                kinds.forEach { (kind, items) ->
                    key(kind) {
                        SectionHeading(stringResource(heading(kind)))
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Overscan.Horizontal),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items.forEach { item ->
                                key(item.focusKey) {
                                    LaterCard(
                                        item,
                                        labels,
                                        Modifier.focusRequester(requester(item.focusKey)),
                                        onLongClick = { menuFor = item },
                                        onFocus = {
                                            selection[0] = item.focusKey
                                            place[0] = all.indexOf(item.focusKey)
                                        },
                                    ) { actions.openLater(item) }
                                }
                            }
                        }
                    }
                }
            }
        }
        menuFor?.let { item ->
            LaterMenu(
                item,
                regions = item.packageName?.let(regions::get).orEmpty(),
                app = item.packageName?.let(apps::get),
                otherUserProfiles = otherUserProfiles,
                actions = actions,
                close = { menuFor = null },
            )
        }
    }
}

private fun heading(kind: PickKind?): Int = when (kind) {
    PickKind.VIDEO -> R.string.videos
    PickKind.SHOW -> R.string.shows
    PickKind.MOVIE -> R.string.films
    PickKind.ANYTHING, null -> R.string.other
}
