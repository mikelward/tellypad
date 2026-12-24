package tv.tellypad.ui

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.tellypad.core.TellypadLog

/** An app's picture: the banner made for TVs, which has the app's name on it, or else its icon. */
data class AppArt(val image: ImageBitmap, val isBanner: Boolean)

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
        return AppArt(packageManager.getApplicationIcon(packageName).toBitmap(ICON_SIZE, ICON_SIZE).asImageBitmap(), isBanner = false)
    }

    private companion object {
        // The banner size Android TV asks for, at this screen's density.
        const val BANNER_WIDTH = 320
        const val BANNER_HEIGHT = 180
        const val ICON_SIZE = 96
    }
}

val LocalAppArt = compositionLocalOf<AppArtLoader> { error("No AppArtLoader") }
