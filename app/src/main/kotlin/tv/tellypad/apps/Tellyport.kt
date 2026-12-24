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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tv.tellypad.core.TellypadLog
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tellyport, by the same developer, switches the TV's VPN and location to an app's region and then
 * opens it. It says which apps have a region (and each region's name and country) and which region
 * is active now, once the user lets Tellypad ask.
 */
open class Tellyport(private val context: Context, private val dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    /** What to call and what to be allowed, which differ between Tellyport's Play and debug builds. */
    data class Install(val packageName: String) {
        val permission = "$packageName.permission.OPEN_APPS"
        val apps: Uri = Uri.parse("content://$packageName.apps/apps")
        val active: Uri = Uri.parse("content://$packageName.apps/active")
    }

    /** A Tellyport profile's ISO country code (e.g. `US`), display name (e.g. `New York`), and optional profile ID. */
    data class Region(val country: String, val name: String, val profileId: String? = null)

    /** The [apps] with a region that [from] gave, when [changes] had been counted. */
    private data class Answer(
        val from: Install,
        val apps: Set<String>,
        val regions: Map<String, List<Region>>,
        val active: Region?,
        val changes: Int,
    )

    private val loading = Mutex()

    /** Counts what makes an earlier answer out of date, even one still on its way. */
    private val changes = AtomicInteger()

    /** The last good answer, better than none when Tellyport won't say. Null until there's one. */
    @Volatile private var last: Answer? = null
    private var watching: Install? = null

    private val _regions = MutableStateFlow<Map<String, List<Region>>>(emptyMap())
    /** Each mapped app's regions (one or more), by package name. Empty until Tellyport reports them. */
    val regions: StateFlow<Map<String, List<Region>>> = _regions.asStateFlow()

    private val _activeRegion = MutableStateFlow<Region?>(null)
    /** The currently active Tellyport region, or null when none is active or Tellyport isn't allowed. */
    val activeRegion: StateFlow<Region?> = _activeRegion.asStateFlow()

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
     * What opens [packageName] in its region (optionally at [linkUri] and in a specific [profileId]),
     * or null if it has none and should just open. If Tellyport won't say, it's asked to open the
     * app: it just opens one that has no region.
     */
    suspend fun intentFor(packageName: String, linkUri: String? = null, profileId: String? = null): Intent? = withContext(dispatcher) {
        val install = installed()?.takeIf(::isAllowed) ?: return@withContext null
        val apps = loading.withLock { appsWithRegion(install) }
        if (apps != null && packageName !in apps) return@withContext null
        Intent(ACTION)
            .setPackage(install.packageName)
            .putExtra(Intent.EXTRA_PACKAGE_NAME, packageName)
            .apply {
                val link = linkUri?.trim()?.ifEmpty { null }
                if (link != null) putExtra(EXTRA_LINK_URI, link)
                val profile = profileId?.trim()?.ifEmpty { null }
                if (profile != null) putExtra(EXTRA_PROFILE_ID, profile)
            }
    }

    /** Has the answer ready, so opening an app doesn't wait for Tellyport to start. */
    suspend fun prepare() = withContext(dispatcher) {
        refresh()
        val install = installed()?.takeIf(::isAllowed)
        if (install == null) {
            _regions.value = emptyMap()
            _activeRegion.value = null
            return@withContext
        }
        loading.withLock { appsWithRegion(install) }
        Unit
    }

    /** Null if [install] has never said. Call with [loading] held. */
    private fun appsWithRegion(install: Install): Set<String>? {
        // Another install's answer isn't this one's.
        val earlier = last?.takeIf { it.from == install }
        if (earlier?.changes == changes.get()) return earlier.apps
        val queried = try {
            // Watched before asking, so a change in between isn't missed.
            watch(install)
            val asOf = changes.get()
            queryApps(install)?.let { (apps, regions) ->
                val active = queryActive(install)
                Answer(install, apps, regions, active, asOf).also {
                    last = it
                    _regions.value = regions
                    _activeRegion.value = active
                }
            }
        } catch (e: SecurityException) {
            TellypadLog.failure(e, "tellyport: not allowed to ask for its apps")
            null
        } catch (e: RuntimeException) {
            TellypadLog.failure(e, "tellyport: couldn't ask for its apps")
            null
        }
        if (queried == null) {
            TellypadLog.warning("tellyport: didn't say which apps have a region, so using %s", safe(if (earlier == null) "Tellyport for all" else "its last answer"))
            return earlier?.apps
        }
        TellypadLog.event("tellyport: %s apps have a region", safe(queried.apps.size))
        return queried.apps
    }

    private fun watch(install: Install) {
        if (watching == install) return
        context.contentResolver.unregisterContentObserver(observer)
        watching = null
        context.contentResolver.registerContentObserver(install.apps, false, observer)
        context.contentResolver.registerContentObserver(install.active, false, observer)
        watching = install
    }

    private fun queryApps(install: Install): Pair<Set<String>, Map<String, List<Region>>>? =
        context.contentResolver.query(install.apps, null, null, null, null)?.use { rows ->
            val pkgCol = rows.getColumnIndex(COLUMN_PACKAGE)
            if (pkgCol < 0) return null
            val codeCol = rows.getColumnIndex(COLUMN_REGION_CODE)
            val nameCol = rows.getColumnIndex(COLUMN_REGION_NAME)
            val profileCol = rows.getColumnIndex(COLUMN_PROFILE_ID)
            val apps = mutableSetOf<String>()
            val regions = linkedMapOf<String, MutableList<Region>>()
            while (rows.moveToNext()) {
                val pkg = rows.getString(pkgCol)?.trim()?.ifEmpty { null } ?: continue
                apps += pkg
                if (codeCol >= 0 && nameCol >= 0) {
                    val code = rows.getString(codeCol)?.trim()?.uppercase()?.ifEmpty { null }
                    val name = rows.getString(nameCol)?.trim()?.ifEmpty { null }
                    val profileId = if (profileCol >= 0) rows.getString(profileCol)?.trim()?.ifEmpty { null } else null
                    if (code != null && name != null) {
                        val list = regions.getOrPut(pkg) { mutableListOf() }
                        val region = Region(code, name, profileId)
                        if (list.none { it.profileId == region.profileId && it.country == region.country && it.name == region.name }) {
                            list += region
                        }
                    }
                }
            }
            apps to regions
        }

    private fun queryActive(install: Install): Region? = try {
        context.contentResolver.query(install.active, null, null, null, null)?.use { rows ->
            val codeCol = rows.getColumnIndex(COLUMN_REGION_CODE)
            val nameCol = rows.getColumnIndex(COLUMN_REGION_NAME)
            val profileCol = rows.getColumnIndex(COLUMN_PROFILE_ID)
            if (codeCol < 0 || nameCol < 0 || !rows.moveToFirst()) return null
            val code = rows.getString(codeCol)?.trim()?.uppercase()?.ifEmpty { null } ?: return null
            val name = rows.getString(nameCol)?.trim()?.ifEmpty { null } ?: return null
            val profileId = if (profileCol >= 0) rows.getString(profileCol)?.trim()?.ifEmpty { null } else null
            Region(code, name, profileId)
        }
    } catch (e: RuntimeException) {
        TellypadLog.failure(e, "tellyport: couldn't read active region")
        null
    }

    companion object {
        val PACKAGES = listOf("tv.tellyport", "tv.tellyport.debug")
        const val ACTION = "tv.tellyport.action.OPEN_APP_IN_REGION"
        const val EXTRA_PROFILE_ID = "tv.tellyport.extra.PROFILE_ID"
        const val EXTRA_LINK_URI = "tv.tellyport.extra.LINK_URI"
        const val COLUMN_PACKAGE = "package_name"
        const val COLUMN_REGION_CODE = "region_code"
        const val COLUMN_REGION_NAME = "region_name"
        const val COLUMN_PROFILE_ID = "profile_id"
    }
}
