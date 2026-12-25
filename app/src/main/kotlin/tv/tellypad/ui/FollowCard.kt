package tv.tellypad.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tv.tellypad.R
import tv.tellypad.core.FollowedUpdate
import tv.tellypad.data.LocalArt
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale

private val FollowCardWidth = 163.dp

/** A followed series with a new or upcoming episode, shown on Home's Following row. */
@Composable
fun FollowCard(
    update: FollowedUpdate,
    modifier: Modifier = Modifier,
    regionBadge: String? = null,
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
    onLongClick: (() -> Unit)? = null,
    onFocus: () -> Unit = {},
    width: Dp = FollowCardWidth,
    onClick: () -> Unit,
) {
    val event = game.event
    val locale = LocalLocale.current.platformLocale
    val isLive = event.state == tv.tellypad.core.SportEvent.State.LIVE
    val badge = if (isLive) {
        val live = stringResource(R.string.live_now)
        if (event.statusDetail.isNotBlank()) "$live · ${event.statusDetail}" else live
    } else {
        formatKickoff(event.startMillis, locale)
    }
    val channelOrService = game.liveChannel?.name ?: game.watchOption?.serviceName
    val subtitle = listOfNotNull(
        event.scoreText ?: event.leagueName,
        channelOrService?.ifBlank { null },
    ).joinToString(" · ")
    val liveTvLabel = stringResource(R.string.live_tv)
    val opt = game.watchOption
    val cornerBadge = when {
        game.liveChannel != null -> liveTvLabel
        opt != null && (!opt.regionName.isNullOrBlank() || !opt.regionIcon.isNullOrBlank() || opt.profileId != null) ->
            tv.tellypad.core.formatRegionBadge(opt.regionIcon, opt.country, opt.regionName, regionBadgeStyle)
        else -> null
    }
    val spokenCorner = when {
        game.liveChannel != null -> liveTvLabel
        !opt?.regionName.isNullOrBlank() -> opt.regionName
        else -> null
    }
    val description = listOfNotNull(
        event.name,
        badge,
        subtitle.ifBlank { null },
        spokenCorner,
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
            val picture = followPicture(game.liveChannel?.art, game.watchOption?.packageName)
            if (picture != null) {
                Image(picture, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(
                    event.shortName,
                    fontSize = TextSize.Heading,
                    fontWeight = FontWeight.Bold,
                    color = TellypadColors.Text.copy(alpha = 0.85f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 10.dp),
                )
            }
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
            if (!cornerBadge.isNullOrBlank()) {
                Text(
                    cornerBadge,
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
            event.name,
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
