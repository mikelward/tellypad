package tv.tellypad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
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

/** Background, surface, and foreground colors for the current theme, shaded by the active profile. */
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
    val text: Color,
    val textSecondary: Color,
    val accent: Color,
    val onLiveTv: Color,
    val star: Color,
    val isLight: Boolean,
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
            text = Color(palette.text),
            textSecondary = Color(palette.textSecondary),
            accent = Color(palette.accent),
            onLiveTv = Color(palette.onLiveTv),
            star = Color(palette.star),
            isLight = palette.isLight,
        )

        val Default = from(ProfileTheme.DEFAULT)
    }
}

internal val LocalTellypadPalette = staticCompositionLocalOf { TellypadPalette.Default }

/** The colors of `docs/mocks/`, with background, surfaces, and foregrounds adapted for the active profile. */
object TellypadColors {
    val Background: Color @Composable get() = LocalTellypadPalette.current.background
    val Panel: Color @Composable get() = LocalTellypadPalette.current.panel
    val Surface: Color @Composable get() = LocalTellypadPalette.current.surface
    val SettingTile: Color @Composable get() = LocalTellypadPalette.current.settingTile
    val Key: Color @Composable get() = LocalTellypadPalette.current.key
    val Accent: Color @Composable get() = LocalTellypadPalette.current.accent
    val Text: Color @Composable get() = LocalTellypadPalette.current.text
    val TextSecondary: Color @Composable get() = LocalTellypadPalette.current.textSecondary
    val LiveTv: Color @Composable get() = LocalTellypadPalette.current.liveTv
    val OnLiveTv: Color @Composable get() = LocalTellypadPalette.current.onLiveTv
    val OnNow: Color @Composable get() = LocalTellypadPalette.current.onNow
    val OnLater: Color @Composable get() = LocalTellypadPalette.current.onLater
    val Star: Color @Composable get() = LocalTellypadPalette.current.star
    /** Crisp light ink for text and icons drawn over dark translucent image scrims or red Live badges. */
    val OnScrim = Color(ProfileTheme.DARK_TEXT)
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
    lightTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    val palette = if (profileColorSlot == null && !lightTheme) {
        TellypadPalette.Default
    } else {
        TellypadPalette.from(ProfileTheme.paletteFor(profileColorSlot, lightTheme))
    }
    val colorScheme = if (palette.isLight) {
        lightColorScheme(
            primary = palette.accent,
            background = palette.background,
            surface = palette.surface,
            onBackground = palette.text,
            onSurface = palette.text,
        )
    } else {
        darkColorScheme(
            primary = palette.accent,
            background = palette.background,
            surface = palette.surface,
            onBackground = palette.text,
            onSurface = palette.text,
        )
    }
    MaterialTheme(colorScheme = colorScheme) {
        CompositionLocalProvider(
            LocalTellypadPalette provides palette,
            LocalContentColor provides palette.text,
            // Material's own text style is spaced for reading paragraphs on a phone.
            LocalTextStyle provides TextStyle(lineHeight = 1.25.em, letterSpacing = 0.sp),
        ) {
            Box(Modifier.fillMaxSize().background(palette.background)) { FitScreen(content) }
        }
    }
}
