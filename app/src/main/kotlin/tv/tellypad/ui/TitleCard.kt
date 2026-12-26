package tv.tellypad.ui

import android.text.format.DateFormat
import androidx.annotation.DrawableRes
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import tv.tellypad.FoundTitle
import tv.tellypad.R
import tv.tellypad.core.ReleaseDates
import tv.tellypad.data.LocalArt

internal val LocalToday = staticCompositionLocalOf<() -> LocalDate> { { LocalDate.now() } }

/** A film or show. Its ratings show while it's selected, and only the ones that are known. */
@Composable
fun TitleCard(
    found: FoundTitle,
    modifier: Modifier = Modifier,
    regionName: String? = null,
    regionDescription: String? = regionName,
    externalRatings: tv.tellypad.core.ExternalRatings? = null,
    onFocus: (Boolean) -> Unit = {},
    onLongClick: () -> Unit,
    onClick: () -> Unit,
) {
    val title = found.title
    var selected by remember { mutableStateOf(false) }
    fun serviceIn(region: String?) = found.options.firstOrNull()?.let { listOfNotNull(it.serviceName, region?.ifBlank { null }).joinToString(" · ") }
    val rentOrBuy = if (found.asksWhere) stringResource(R.string.rent_or_buy_somewhere) else null
    val service = rentOrBuy ?: serviceIn(regionName)
    val spokenService = rentOrBuy ?: serviceIn(regionDescription)
    val locale = LocalLocale.current.platformLocale
    val dateLabel = ReleaseDates.formatTitle(
        releaseDate = title.releaseDate,
        lastAirDate = title.details?.lastAirDate,
        year = title.year,
        today = LocalToday.current(),
    ) { formatRecentDate(it, locale) }
    val art = LocalArt.current
    val picture by produceState(title.art?.let(art::cached), title.art) { value = title.art?.let { art.load(it) } }
    val score = title.score?.let { String.format(locale, "%.1f", it) }
    val extraScores = externalRatings?.takeUnless { it.isEmpty }?.format()
    val description = listOfNotNull(title.name, spokenService, dateLabel, found.age, score?.let { stringResource(R.string.score, it) }, extraScores).joinToString(", ")
    Column(Modifier.width(ResultWidth)) {
        Box(
            modifier
                .width(ResultWidth)
                .height(75.5.dp)
                .onFocusChanged {
                    selected = it.isFocused
                    onFocus(it.isFocused)
                }
                .selectable(TileCorner, onLongClick, onClick = onClick)
                .semantics { contentDescription = description }
                .clip(RoundedCornerShape(TileCorner))
                .background(TellypadColors.Surface),
        ) {
            picture?.let { Image(it, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            if (selected) {
                found.age?.let { Badge(it, Modifier.align(Alignment.TopStart)) }
                score?.let { Badge(it, Modifier.align(Alignment.TopEnd), R.drawable.ic_star) }
                if (found.options.size > 1 && !found.asksWhere) Badge(stringResource(R.string.hold_for_more), Modifier.align(Alignment.BottomStart))
            }
        }
        Text(
            title.name,
            fontSize = TextSize.Body,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        TitleSubtitle(service, dateLabel)
    }
}

internal fun formatRecentDate(date: LocalDate, locale: Locale): String {
    val pattern = DateFormat.getBestDateTimePattern(locale, "dMMM")
    return date.format(DateTimeFormatter.ofPattern(pattern, locale))
}

@Composable
internal fun TitleSubtitle(primary: String?, suffix: String?) {
    if (primary != null && suffix != null) {
        // Keep the trailing date visible by ellipsizing the service/channel prefix when both wouldn't fit.
        Row(Modifier.fillMaxWidth()) {
            Text(
                primary,
                modifier = Modifier.weight(1f, fill = false),
                fontSize = TextSize.Secondary,
                color = TellypadColors.TextSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                " · $suffix",
                fontSize = TextSize.Secondary,
                color = TellypadColors.TextSecondary,
                maxLines = 1,
                softWrap = false,
            )
        }
    } else {
        Text(
            primary ?: suffix.orEmpty(),
            fontSize = TextSize.Secondary,
            color = TellypadColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Badge(text: String, modifier: Modifier, @DrawableRes icon: Int? = null) {
    Row(
        modifier.padding(4.dp).background(TellypadColors.Background, RoundedCornerShape(9.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(painterResource(icon), contentDescription = null, Modifier.size(10.dp), tint = TellypadColors.Star)
        Text(text, fontSize = TextSize.Badge)
    }
}
