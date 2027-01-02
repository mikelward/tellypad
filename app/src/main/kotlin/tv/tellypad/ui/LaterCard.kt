package tv.tellypad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tv.tellypad.R
import tv.tellypad.apps.Tellyport
import tv.tellypad.core.LaterItem
import tv.tellypad.core.RegionBadgeStyle
import tv.tellypad.core.TvApp
import tv.tellypad.core.UserProfile
import tv.tellypad.core.formatRegionBadge

/** What the user can do with something in Watch later. */
interface LaterActions {
    fun open(app: TvApp)
    fun openLater(item: LaterItem, profileId: String? = item.profileId) {}
    fun moveLaterToProfile(item: LaterItem, profile: UserProfile) {}

    /** Takes [item] out of Watch later, back to the row it was in. */
    fun removeFromWatchLater(item: LaterItem) {}
}

/** What apps and regions are called on the cards, by package name, and [profiles] by ID. */
class LaterLabels(
    val appNames: Map<String, String> = emptyMap(),
    val regionBadges: Map<String, String?> = emptyMap(),
    val regionDescriptions: Map<String, String?> = emptyMap(),
    val profiles: Map<String?, Tellyport.Region> = emptyMap(),
    val style: RegionBadgeStyle = RegionBadgeStyle.ICON,
)

/** Something in Watch later. With [isMarked], a bookmark tells it from what's around it. */
@Composable
internal fun LaterCard(
    item: LaterItem,
    labels: LaterLabels,
    modifier: Modifier = Modifier,
    isMarked: Boolean = false,
    isWatched: Boolean = false,
    onLongClick: () -> Unit,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    val region = item.packageName?.let(labels.regionBadges::get)
    val regionDescription = item.regionName ?: item.packageName?.let(labels.regionDescriptions::get)
    val watching = item.watching
    if (watching != null) {
        WatchCard(watching, labels.appNames[watching.packageName].orEmpty(), modifier, region, regionDescription, onLongClick, onFocus, isSaved = isMarked, isWatched = isWatched, onClick = onClick)
    } else {
        val own = if (item.regionName != null || item.regionIcon != null || item.profileId != null) {
            val live = item.profileId?.let(labels.profiles::get)
            formatRegionBadge(live?.icon ?: item.regionIcon, live?.country ?: item.regionCountry, live?.name ?: item.regionName, labels.style)
        } else {
            region
        }
        RecommendationCard(item.toRecommendedTitle(), modifier, own, regionDescription, onLongClick, onFocus, isSaved = isMarked, isWatched = isWatched, onClick = onClick)
    }
}

/** Top-right status badges for a card thumbnail (watched check mark and/or Watch later bookmark). */
@Composable
internal fun BoxScope.CardCornerBadges(
    isSaved: Boolean = false,
    isWatched: Boolean = false,
) {
    if (!isSaved && !isWatched) return
    Row(
        Modifier
            .align(Alignment.TopEnd)
            .padding(4.dp)
            .background(Color.Black.copy(alpha = 0.72f), CircleShape)
            .padding(horizontal = if (isSaved && isWatched) 5.dp else 3.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isWatched) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                Modifier.size(14.dp).testTag("watched-badge"),
                tint = TellypadColors.Text,
            )
        }
        if (isSaved) {
            Icon(
                painterResource(R.drawable.ic_bookmark),
                contentDescription = null,
                Modifier.size(14.dp).testTag("watch-later-badge"),
                tint = TellypadColors.Text,
            )
        }
    }
}

@Composable
internal fun LaterMenu(
    item: LaterItem,
    regions: List<Tellyport.Region>,
    app: TvApp?,
    otherUserProfiles: List<UserProfile>,
    actions: LaterActions,
    isSaved: Boolean = true,
    onWatchLater: (() -> Unit)? = null,
    onRemoveFromWatchLater: () -> Unit = { actions.removeFromWatchLater(item) },
    close: () -> Unit,
) {
    var pickingProfile by remember(item) { mutableStateOf(false) }
    if (pickingProfile && otherUserProfiles.isNotEmpty()) {
        MoveToProfileMenu(
            profiles = otherUserProfiles,
            onPick = { target ->
                close()
                actions.moveLaterToProfile(item, target)
            },
            onBack = { pickingProfile = false },
        )
        return
    }
    fun item(label: String, action: () -> Unit) = MenuItem(label) {
        close()
        action()
    }
    SideMenu(
        item.title,
        buildList {
            if (isSaved) {
                add(item(stringResource(R.string.remove_from_watch_later), onRemoveFromWatchLater))
            } else if (onWatchLater != null) {
                add(item(stringResource(R.string.watch_later), onWatchLater))
            }
            if (regions.size > 1) {
                regions.forEach { region ->
                    add(item(stringResource(R.string.open_in_region_name, region.menuLabel() ?: region.name)) { actions.openLater(item, region.profileId) })
                }
            }
            if (app != null) add(item(stringResource(R.string.open_app_name, app.label)) { actions.open(app) })
            if (otherUserProfiles.isNotEmpty()) {
                add(MenuItem(stringResource(R.string.move_to_profile), submenu = true) { pickingProfile = true })
            }
        },
        onDismiss = close,
    )
}

@Composable
internal fun MoveToProfileMenu(
    profiles: List<UserProfile>,
    onPick: (UserProfile) -> Unit,
    onBack: () -> Unit,
) {
    SideMenu(
        stringResource(R.string.move_to_profile),
        profiles.map { target ->
            MenuItem(target.name) { onPick(target) }
        },
        onDismiss = onBack,
    )
}
