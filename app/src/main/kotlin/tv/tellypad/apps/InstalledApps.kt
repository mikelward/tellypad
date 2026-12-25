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
import tv.tellypad.ui.isTv

/** The apps installed on the TV, kept current as they come and go. */
class InstalledApps(private val context: Context, private val dispatcher: CoroutineDispatcher = Dispatchers.IO) {

    val apps: Flow<List<TvApp>> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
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
     * Every TV app, plus phone apps the user installed, which Google's home screen hides. The
     * TV's own phone-style apps are left out: they aren't meant to be opened. A phone's are listed,
     * since YouTube and others come with it.
     */
    @WorkerThread
    internal fun load(): List<TvApp> {
        val tv = query(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val phone = query(Intent.CATEGORY_LAUNCHER)
            .filter { !context.isTv || it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0 }
        val packageManager = context.packageManager
        val apps = disambiguateApps(
            (tv + phone)
                .distinctBy { it.activityInfo.packageName }
                .filter { it.activityInfo.packageName != context.packageName }
                .map { TvApp(it.activityInfo.packageName, it.loadLabel(packageManager).toString().trim()) },
            phoneApps = phone.map { it.activityInfo.packageName }.toSet() - tv.map { it.activityInfo.packageName }.toSet(),
        )
        TellypadLog.event("apps: %s installed", safe(apps.size))
        return apps
    }

    private fun query(category: String): List<ResolveInfo> = try {
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
    } catch (e: RuntimeException) {
        // The package service can die under a large query; the next change asks again.
        TellypadLog.failure(e, "apps: couldn't list apps")
        emptyList()
    }
}
