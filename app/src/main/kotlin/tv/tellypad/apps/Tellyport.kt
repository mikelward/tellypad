package tv.tellypad.apps

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import androidx.annotation.WorkerThread
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tv.tellypad.core.TellypadLog
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tellyport, by the same developer, switches the TV's VPN and location to an app's region and then
 * opens it. It says which apps have a region, once the user lets Tellypad ask.
 */
open class Tellyport(private val context: Context, private val dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    /** What to call and what to be allowed, which differ between Tellyport's Play and debug builds. */
    data class Install(val packageName: String) {
        val permission = "$packageName.permission.OPEN_APPS"
        val apps: Uri = Uri.parse("content://$packageName.apps/apps")
    }

    /** The [apps] with a region that [from] gave, when [changes] had been counted. */
    private data class Answer(val from: Install, val apps: Set<String>, val changes: Int)

    private val loading = Mutex()

    /** Counts what makes an earlier answer out of date, even one still on its way. */
    private val changes = AtomicInteger()

    /** The last good answer, better than none when Tellyport won't say. Null until there's one. */
    @Volatile private var last: Answer? = null
    private var watching: Install? = null

    private val observer = object : ContentObserver(null) {
        override fun onChange(selfChange: Boolean) = refresh()
    }

    @WorkerThread
    open fun installed(): Install? = PACKAGES.firstOrNull { name ->
        try {
            context.packageManager.getPackageInfo(name, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            // The usual answer: most people don't have it.
            TellypadLog.failure(e, "tellyport: %s isn't installed", name)
            false
        }
    }?.let(::Install)

    @WorkerThread
    fun isAllowed(install: Install): Boolean = context.checkSelfPermission(install.permission) == PackageManager.PERMISSION_GRANTED

    /** Asks again next time: Home came up, or the user changed what Tellypad may ask. */
    fun refresh() {
        changes.incrementAndGet()
    }

    /**
     * What opens [packageName] in its region, or null if it has none and should just open. If
     * Tellyport won't say, it's asked to open the app: it just opens one that has no region.
     */
    suspend fun intentFor(packageName: String): Intent? = withContext(dispatcher) {
        val install = installed()?.takeIf(::isAllowed) ?: return@withContext null
        val apps = loading.withLock { appsWithRegion(install) }
        if (apps != null && packageName !in apps) return@withContext null
        Intent(ACTION).setPackage(install.packageName).putExtra(Intent.EXTRA_PACKAGE_NAME, packageName)
    }

    /** Has the answer ready, so opening an app doesn't wait for Tellyport to start. */
    suspend fun prepare() = withContext(dispatcher) {
        refresh()
        val install = installed()?.takeIf(::isAllowed) ?: return@withContext
        loading.withLock { appsWithRegion(install) }
        Unit
    }

    /** Null if [install] has never said. Call with [loading] held. */
    private fun appsWithRegion(install: Install): Set<String>? {
        // Another install's answer isn't this one's.
        val earlier = last?.takeIf { it.from == install }
        if (earlier?.changes == changes.get()) return earlier.apps
        val apps = try {
            // Watched before asking, so a change in between isn't missed.
            watch(install)
            val asOf = changes.get()
            query(install)?.also { last = Answer(install, it, asOf) }
        } catch (e: SecurityException) {
            TellypadLog.failure(e, "tellyport: not allowed to ask for its apps")
            null
        } catch (e: RuntimeException) {
            TellypadLog.failure(e, "tellyport: couldn't ask for its apps")
            null
        }
        if (apps == null) {
            TellypadLog.warning("tellyport: didn't say which apps have a region, so using %s", safe(if (earlier == null) "Tellyport for all" else "its last answer"))
            return earlier?.apps
        }
        TellypadLog.event("tellyport: %s apps have a region", safe(apps.size))
        return apps
    }

    private fun watch(install: Install) {
        if (watching == install) return
        context.contentResolver.unregisterContentObserver(observer)
        watching = null
        context.contentResolver.registerContentObserver(install.apps, false, observer)
        watching = install
    }

    private fun query(install: Install): Set<String>? =
        context.contentResolver.query(install.apps, null, null, null, null)?.use { rows ->
            val column = rows.getColumnIndex(COLUMN_PACKAGE)
            if (column < 0) return null
            generateSequence { if (rows.moveToNext()) rows else null }.mapNotNull { it.getString(column)?.trim()?.ifEmpty { null } }.toSet()
        }

    private companion object {
        val PACKAGES = listOf("tv.tellyport", "tv.tellyport.debug")
        const val ACTION = "tv.tellyport.action.OPEN_APP_IN_REGION"
        const val COLUMN_PACKAGE = "package_name"
    }
}
