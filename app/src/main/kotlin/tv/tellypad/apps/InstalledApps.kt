package tv.tellypad.apps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import androidx.annotation.WorkerThread
import androidx.core.content.ContextCompat
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.TvApp
import tv.tellypad.core.disambiguateApps

/** The apps installed on the device, kept current as they come and go. */
class InstalledApps(
    private val context: Context,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onPackageChanged: () -> Unit = {},
) {

    val apps: Flow<List<TvApp>> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                onPackageChanged()
                trySend(Unit)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        trySend(Unit)
        awaitClose { context.unregisterReceiver(receiver) }
    }.conflate().map { load() }.distinctUntilChanged().flowOn(dispatcher)

    /**
     * Every launchable app on the device, unified across TVs and phones. Apps declaring a TV
     * launcher activity (`CATEGORY_LEANBACK_LAUNCHER`) or TV banner are tagged with
     * [TvApp.hasTvIcon] = true, and apps declaring Android's video/audio category
     * (`CATEGORY_VIDEO` / `CATEGORY_AUDIO`), a `MediaBrowserService`, or a `TvInputService` are
     * tagged with [TvApp.isMediaApp] = true. Other non-TV apps stay hidden under More by default
     * unless they are known streaming/media apps, mapped in Tellyport, or shown by the user.
     */
    @WorkerThread
    internal fun load(): List<TvApp> {
        val tv = query(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val phone = query(Intent.CATEGORY_LAUNCHER)
        val tvPackages = tv.mapTo(HashSet()) { it.activityInfo.packageName }
        val phoneOnlyPackages = phone.mapTo(HashSet()) { it.activityInfo.packageName } - tvPackages
        val mediaServicePackages = queryServices("android.media.browse.MediaBrowserService") +
            queryServices("android.media.tv.TvInputService")
        val packageManager = context.packageManager
        val apps = disambiguateApps(
            (tv + phone)
                .distinctBy { it.activityInfo.packageName }
                .filter { it.activityInfo.packageName != context.packageName }
                .map { info ->
                    val pkg = info.activityInfo.packageName
                    val appInfo = info.activityInfo.applicationInfo
                    val hasBanner = info.activityInfo.banner != 0 || (appInfo?.banner ?: 0) != 0
                    val category = appInfo?.category ?: ApplicationInfo.CATEGORY_UNDEFINED
                    val isMedia = category == ApplicationInfo.CATEGORY_VIDEO ||
                        category == ApplicationInfo.CATEGORY_AUDIO ||
                        pkg in mediaServicePackages
                    TvApp(
                        pkg,
                        info.loadLabel(packageManager).toString().trim(),
                        hasTvIcon = pkg in tvPackages || hasBanner,
                        isMediaApp = isMedia,
                    )
                },
            phoneApps = phoneOnlyPackages,
        )
        TellypadLog.event("apps: %s installed (%s TV)", safe(apps.size), safe(apps.count { it.hasTvIcon }))
        return apps
    }

    private fun query(category: String): List<ResolveInfo> = try {
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
    } catch (e: RuntimeException) {
        // The package service can die under a large query; the next change asks again.
        TellypadLog.failure(e, "apps: couldn't list apps")
        emptyList()
    }

    private fun queryServices(action: String): Set<String> = try {
        context.packageManager.queryIntentServices(Intent(action), 0)
            .mapNotNullTo(HashSet()) { it.serviceInfo?.packageName }
    } catch (e: RuntimeException) {
        TellypadLog.failure(e, "apps: couldn't list media services")
        emptySet()
    }
}
