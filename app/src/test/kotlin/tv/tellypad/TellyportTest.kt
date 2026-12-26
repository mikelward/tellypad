package tv.tellypad

import android.app.Application
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.database.MatrixCursor
import android.media.tv.TvContract
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import tv.tellypad.apps.Opener
import tv.tellypad.apps.Tellyport
import tv.tellypad.core.LiveChannel
import tv.tellypad.core.WatchItem

@RunWith(RobolectricTestRunner::class)
class TellyportTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val packages = shadowOf(context.packageManager)
    private val tellyport = Tellyport(context)
    private val opener = Opener(context, tellyport)

    class Apps : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): MatrixCursor? {
            if (uri.lastPathSegment == "active") {
                if (broken) throw IllegalStateException("broken")
                val active = activeRegion ?: return MatrixCursor(arrayOf("region_code", "region_name", "profile_id", "profile_icon"))
                return MatrixCursor(arrayOf("region_code", "region_name", "profile_id", "profile_icon")).apply {
                    addRow(arrayOf(active.country, active.name, active.profileId, active.icon))
                }
            }
            if (uri.lastPathSegment == "profiles" && !legacyProfilesFallback) {
                return MatrixCursor(arrayOf("region_code", "region_name", "profile_id", "profile_icon")).apply {
                    configuredProfiles.forEach { p -> addRow(arrayOf(p.country, p.name, p.profileId, p.icon)) }
                }
            }
            asked++
            val answer = mapped
            val regions = mappedRegions
            whileAsked()
            if (broken) throw IllegalStateException("broken")
            return if (regions.isEmpty()) {
                MatrixCursor(arrayOf("package_name")).apply { answer.forEach { addRow(arrayOf(it)) } }
            } else {
                MatrixCursor(arrayOf("package_name", "region_code", "region_name", "profile_id", "profile_icon")).apply {
                    answer.forEach { pkg ->
                        val list = regions[pkg].orEmpty()
                        if (list.isEmpty()) {
                            addRow(arrayOf(pkg, null, null, null, null))
                        } else {
                            list.forEach { r -> addRow(arrayOf(pkg, r.country, r.name, r.profileId, r.icon)) }
                        }
                    }
                }
            }
        }
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int {
            if (uri.lastPathSegment == "home") {
                if (broken) throw IllegalStateException("broken")
                saidHome += values?.getAsBoolean("showing") to values?.getAsString("package_name")
                return 1
            }
            if (uri.lastPathSegment != "apps") return 0
            val pkg = values?.getAsString("package_name") ?: return 0
            val profileId = values.getAsString("profile_id")
            assignedUpdates += pkg to profileId
            val match = configuredProfiles.firstOrNull { it.profileId == profileId }
            mappedRegions = if (match == null) {
                mappedRegions - pkg
            } else {
                mappedRegions + (pkg to listOf(match))
            }
            mapped = if (match == null) mapped - pkg else (mapped + pkg).distinct()
            return 1
        }
    }

    companion object {
        private var mapped = listOf<String>()
        private var mappedRegions = mapOf<String, List<Tellyport.Region>>()
        private var activeRegion: Tellyport.Region? = null
        private var configuredProfiles = listOf<Tellyport.Region>()
        private var assignedUpdates = mutableListOf<Pair<String, String?>>()
        private var saidHome = mutableListOf<Pair<Boolean?, String?>>()
        private var legacyProfilesFallback = false
        private var broken = false
        private var asked = 0
        private var whileAsked = {}
    }

    @Before
    fun setUp() {
        mapped = listOf("hulu")
        mappedRegions = emptyMap()
        activeRegion = null
        configuredProfiles = emptyList()
        assignedUpdates.clear()
        saidHome.clear()
        legacyProfilesFallback = false
        broken = false
        asked = 0
        whileAsked = {}
        shadowOf(context).checkActivities(true)
        listOf("hulu", "plex").forEach { install(it, Intent.ACTION_MAIN, Intent.CATEGORY_LEANBACK_LAUNCHER) }
    }

    private fun install(packageName: String, action: String, category: String) {
        val name = ComponentName(packageName, "$packageName.Main")
        packages.addActivityIfNotPresent(name)
        packages.addIntentFilterForActivity(name, IntentFilter(action).apply { addCategory(category) })
    }

    private fun installTellyport(name: String = "tv.tellyport", opens: Boolean = true) {
        packages.installPackage(PackageInfo().apply { packageName = name })
        if (opens) install(name, "tv.tellyport.action.OPEN_APP_IN_REGION", Intent.CATEGORY_DEFAULT)
        Robolectric.setupContentProvider(Apps::class.java, "$name.apps")
        shadowOf(context).grantPermissions("$name.permission.OPEN_APPS")
    }

    private fun opened(): Intent = shadowOf(context).nextStartedActivity

    @Test
    fun `an app with a region opens through Tellyport, and others as usual`() = runTest {
        installTellyport()
        assertTrue(opener.openApp("hulu"))
        opened().run {
            assertEquals("tv.tellyport", `package`)
            assertEquals("hulu", getStringExtra(Intent.EXTRA_PACKAGE_NAME))
        }
        assertTrue(opener.openApp("plex"))
        assertEquals("plex", opened().component?.packageName)
        assertEquals(1, asked)
    }

    @Test
    fun `resuming or searching an app with a region goes through Tellyport with its link`() = runTest {
        installTellyport("tv.tellyport.debug")
        assertTrue(opener.resume(WatchItem("hulu", "The Kitchen", link = "https://example.com/watch/1"), profileId = "ny"))
        opened().run {
            assertEquals("tv.tellyport.debug", `package`)
            assertEquals("ny", getStringExtra(Tellyport.EXTRA_PROFILE_ID))
            assertEquals("https://example.com/watch/1", getStringExtra(Tellyport.EXTRA_LINK_URI))
        }
        install("hulu", Intent.ACTION_SEARCH, Intent.CATEGORY_DEFAULT)
        assertTrue(opener.searchIn("hulu", "kitchen", profileId = "ny"))
        opened().run {
            assertEquals("tv.tellyport.debug", `package`)
            assertEquals("ny", getStringExtra(Tellyport.EXTRA_PROFILE_ID))
            assertTrue(getStringExtra(Tellyport.EXTRA_LINK_URI)?.contains("kitchen") == true)
        }
    }

    @Test
    fun `search in region sends the first intent the app actually exports`() = runTest {
        installTellyport()
        // Mobile Prime Video with only web-search VIEW exported (no ACTION_SEARCH): skips ACTION_SEARCH.
        val prime = ComponentName("com.amazon.avod.thirdpartyclient", "com.amazon.avod.thirdpartyclient.Main")
        packages.addActivityIfNotPresent(prime).exported = true
        packages.addIntentFilterForActivity(
            prime,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("https")
                addDataAuthority("www.primevideo.com", null)
            },
        )
        assertTrue(opener.searchIn("com.amazon.avod.thirdpartyclient", "reacher", profileId = "ny"))
        val primeLink = Intent.parseUri(opened().getStringExtra(Tellyport.EXTRA_LINK_URI), Intent.URI_INTENT_SCHEME)
        assertEquals(Intent.ACTION_VIEW, primeLink.action)
        assertEquals("https://www.primevideo.com/search?phrase=reacher", primeLink.dataString)

        // Netflix with only ACTION_SEARCH exported (no ACTION_VIEW): skips ACTION_VIEW.
        val netflix = ComponentName("com.netflix.ninja", "com.netflix.ninja.Main")
        packages.addActivityIfNotPresent(netflix).exported = true
        packages.addIntentFilterForActivity(
            netflix,
            IntentFilter(Intent.ACTION_SEARCH).apply { addCategory(Intent.CATEGORY_DEFAULT) },
        )
        assertTrue(opener.searchIn("com.netflix.ninja", "reacher", profileId = "ny"))
        val netflixLink = Intent.parseUri(opened().getStringExtra(Tellyport.EXTRA_LINK_URI), Intent.URI_INTENT_SCHEME)
        assertEquals(Intent.ACTION_SEARCH, netflixLink.action)
        assertEquals("reacher", netflixLink.getStringExtra(android.app.SearchManager.QUERY))
    }

    @Test
    fun `a live channel from an app with a region opens in that app through Tellyport`() = runTest {
        installTellyport()
        assertTrue(opener.openLiveChannel(LiveChannel(7, name = "ABC 7", packageName = "hulu", link = "https://example.com/live/7")))
        opened().run {
            assertEquals("tv.tellyport", `package`)
            assertEquals("hulu", getStringExtra(Intent.EXTRA_PACKAGE_NAME))
            assertEquals("https://example.com/live/7", getStringExtra(Tellyport.EXTRA_LINK_URI))
        }
        // Without a link of its own, the app is still told which channel.
        assertTrue(opener.openLiveChannel(LiveChannel(7, name = "ABC 7", packageName = "hulu")))
        val link = Intent.parseUri(opened().getStringExtra(Tellyport.EXTRA_LINK_URI), Intent.URI_INTENT_SCHEME)
        assertEquals(TvContract.buildChannelUri(7), link.data)
    }

    @Test
    fun `a live channel the TV can't tune to opens its app's link, or else the app`() = runTest {
        val channel = LiveChannel(7, name = "Moonbase", packageName = "plex", link = "https://example.com/live/7")
        assertTrue(opener.openLiveChannel(channel))
        assertEquals("plex", opened().component?.packageName)
        val name = ComponentName("plex", "plex.Main")
        packages.addIntentFilterForActivity(
            name,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("https")
            },
        )
        assertTrue(opener.openLiveChannel(channel))
        opened().run {
            assertEquals("https://example.com/live/7", dataString)
            assertEquals("plex", `package`)
        }
        assertFalse(opener.openLiveChannel(LiveChannel(8, name = "Gone", packageName = "gone")))
    }

    @Test
    fun `reads each app's regions (including multiple per app) and the active region from Tellyport`() = runTest {
        mapped = listOf("hulu", "netflix")
        mappedRegions = mapOf(
            "hulu" to listOf(Tellyport.Region("US", "New York", "ny")),
            "netflix" to listOf(
                Tellyport.Region("GB", "London", "ldn"),
                Tellyport.Region("US", "New York", "ny"),
            ),
        )
        activeRegion = Tellyport.Region("GB", "London")
        installTellyport()
        tellyport.prepare()
        assertEquals(mappedRegions, tellyport.regions.value)
        assertEquals(Tellyport.Region("GB", "London"), tellyport.activeRegion.value)

        assertTrue(opener.openApp("netflix", profileId = "ldn"))
        opened().run {
            assertEquals("netflix", getStringExtra(Intent.EXTRA_PACKAGE_NAME))
            assertEquals("ldn", getStringExtra(Tellyport.EXTRA_PROFILE_ID))
        }

        activeRegion = Tellyport.Region("US", "New York")
        context.contentResolver.notifyChange(Uri.parse("content://tv.tellyport.apps/active"), null)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        tellyport.intentFor("hulu")
        assertEquals(Tellyport.Region("US", "New York"), tellyport.activeRegion.value)
    }

    @Test
    fun `without Tellyport or its permission, apps just open`() = runTest {
        assertNull(tellyport.intentFor("hulu"))
        installTellyport()
        shadowOf(context).denyPermissions("tv.tellyport.permission.OPEN_APPS")
        assertTrue(opener.openApp("hulu"))
        assertEquals("hulu", opened().component?.packageName)
        assertEquals(0, asked)
    }

    @Test
    fun `an app isn't opened in the wrong region when Tellyport won't open it`() = runTest {
        installTellyport(opens = false)
        assertFalse(opener.openApp("hulu"))
        assertNull(shadowOf(context).nextStartedActivity)
    }

    @Test
    fun `a change is picked up, and a failure keeps the last answer`() = runTest {
        installTellyport()
        tellyport.prepare()
        mapped = listOf("plex")
        context.contentResolver.notifyChange(Uri.parse("content://tv.tellyport.apps/apps"), null)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertNull(tellyport.intentFor("hulu"))
        broken = true
        tellyport.refresh()
        assertEquals("tv.tellyport", tellyport.intentFor("plex")?.`package`)
        assertNull(tellyport.intentFor("hulu"))
    }

    @Test
    fun `when Tellyport has never said which apps have a region, it opens them all`() = runTest {
        installTellyport()
        broken = true
        assertTrue(opener.openApp("plex"))
        assertEquals("tv.tellyport", opened().`package`)
        // It answered, with none.
        broken = false
        mapped = emptyList()
        assertTrue(opener.openApp("hulu"))
        assertEquals("hulu", opened().component?.packageName)
    }

    @Test
    fun `a change while Tellyport is answering isn't missed`() = runTest {
        installTellyport()
        whileAsked = {
            whileAsked = {}
            mapped = listOf("hulu", "plex")
            tellyport.refresh()
        }
        tellyport.prepare()
        assertEquals("tv.tellyport", tellyport.intentFor("plex")?.`package`)
    }

    @Test
    fun `one build's answer isn't used for the other`() = runTest {
        installTellyport("tv.tellyport.debug")
        assertNull(tellyport.intentFor("plex"))
        installTellyport()
        broken = true
        assertEquals("tv.tellyport", tellyport.intentFor("plex")?.`package`)
    }

    @Test
    fun `an explicit profileId opens even an unmapped app through Tellyport`() = runTest {
        installTellyport()
        mapped = listOf("hulu")
        assertNull(tellyport.intentFor("com.netflix.ninja"))
        val intent = tellyport.intentFor("com.netflix.ninja", linkUri = "https://www.netflix.com/title/1", profileId = "jp")
        assertEquals("tv.tellyport", intent?.`package`)
        assertEquals("com.netflix.ninja", intent?.getStringExtra(Intent.EXTRA_PACKAGE_NAME))
        assertEquals("jp", intent?.getStringExtra(Tellyport.EXTRA_PROFILE_ID))
        assertEquals("https://www.netflix.com/title/1", intent?.getStringExtra(Tellyport.EXTRA_LINK_URI))
    }

    @Test
    fun `reads configured profiles and assigns or clears an app's profile`() = runTest {
        val london = Tellyport.Region("GB", "London", "ldn")
        val ny = Tellyport.Region("US", "New York", "ny")
        configuredProfiles = listOf(london, ny)
        installTellyport()
        tellyport.prepare()
        assertEquals(listOf(london, ny), tellyport.profiles.value)

        assertTrue(tellyport.assignProfile("plex", "ny"))
        assertEquals(listOf("plex" to "ny"), assignedUpdates)
        assertEquals(listOf(ny), tellyport.regions.value["plex"])

        assertTrue(tellyport.assignProfile("plex", null))
        assertEquals(listOf("plex" to "ny", "plex" to null), assignedUpdates)
        assertNull(tellyport.regions.value["plex"])
    }

    @Test
    fun `says when Home is showing and which app it left for, only once allowed`() = runTest {
        packages.installPackage(PackageInfo().apply { packageName = "tv.tellyport" })
        Robolectric.setupContentProvider(Apps::class.java, "tv.tellyport.apps")
        tellyport.sayHome(showing = true, opened = null)
        assertEquals(emptyList<Pair<Boolean?, String?>>(), saidHome)

        installTellyport()
        tellyport.sayHome(showing = true, opened = null)
        tellyport.sayHome(showing = false, opened = "plex")
        assertEquals(listOf<Pair<Boolean?, String?>>(true to null, false to "plex"), saidHome)
        // Not being able to say so doesn't stop Home.
        broken = true
        tellyport.sayHome(showing = true, opened = null)
    }

    @Test
    fun `an app's Tellyport settings open at that app, even before Tellypad is allowed to ask`() = runTest {
        val opening = mutableListOf<String?>()
        val opener = Opener(context, tellyport, onOpening = { opening += it })
        assertFalse(opener.openTellyportSettings("hulu"))
        packages.installPackage(PackageInfo().apply { packageName = "tv.tellyport" })
        install("tv.tellyport", Tellyport.ACTION_APP_SETTINGS, Intent.CATEGORY_DEFAULT)
        assertTrue(opener.openTellyportSettings("hulu"))
        opened().run {
            assertEquals(Tellyport.ACTION_APP_SETTINGS, action)
            assertEquals("tv.tellyport", `package`)
            assertEquals("hulu", getStringExtra(Intent.EXTRA_PACKAGE_NAME))
        }
        // Tellyport is what's opening, not the app.
        assertEquals(listOf<String?>("tv.tellyport"), opening)
    }

    @Test
    fun `an older Tellyport without a page for an app just opens`() = runTest {
        installTellyport()
        install("tv.tellyport", Intent.ACTION_MAIN, Intent.CATEGORY_LEANBACK_LAUNCHER)
        assertTrue(opener.openTellyportSettings("hulu"))
        assertEquals(Intent.ACTION_MAIN, opened().action)
    }

    @Test
    fun `knows which app it's opening, and forgets one that didn't open`() = runTest {
        val opening = mutableListOf<String?>()
        val opener = Opener(context, tellyport, onOpening = { opening += it })
        assertTrue(opener.openApp("plex"))
        assertEquals(listOf<String?>("plex"), opening)
        opening.clear()
        // Through Tellyport, it's still the app that counts.
        installTellyport()
        assertTrue(opener.openApp("hulu"))
        assertEquals(listOf<String?>("hulu"), opening)
        opening.clear()
        assertFalse(opener.openGoogleHome())
        assertFalse(opener.openAppInfo("plex"))
        assertNull(opening.last())
    }

    @Test
    fun `ignores older Tellyport builds that return app rows for profiles`() = runTest {
        val london = Tellyport.Region("GB", "London", "ldn")
        mappedRegions = mapOf("hulu" to listOf(london))
        legacyProfilesFallback = true
        installTellyport()
        tellyport.prepare()
        assertEquals(listOf(london), tellyport.regions.value["hulu"])
        assertEquals(emptyList<Tellyport.Region>(), tellyport.profiles.value)
    }

    @Test
    fun `reads custom profile icons from apps, active, and profiles`() = runTest {
        val london = Tellyport.Region("GB", "London", "ldn", icon = "🏠")
        val ny = Tellyport.Region("US", "New York", "ny", icon = "🗽")
        mapped = listOf("hulu")
        mappedRegions = mapOf("hulu" to listOf(ny))
        activeRegion = london
        configuredProfiles = listOf(london, ny)
        installTellyport()
        tellyport.prepare()
        assertEquals(listOf(ny), tellyport.regions.value["hulu"])
        assertEquals(london, tellyport.activeRegion.value)
        assertEquals(listOf(london, ny), tellyport.profiles.value)
    }

    @Test
    fun `reports isInstalled when Tellyport is present even before OPEN_APPS is granted`() = runTest {
        tellyport.prepare()
        assertFalse(tellyport.isInstalled.value)

        packages.installPackage(PackageInfo().apply { packageName = "tv.tellyport" })
        tellyport.prepare()
        assertTrue(tellyport.isInstalled.value)
        assertNull(tellyport.activeRegion.value)

        packages.removePackage("tv.tellyport")
        tellyport.prepare()
        assertFalse(tellyport.isInstalled.value)
    }
}
