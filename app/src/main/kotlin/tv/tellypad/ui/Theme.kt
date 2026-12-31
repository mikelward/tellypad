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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** The colors of `docs/mocks/`. */
object TellypadColors {
    val Background = Color(0xFF0A0F18)
    val Panel = Color(0xFF111927)
    val Surface = Color(0xFF1B2539)
    val SettingTile = Color(0xFF27314B)
    val Key = Color(0xFF23304B)
    val Accent = Color(0xFF38BDF8)
    val Text = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
    val LiveTv = Color(0xFFFBBF24)
    val OnLiveTv = Color(0xFF1A1404)
    val OnNow = Color(0xFF27314B)
    val OnLater = Color(0xFF141C2C)
    val Star = Color(0xFFFFCC4D)
    val ProfileColors = listOf(
        Color(0xFF2563EB), // Blue
        Color(0xFF0D9488), // Teal
        Color(0xFFD97706), // Amber
        Color(0xFF7C3AED), // Purple
        Color(0xFFE11D48), // Rose
        Color(0xFF16A34A), // Green
        Color(0xFF4F46E5), // Indigo
        Color(0xFFEA580C), // Coral
    )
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
fun TellypadTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = TellypadColors.Accent,
            background = TellypadColors.Background,
            surface = TellypadColors.Surface,
            onBackground = TellypadColors.Text,
            onSurface = TellypadColors.Text,
        ),
    ) {
        CompositionLocalProvider(
            LocalContentColor provides TellypadColors.Text,
            // Material's own text style is spaced for reading paragraphs on a phone.
            LocalTextStyle provides TextStyle(lineHeight = 1.25.em, letterSpacing = 0.sp),
        ) {
            Box(Modifier.fillMaxSize().background(TellypadColors.Background)) { FitScreen(content) }
        }
    }
}
