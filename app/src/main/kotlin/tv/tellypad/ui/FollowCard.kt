package tv.tellypad.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tv.tellypad.R
import tv.tellypad.core.FollowedUpdate
import tv.tellypad.core.GameTitle
import tv.tellypad.core.GameTitleStyle
import tv.tellypad.core.title
import tv.tellypad.data.LocalArt
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale

private val FollowCardWidth = 134.dp

/** A followed series with a new or upcoming episode, shown on Home's Following row. */
@Composable
fun FollowCard(
    update: FollowedUpdate,
    modifier: Modifier = Modifier,
    regionBadge: String? = null,
    isSaved: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onFocus: () -> Unit = {},
    width: Dp = FollowCardWidth,
    onClick: () -> Unit,
) {
    val series = update.series
    val locale = LocalLocale.current.platformLocale
    val badge = when (update.kind) {
        FollowedUpdate.Kind.NEW -> stringResource(R.string.new_episode)
        FollowedUpdate.Kind.UPCOMING -> formatAirDate(update.episode.airDate, locale)
    }
    val subtitle = listOfNotNull(
        update.episode.code,
        series.serviceName?.ifBlank { null },
    ).joinToString(" · ")
    val description = listOfNotNull(
        series.name,
        badge,
        subtitle.ifBlank { null },
        if (isSaved) stringResource(R.string.watch_later) else null,
        series.regionName?.ifBlank { null },
    ).joinToString(", ")

    Column(Modifier.width(width)) {
        Box(
            modifier
                .fillMaxWidth()
                .aspectRatio(163f / 92)
                .selectable(TileCorner, onLongClick, onFocus, onClick)
                .semantics { contentDescription = description }
                .clip(RoundedCornerShape(TileCorner))
                .background(TellypadColors.Surface),
        ) {
            val picture = followPicture(series.art, series.packageName)
            if (picture != null) {
                Image(picture, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            val isNew = update.kind == FollowedUpdate.Kind.NEW
            Text(
                badge,
                fontSize = TextSize.Badge,
                fontWeight = if (isNew) FontWeight.Bold else FontWeight.Medium,
                color = if (isNew) TellypadColors.Background else TellypadColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .background(
                        if (isNew) TellypadColors.Accent else Color.Black.copy(alpha = 0.72f),
                        RoundedCornerShape(4.dp),
                    )
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
            CardCornerBadges(isSaved = isSaved)
            val region = regionBadge ?: if (series.regionName != null || series.regionIcon != null || series.regionCountry != null) {
                tv.tellypad.core.formatRegionBadge(series.regionIcon, series.regionCountry, series.regionName)
            } else {
                null
            }
            if (!region.isNullOrBlank()) {
                Text(
                    region,
                    fontSize = TextSize.Badge,
                    color = TellypadColors.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
        Text(
            series.name,
            fontSize = TextSize.Body,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            subtitle,
            fontSize = TextSize.Secondary,
            color = TellypadColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A recent upload from a followed YouTube channel, in Home's Videos row. */
@Composable
fun YouTubeUploadCard(
    update: tv.tellypad.core.FollowedYouTubeUpdate,
    modifier: Modifier = Modifier,
    youtubePackage: String? = null,
    regionBadge: String? = null,
    onLongClick: (() -> Unit)? = null,
    onFocus: () -> Unit = {},
    width: Dp = FollowCardWidth,
    isSaved: Boolean = false,
    isWatched: Boolean = false,
    onClick: () -> Unit,
) {
    val video = update.video
    val channel = update.channel
    val description = listOfNotNull(
        video.title,
        channel.name.ifBlank { null },
        if (isSaved) stringResource(R.string.watch_later) else null,
        if (isWatched) stringResource(R.string.watched) else null,
    ).joinToString(", ")

    Box(Modifier.width(width)) {
        Column(Modifier.fillMaxWidth().dimWhenScrolledOff { isWatched }) {
            Box(
                modifier
                    .fillMaxWidth()
                    .aspectRatio(163f / 92)
                    .selectable(TileCorner, onLongClick, onFocus, onClick)
                    .semantics { contentDescription = description }
                    .clip(RoundedCornerShape(TileCorner))
                    .background(TellypadColors.Surface),
            ) {
                val picture = followPicture(video.thumbnail, youtubePackage)
                if (picture != null) {
                    Image(picture, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
                if (!regionBadge.isNullOrBlank()) {
                    Text(
                        regionBadge,
                        fontSize = TextSize.Badge,
                        color = TellypadColors.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
            Text(
                video.title,
                fontSize = TextSize.Body,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
            Text(
                channel.name,
                fontSize = TextSize.Secondary,
                color = TellypadColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        CardCornerBadges(isSaved = isSaved, isWatched = isWatched)
    }
}

@Composable
private fun followPicture(artUrl: String?, packageName: String?): ImageBitmap? {
    val art = LocalArt.current
    val appArt = LocalAppArt.current
    val picture by produceState(artUrl?.let(art::cached), artUrl, packageName) {
        value = artUrl?.let { art.load(it) } ?: packageName?.let { appArt.load(it)?.takeIf { a -> a.fillsTile }?.image }
    }
    return picture
}

internal fun formatAirDate(iso: String, locale: Locale): String = try {
    formatRecentDate(LocalDate.parse(iso), locale)
} catch (e: DateTimeParseException) {
    tv.tellypad.core.TellypadLog.failure(e, "following: couldn't format episode air date")
    iso
}

private val LiveBadgeColor = Color(0xFFEF4444)

/** A live or upcoming sports game for a followed team or league, shown on Home's Following row. */
@Composable
fun GameCard(
    game: tv.tellypad.core.FollowedGame,
    modifier: Modifier = Modifier,
    regionBadgeStyle: tv.tellypad.core.RegionBadgeStyle = tv.tellypad.core.RegionBadgeStyle.ICON,
    titleStyle: GameTitleStyle = GameTitleStyle.AUTO,
    onLongClick: (() -> Unit)? = null,
    onFocus: () -> Unit = {},
    width: Dp = FollowCardWidth,
    onClick: () -> Unit,
) {
    val event = game.event
    val title = remember(event, titleStyle) { event.title(titleStyle) }
    val locale = LocalLocale.current.platformLocale
    val isLive = event.isLive
    val stumps = event.stumps
    val day = stumps?.day
    val badge = when {
        event.halfTime -> stringResource(R.string.half_time)
        isLive -> stringResource(R.string.live_now)
        day != null -> stringResource(R.string.stumps_day, day)
        stumps != null -> stringResource(R.string.stumps)
        event.calledOff -> stringResource(R.string.called_off)
        event.state == tv.tellypad.core.SportEvent.State.FINAL ->
            stringResource(if (event.endsAtFullTime) R.string.full_time else R.string.finished)
        else -> formatKickoff(event.startMillis, locale)
    }
    val opt = game.watchOption
    val region = opt
        ?.takeIf { !it.regionName.isNullOrBlank() || !it.regionIcon.isNullOrBlank() || it.profileId != null }
        ?.let { tv.tellypad.core.formatRegionBadge(it.regionIcon, it.country, it.regionName, regionBadgeStyle) }
    val whereToWatch = game.liveChannel?.name ?: opt?.serviceName
    val subtitle = listOfNotNull(
        event.leagueName,
        whereToWatch,
        region,
    ).filter { it.isNotBlank() }.joinToString(" · ")
    val description = listOfNotNull(
        title.name,
        badge,
        event.leagueName,
        whereToWatch,
        opt?.regionName,
    ).filter { it.isNotBlank() }.joinToString(", ")

    Column(Modifier.width(width)) {
        Box(
            modifier
                .fillMaxWidth()
                .aspectRatio(163f / 92)
                .selectable(TileCorner, onLongClick, onFocus, onClick)
                .semantics { contentDescription = description }
                .clip(RoundedCornerShape(TileCorner))
                .background(TellypadColors.Surface),
        ) {
            GamePicture(game, title)
            Text(
                badge,
                fontSize = TextSize.Badge,
                fontWeight = if (isLive) FontWeight.Bold else FontWeight.Medium,
                color = TellypadColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .background(
                        if (isLive) LiveBadgeColor else Color.Black.copy(alpha = 0.72f),
                        RoundedCornerShape(4.dp),
                    )
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
        Text(
            title.name,
            fontSize = TextSize.Body,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            subtitle,
            fontSize = TextSize.Secondary,
            color = TellypadColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A badge or logo that's been looked for. [image] is null if there isn't one. */
private class Badge(val image: ImageBitmap?)

/** Null until it's known whether there is one, so nothing shows only to be replaced a moment later. */
@Composable
private fun badge(addresses: List<String>): Badge? {
    val art = LocalArt.current
    val badge by produceState(
        remember(addresses) { if (addresses.isEmpty()) Badge(null) else art.cachedBadge(addresses)?.let(::Badge) },
        addresses,
    ) {
        value = Badge(art.loadBadge(addresses))
    }
    return badge
}

/**
 * Both teams' badges with the competition's logo in the corner, or that logo alone for a sport
 * without teams. Without either, whatever stands for where it's on, or the game's short name.
 */
@Composable
private fun BoxScope.GamePicture(game: tv.tellypad.core.FollowedGame, title: GameTitle) {
    val (firstTeam, secondTeam) = title.logos
    val first = badge(firstTeam)
    val second = badge(secondTeam)
    val league = badge(game.event.leagueLogos)
    if (first == null || second == null) return
    if (first.image != null && second.image != null) {
        Row(Modifier.align(Alignment.Center).padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(first.image, contentDescription = null, Modifier.size(52.dp, 48.dp))
            Text(
                title.separator.orEmpty(),
                fontSize = TextSize.Secondary,
                fontWeight = FontWeight.Medium,
                color = TellypadColors.TextSecondary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.width(28.dp),
            )
            Image(second.image, contentDescription = null, Modifier.size(52.dp, 48.dp))
        }
        // The badges don't wait for it.
        if (league?.image != null) {
            Image(league.image, contentDescription = null, Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp))
        }
        return
    }
    if (league == null) return
    if (league.image != null) {
        Image(league.image, contentDescription = null, Modifier.align(Alignment.Center).padding(top = 16.dp).size(88.dp, 48.dp))
        return
    }
    val picture = followPicture(game.liveChannel?.art, game.watchOption?.packageName)
    if (picture != null) {
        Image(picture, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        return
    }
    Text(
        title.shortName,
        fontSize = TextSize.Heading,
        fontWeight = FontWeight.Bold,
        color = TellypadColors.Text.copy(alpha = 0.85f),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.align(Alignment.Center).padding(horizontal = 10.dp),
    )
}

/** A live TV channel (news, weather, or breakfast) shown in Home's Sports and Live row. */
@Composable
fun LiveChannelCard(
    channel: tv.tellypad.core.LiveChannel,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onFocus: () -> Unit = {},
    width: Dp = FollowCardWidth,
    onClick: () -> Unit,
) {
    val title = channel.nowPlaying ?: channel.name
    val subtitle = if (channel.nowPlaying != null) channel.name else stringResource(R.string.live_tv)
    val badge = stringResource(R.string.live_now)
    val description = listOfNotNull(
        title,
        badge,
        channel.name.takeIf { it != title },
    ).joinToString(", ")

    Column(Modifier.width(width)) {
        Box(
            modifier
                .fillMaxWidth()
                .aspectRatio(163f / 92)
                .selectable(TileCorner, onLongClick, onFocus, onClick)
                .semantics { contentDescription = description }
                .clip(RoundedCornerShape(TileCorner))
                .background(TellypadColors.Surface),
        ) {
            val picture = followPicture(channel.art, channel.packageName)
            if (picture != null) {
                Image(picture, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(
                    channel.name,
                    fontSize = TextSize.Heading,
                    fontWeight = FontWeight.Bold,
                    color = TellypadColors.Text.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 10.dp),
                )
            }
            Text(
                badge,
                fontSize = TextSize.Badge,
                fontWeight = FontWeight.Bold,
                color = TellypadColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .background(LiveBadgeColor, RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
        Text(
            title,
            fontSize = TextSize.Body,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            subtitle,
            fontSize = TextSize.Secondary,
            color = TellypadColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun formatKickoff(startMillis: Long, locale: Locale, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
    val zoned = java.time.Instant.ofEpochMilli(startMillis).atZone(zone)
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "EEEdMMMHHmm")
    return zoned.format(java.time.format.DateTimeFormatter.ofPattern(pattern, locale))
}
