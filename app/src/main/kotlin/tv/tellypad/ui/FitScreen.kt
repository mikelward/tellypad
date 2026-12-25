package tv.tellypad.ui

import android.content.Context
import android.content.res.Configuration
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/** The size of a TV's screen, which every screen is laid out for. */
private val TvWidth = 960.dp
private val TvHeight = 540.dp

/** Whether this is a TV, rather than a phone or tablet Tellypad is being tried on. */
internal val Context.isTv: Boolean
    get() = resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION

/**
 * Shrinks [content] on a phone until a TV's worth of it fits, clear of the camera and the
 * navigation buttons. Changes nothing on a TV.
 */
@Composable
internal fun FitScreen(content: @Composable () -> Unit) {
    if (LocalContext.current.isTv) {
        content()
        return
    }
    val window = LocalActivity.current?.window
    LaunchedEffect(window) {
        if (window == null) return@LaunchedEffect
        // Android 15 and later do this anyway.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.statusBars())
    }
    // Swipe navigation's thin handle fits in the margin every screen has; buttons don't.
    val taken = WindowInsets.tappableElement.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val screen = LocalWindowInfo.current.containerSize
    val width = screen.width - taken.getLeft(density, direction) - taken.getRight(density, direction)
    val height = screen.height - taken.getBottom(density)
    val scale = with(density) { minOf(width / TvWidth.toPx(), height / TvHeight.toPx()) }.takeIf { it > 0f }?.coerceAtMost(1f) ?: 1f
    Box(Modifier.fillMaxSize().windowInsetsPadding(taken)) {
        CompositionLocalProvider(LocalDensity provides Density(density.density * scale, density.fontScale), content = content)
    }
}
