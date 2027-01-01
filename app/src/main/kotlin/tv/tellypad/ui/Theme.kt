package tv.tellypad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import tv.tellypad.core.ProfilePalette
import tv.tellypad.core.ProfileTheme

/** Background and surface colors for the current theme, optionally shaded by the active profile. */
@Immutable
data class TellypadPalette(
    val background: Color,
    val panel: Color,
    val surface: Color,
    val settingTile: Color,
    val key: Color,
    val liveTv: Color,
    val onNow: Color,
    val onLater: Color,
) {
    companion object {
        fun from(palette: ProfilePalette) = TellypadPalette(
            background = Color(palette.background),
            panel = Color(palette.panel),
            surface = Color(palette.surface),
            settingTile = Color(palette.settingTile),
            key = Color(palette.key),
            liveTv = Color(palette.liveTv),
            onNow = Color(palette.onNow),
            onLater = Color(palette.onLater),
        )

        val Default = from(ProfileTheme.DEFAULT)
    }
}

internal val LocalTellypadPalette = staticCompositionLocalOf { TellypadPalette.Default }

/** The colors of `docs/mocks/`, with background and surfaces shaded for the active profile. */
object TellypadColors {
    val Background: Color @Composable get() = LocalTellypadPalette.current.background
    val Panel: Color @Composable get() = LocalTellypadPalette.current.panel
    val Surface: Color @Composable get() = LocalTellypadPalette.current.surface
    val SettingTile: Color @Composable get() = LocalTellypadPalette.current.settingTile
    val Key: Color @Composable get() = LocalTellypadPalette.current.key
    val Accent = Color(0xFF38BDF8)
    val Text = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
    val LiveTv: Color @Composable get() = LocalTellypadPalette.current.liveTv
    val OnLiveTv = Color(0xFF38BDF8)
    val OnNow: Color @Composable get() = LocalTellypadPalette.current.onNow
    val OnLater: Color @Composable get() = LocalTellypadPalette.current.onLater
    val Star = Color(0xFFFFCC4D)
    val ProfileColors = ProfileTheme.PROFILE_COLORS.map(::Color)
}

/** The only text sizes Tellypad uses: pick one rather than a raw `sp`. */
object TextSize {
    val Display = 20.sp
    val Title = 16.sp
    val Heading = 14.sp
    val Body = 13.sp
    val Secondary = 12.sp
    val Badge = 11.sp
}

/** The gap between the screen's edge and anything drawn; TVs need overscan padding, phones do not. */
object Overscan {
    val Horizontal: Dp @Composable get() = if (LocalContext.current.isTv) 48.dp else 20.dp
    val Vertical: Dp @Composable get() = if (LocalContext.current.isTv) 27.dp else 14.dp
}

@Composable
fun TellypadTheme(
    profileColorSlot: Int? = null,
    content: @Composable () -> Unit,
) {
    val palette = if (profileColorSlot == null) {
        TellypadPalette.Default
    } else {
        TellypadPalette.from(ProfileTheme.paletteFor(profileColorSlot))
    }
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = TellypadColors.Accent,
            background = palette.background,
            surface = palette.surface,
            onBackground = TellypadColors.Text,
            onSurface = TellypadColors.Text,
        ),
    ) {
        CompositionLocalProvider(
            LocalTellypadPalette provides palette,
            LocalContentColor provides TellypadColors.Text,
            // Material's own text style is spaced for reading paragraphs on a phone.
            LocalTextStyle provides TextStyle(lineHeight = 1.25.em, letterSpacing = 0.sp),
        ) {
            Box(Modifier.fillMaxSize().background(palette.background)) { FitScreen(content) }
        }
    }
}
