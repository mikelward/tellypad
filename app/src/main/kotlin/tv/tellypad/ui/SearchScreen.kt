package tv.tellypad.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tv.tellypad.R
import tv.tellypad.SearchResults
import tv.tellypad.apps.SearchTarget
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.core.WatchItem

interface SearchActions {
    fun type(text: String)
    fun delete()
    fun listen()
    fun open(app: TvApp)
    fun open(setting: TvSetting)
    fun resume(item: WatchItem)
    fun searchIn(target: SearchTarget)
    fun close()
}

/** Where the user is up to in saying something. */
enum class Listening {
    /** Typing, or looking at results. */
    NO,
    YES,

    /** Something was heard: go to the best result once [SearchResults] has caught up with it. */
    HEARD,

    /** Nothing was understood: back to typing. */
    NOTHING_HEARD,
}

private val ResultTile = Modifier.size(width = 134.dp, height = 60.dp)
private val ResultGap = 12.dp

/**
 * One page for typing and speaking. The keyboard is there until the selection moves up into the
 * results, and comes back with Back.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SearchScreen(
    query: String,
    results: SearchResults,
    listening: Listening,
    settingNames: Map<TvSetting, String>,
    appNames: Map<String, String>,
    actions: SearchActions,
) {
    var typing by remember { mutableStateOf(listening == Listening.NO) }
    var hasFocus by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val firstResult = remember { FocusRequester() }
    val selectedKey = remember { FocusRequester() }
    val hasResults = !results.isEmpty || results.searchIn.isNotEmpty()
    // With nothing found, what's left is to look elsewhere.
    val showSearchIn = results.searchIn.isNotEmpty() && (!typing || results.isEmpty)

    // Once per thing said: results can change again after the selection has moved on.
    var landed by remember(listening) { mutableStateOf(false) }

    LaunchedEffect(listening, results) {
        when (listening) {
            Listening.NO -> Unit
            Listening.YES -> {
                typing = false
                field.requestFocus()
            }
            Listening.HEARD -> if (!landed && results.query == query) {
                landed = true
                if (hasResults) firstResult.requestFocus() else typing = true
            }
            Listening.NOTHING_HEARD -> typing = true
        }
    }
    LaunchedEffect(typing) { if (typing) selectedKey.requestFocus() }
    // A result that was selected can go when the TV's apps change.
    LaunchedEffect(hasFocus, results) {
        if (!hasFocus && listening == Listening.NO) (if (typing) selectedKey else if (hasResults) firstResult else field).requestFocus()
    }
    BackHandler { if (typing) actions.close() else typing = true }

    val spec = with(LocalDensity.current) { remember { KeepClearOfEdges(48.dp.toPx()) } }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
        Column(Modifier.fillMaxSize().onFocusChanged { hasFocus = it.hasFocus }) {
            SearchField(query, listening, Modifier.padding(start = Overscan.Horizontal, end = Overscan.Horizontal, top = Overscan.Vertical).focusRequester(field), actions::listen)
            Column(
                Modifier
                    .weight(1f)
                    .onFocusChanged { if (it.hasFocus) typing = false }
                    .focusGroup()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = Overscan.Vertical),
            ) {
                // The first thing on the page is where Up from the keyboard goes.
                var first: FocusRequester? = firstResult
                fun Modifier.firstOnPage(): Modifier = first?.let { first = null; focusRequester(it) } ?: this

                if (results.apps.isNotEmpty() || results.settings.isNotEmpty()) {
                    ResultRow(Modifier.padding(top = 16.dp)) {
                        results.apps.forEach { app ->
                            key(app.packageName) { AppTile(app, ResultTile.firstOnPage()) { actions.open(app) } }
                        }
                        results.settings.forEach { setting ->
                            key(setting) { SettingTile(settingNames[setting].orEmpty(), ResultTile.firstOnPage(), stringResource(R.string.setting)) { actions.open(setting) } }
                        }
                    }
                }
                if (results.watching.isNotEmpty()) {
                    SectionHeading(stringResource(R.string.continue_watching))
                    ResultRow {
                        results.watching.forEach { item ->
                            key(item.key) {
                                WatchCard(item, appNames[item.packageName].orEmpty(), Modifier.firstOnPage()) { actions.resume(item) }
                            }
                        }
                    }
                }
                if (showSearchIn) {
                    SectionHeading(stringResource(R.string.search_in))
                    ResultRow {
                        results.searchIn.forEach { target ->
                            key(target.packageName) { Pill(target.label, Modifier.firstOnPage()) { actions.searchIn(target) } }
                        }
                    }
                }
            }
            if (typing) Keyboard(selectedKey, if (hasResults) firstResult else field, actions::type, actions::delete)
        }
    }
}

@Composable
private fun ResultRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Overscan.Horizontal),
        horizontalArrangement = Arrangement.spacedBy(ResultGap),
        content = content,
    )
}

/** What's being searched for. OK on it listens. */
@Composable
private fun SearchField(query: String, listening: Listening, modifier: Modifier, onListen: () -> Unit) {
    val speak = stringResource(R.string.search_by_voice)
    Row(
        modifier
            .fillMaxWidth()
            .height(TopBarHeight)
            .selectable(TopBarHeight / 2, onClick = onListen)
            .semantics { contentDescription = speak }
            .background(TellypadColors.Surface, RoundedCornerShape(TopBarHeight / 2))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_mic),
            contentDescription = null,
            Modifier.padding(end = 6.dp).size(18.dp),
            tint = if (listening == Listening.YES) TellypadColors.Accent else TellypadColors.Text,
        )
        val hint = hint(listening)
        if (query.isEmpty()) {
            Text(stringResource(hint), fontSize = TextSize.Title, color = TellypadColors.TextSecondary)
        } else {
            Text(query, fontSize = TextSize.Display, maxLines = 1, overflow = TextOverflow.StartEllipsis, modifier = Modifier.weight(1f, fill = false))
            Box(Modifier.width(2.dp).height(24.dp).background(TellypadColors.Accent))
        }
    }
}

@StringRes
private fun hint(listening: Listening) = when (listening) {
    Listening.YES -> R.string.listening
    Listening.NOTHING_HEARD -> R.string.nothing_heard
    else -> R.string.search_hint
}

@Composable
fun Pill(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(38.dp)
            .selectable(19.dp, onClick = onClick)
            .background(TellypadColors.Surface, RoundedCornerShape(19.dp))
            .padding(horizontal = 17.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, fontSize = TextSize.Heading, maxLines = 1) }
}
