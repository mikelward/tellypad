package tv.tellypad.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tv.tellypad.PickNotice
import tv.tellypad.PickProblem
import tv.tellypad.PickUiState
import tv.tellypad.R
import tv.tellypad.core.Pick
import tv.tellypad.core.PickKind
import tv.tellypad.core.PickSource
import tv.tellypad.core.RegionBadgeStyle
import tv.tellypad.data.LocalArt

interface PickActions {
    fun watch(pick: Pick)
    fun roll()
    fun shorter()
    fun setLater(pick: Pick, later: Boolean)
    fun openSettings()
}

internal val PickKind.label: Int
    @StringRes get() = when (this) {
        PickKind.ANYTHING -> R.string.pick_anything
        PickKind.VIDEO -> R.string.pick_video
        PickKind.SHOW -> R.string.pick_show
        PickKind.MOVIE -> R.string.pick_movie
    }

/** One thing to watch, and what to do about it. Everything has its place from the start, so nothing moves as it's filled in. */
@Composable
fun PickScreen(
    state: PickUiState,
    actions: PickActions,
    laterKeys: Set<String> = emptySet(),
    regionBadgeStyle: RegionBadgeStyle = RegionBadgeStyle.ICON,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = Overscan.Horizontal, vertical = Overscan.Vertical)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(R.drawable.ic_casino), contentDescription = null, Modifier.size(24.dp), tint = TellypadColors.Accent)
            Text(
                stringResource(R.string.pick_for_me),
                fontSize = TextSize.Display,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (state.pick?.tmdbId != null) {
                Text(stringResource(R.string.titles_credit), fontSize = TextSize.Badge, color = TellypadColors.TextSecondary)
            }
        }
        if (state.problem != null) {
            Problem(state.problem, actions)
        } else {
            Chosen(state, actions, laterKeys, regionBadgeStyle)
        }
    }
}

@Composable
private fun Chosen(state: PickUiState, actions: PickActions, laterKeys: Set<String>, regionBadgeStyle: RegionBadgeStyle) {
    val pick = state.pick
    val watch = remember { FocusRequester() }
    LaunchedEffect(Unit) { watch.requestFocus() }
    Row(Modifier.fillMaxWidth().padding(top = 24.dp).height(ArtHeight), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Art(pick)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                pick?.item?.title ?: stringResource(R.string.picking),
                fontSize = TextSize.Display,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (pick != null) {
                Text(about(pick, state.appName, regionBadgeStyle), fontSize = TextSize.Body, color = TellypadColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(why(pick), fontSize = TextSize.Body, color = TellypadColors.Accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                pick.overview?.let { Text(it, fontSize = TextSize.Body, maxLines = 5, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
    Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PickButton(R.string.watch, Modifier.focusRequester(watch)) { pick?.let(actions::watch) }
        PickButton(R.string.roll_again, onClick = actions::roll)
        val saved = pick != null && pick.item.key in laterKeys
        PickButton(if (saved) R.string.remove_from_watch_later else R.string.watch_later) { pick?.let { actions.setLater(it, !saved) } }
        // Last, as how long it is may come later.
        if (pick?.minutes != null) PickButton(R.string.something_shorter, onClick = actions::shorter)
    }
    val note = when {
        state.looking && pick != null -> R.string.picking
        else -> when (state.notice) {
            PickNotice.NOTHING_SHORTER -> R.string.nothing_shorter
            PickNotice.NOTHING_ELSE -> R.string.nothing_else
            PickNotice.UNREACHABLE -> R.string.titles_unreachable
            PickNotice.KEY_REFUSED -> R.string.key_refused
            null -> null
        }
    }
    if (note != null) {
        Text(
            stringResource(note),
            fontSize = TextSize.Body,
            color = TellypadColors.TextSecondary,
            modifier = Modifier.padding(top = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun Art(pick: Pick?) {
    val art = LocalArt.current
    val appArt = LocalAppArt.current
    val url = pick?.item?.art
    val packageName = pick?.item?.packageName
    val known = url?.let { art.cachedLarge(it) ?: art.cached(it) }
    val picture by produceState(known, url, packageName) {
        value = known
        value = url?.let { art.loadLarge(it) }
            ?: packageName?.let { appArt.load(it) }?.takeIf { it.fillsTile }?.image
    }
    Box(
        Modifier
            .size(ArtWidth, ArtHeight)
            .clip(RoundedCornerShape(TileCorner))
            .background(TellypadColors.Surface),
    ) {
        picture?.let { Image(it, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

/** Such as `S2 E4 · Netflix 🇬🇧 · 2024 · 1 hr 35 min`, less whatever isn't known. */
@Composable
private fun about(pick: Pick, appName: String?, regionBadgeStyle: RegionBadgeStyle): String {
    val item = pick.item
    val region = if (item.regionName != null || item.regionIcon != null) {
        tv.tellypad.core.formatRegionBadge(item.regionIcon, item.regionCountry, item.regionName, regionBadgeStyle)
    } else {
        null
    }
    val length = pick.minutes?.let {
        when {
            pick.isTimeLeft -> timeLeft(it)
            pick.kind == PickKind.SHOW && item.watching == null -> stringResource(R.string.per_episode, length(it))
            else -> length(it)
        }
    }
    return listOfNotNull(item.detail, listOfNotNull(appName, region).joinToString(" "), pick.year, length)
        .filter { it.isNotBlank() }.joinToString(" · ")
}

@Composable
private fun why(pick: Pick): String = when (pick.source) {
    PickSource.CONTINUE_WATCHING -> stringResource(R.string.pick_from, stringResource(R.string.continue_watching))
    PickSource.UP_NEXT -> stringResource(R.string.pick_from, stringResource(R.string.up_next))
    PickSource.WATCH_LATER -> stringResource(R.string.pick_from, stringResource(R.string.watch_later))
    PickSource.SERVICES -> stringResource(R.string.pick_well_rated)
}

@Composable
private fun Problem(problem: PickProblem, actions: PickActions) {
    val button = remember { FocusRequester() }
    LaunchedEffect(problem) { button.requestFocus() }
    Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.Start) {
        Text(
            stringResource(
                when (problem) {
                    PickProblem.NOTHING -> R.string.nothing_to_pick
                    PickProblem.UNREACHABLE -> R.string.titles_unreachable
                    PickProblem.KEY_REFUSED -> R.string.key_refused
                },
            ),
            fontSize = TextSize.Title,
        )
        if (problem == PickProblem.KEY_REFUSED) {
            PickButton(R.string.tellypad_settings, Modifier.focusRequester(button), actions::openSettings)
        } else {
            PickButton(R.string.try_again, Modifier.focusRequester(button), actions::roll)
        }
    }
}

@Composable
private fun PickButton(@StringRes label: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(
        stringResource(label),
        fontSize = TextSize.Heading,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = modifier
            .selectable(TileCorner, onClick = onClick)
            .background(TellypadColors.SettingTile, RoundedCornerShape(TileCorner))
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

private val ArtWidth = 320.dp
private val ArtHeight = 180.dp
