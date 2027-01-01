package tv.tellypad.ui

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.tellypad.core.TellypadLog

/**
 * An app's picture: the banner made for TVs ([isBanner]), an adaptive icon filled out to a
 * rectangular banner ([fillsTile] without [isBanner]), or a legacy icon centered inside the tile.
 */
data class AppArt(val image: ImageBitmap, val isBanner: Boolean, val fillsTile: Boolean = isBanner)

/** Loads apps' pictures off the main thread and keeps them, so scrolling never waits. */
open class AppArtLoader(private val context: Context, private val dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private val loaded = LruCache<String, AppArt>(200)

    open fun cached(packageName: String): AppArt? = loaded.get(packageName)

    /** Null if the app has no picture, or has just been removed. */
    open suspend fun load(packageName: String): AppArt? = cached(packageName) ?: withContext(dispatcher) {
        try {
            read(packageName)?.also { loaded.put(packageName, it) }
        } catch (e: PackageManager.NameNotFoundException) {
            TellypadLog.failure(e, "art: %s is gone", packageName)
            null
        } catch (e: RuntimeException) {
            // Another app's drawable can fail in any way; its name is drawn instead.
            TellypadLog.failure(e, "art: %s has a broken picture", packageName)
            null
        }
    }

    /** Forgets every picture, for when apps have been updated. */
    fun clear() = loaded.evictAll()

    private fun read(packageName: String): AppArt? {
        val packageManager = context.packageManager
        val banner: Drawable? = packageManager.getLeanbackLaunchIntentForPackage(packageName)
            ?.let { packageManager.getActivityBanner(it) }
            ?: packageManager.getApplicationBanner(packageName)
        if (banner != null) return AppArt(banner.toBitmap(BANNER_WIDTH, BANNER_HEIGHT).asImageBitmap(), isBanner = true)
        return renderIconArt(packageManager.getApplicationIcon(packageName))
    }

    internal companion object {
        // The banner size Android TV asks for, at this screen's density.
        const val BANNER_WIDTH = 320
        const val BANNER_HEIGHT = 180
        // 2× Android's 108dp adaptive canvas puts the 66dp safe zone at 132px (73% of 180px height).
        const val ADAPTIVE_FOREGROUND_SIZE = 216
        const val ICON_SIZE = 128
    }
}

/**
 * Renders a non-banner app icon. [AdaptiveIconDrawable]s fill a 16:9 banner canvas using their
 * full-bleed background layer and centered foreground layer; legacy icons render as a square icon.
 */
internal fun renderIconArt(drawable: Drawable): AppArt {
    if (drawable is AdaptiveIconDrawable) {
        val adaptive = drawable.mutate() as AdaptiveIconDrawable
        val bitmap = Bitmap.createBitmap(AppArtLoader.BANNER_WIDTH, AppArtLoader.BANNER_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(TellypadPalette.Default.surface.toArgb())
        fun drawLayer(layer: Drawable?, left: Int, top: Int, right: Int, bottom: Int) {
            if (layer == null) return
            val target = layer.constantState?.newDrawable()?.mutate() ?: layer
            val savedBounds = if (target === layer) Rect(layer.bounds) else null
            target.setBounds(left, top, right, bottom)
            target.draw(canvas)
            if (savedBounds != null) layer.bounds = savedBounds
        }
        // Center-crop the square background layer across the full 16:9 width without aspect distortion.
        val bgTop = (AppArtLoader.BANNER_HEIGHT - AppArtLoader.BANNER_WIDTH) / 2
        drawLayer(adaptive.background, 0, bgTop, AppArtLoader.BANNER_WIDTH, bgTop + AppArtLoader.BANNER_WIDTH)
        val fgSize = AppArtLoader.ADAPTIVE_FOREGROUND_SIZE
        val fgLeft = (AppArtLoader.BANNER_WIDTH - fgSize) / 2
        val fgTop = (AppArtLoader.BANNER_HEIGHT - fgSize) / 2
        drawLayer(adaptive.foreground, fgLeft, fgTop, fgLeft + fgSize, fgTop + fgSize)
        return AppArt(bitmap.asImageBitmap(), isBanner = false, fillsTile = true)
    }
    return AppArt(
        drawable.toBitmap(AppArtLoader.ICON_SIZE, AppArtLoader.ICON_SIZE).asImageBitmap(),
        isBanner = false,
        fillsTile = false,
    )
}

val LocalAppArt = compositionLocalOf<AppArtLoader> { error("No AppArtLoader") }
