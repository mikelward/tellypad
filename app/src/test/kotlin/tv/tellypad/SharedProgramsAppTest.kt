package tv.tellypad

import android.app.Application
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.media.tv.TvContract
import android.media.tv.TvContract.PreviewPrograms
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.tellypad.apps.Opener
import tv.tellypad.apps.SharedPrograms
import tv.tellypad.apps.SharedWatching
import tv.tellypad.apps.Tellyport
import tv.tellypad.core.HomeApps
import tv.tellypad.core.SharedProgram
import tv.tellypad.core.TvApp
import tv.tellypad.core.Watchable

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SharedProgramsAppTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `SharedPrograms reads browsable PreviewPrograms rows when READ_TV_LISTINGS is granted`() {
        val cursor = MatrixCursor(
            arrayOf(
                PreviewPrograms.COLUMN_PACKAGE_NAME,
                PreviewPrograms.COLUMN_TITLE,
                PreviewPrograms.COLUMN_BROWSABLE,
                PreviewPrograms.COLUMN_THUMBNAIL_URI,
                PreviewPrograms.COLUMN_INTENT_URI,
                PreviewPrograms.COLUMN_RELEASE_DATE,
                PreviewPrograms.COLUMN_TYPE,
                PreviewPrograms.COLUMN_AVAILABILITY,
            ),
        ).apply {
            addRow(arrayOf<Any?>("bbc.iplayer.android", "Blue Planet", 1L, "https://example.invalid/bp.jpg", "https://www.bbc.co.uk/iplayer/episode/1", "2017", PreviewPrograms.TYPE_TV_SERIES.toLong(), PreviewPrograms.AVAILABILITY_AVAILABLE.toLong()))
            addRow(arrayOf<Any?>("com.amazon.amazonvideo.livingroom", "Paid Movie", 1L, null, "prime://paid", "2024", PreviewPrograms.TYPE_MOVIE.toLong(), PreviewPrograms.AVAILABILITY_PAID_CONTENT.toLong()))
            addRow(arrayOf<Any?>("bbc.iplayer.android", "Hidden Show", 0L, null, null, null, PreviewPrograms.TYPE_TV_SERIES.toLong(), PreviewPrograms.AVAILABILITY_AVAILABLE.toLong()))
            addRow(arrayOf<Any?>("com.google.android.youtube.tv", "Dune Clip", 1L, null, "yt://1", null, PreviewPrograms.TYPE_CLIP.toLong(), PreviewPrograms.AVAILABILITY_AVAILABLE.toLong()))
            addRow(arrayOf<Any?>("com.netflix.ninja", "Netflix Clip", 1L, null, "netflix://clip", null, PreviewPrograms.TYPE_CLIP.toLong(), PreviewPrograms.AVAILABILITY_AVAILABLE.toLong()))
        }
        val info = ProviderInfo().apply { authority = TvContract.AUTHORITY }
        Robolectric.buildContentProvider(FakePreviewProvider::class.java).create(info).get().cursor = cursor

        // Without permission, nothing is read.
        assertEquals(emptyList<SharedProgram>(), SharedPrograms(context).load())

        // With READ_TV_LISTINGS, browsable film/show rows and YouTube clips are returned, with paid availability respected.
        shadowOf(context).grantPermissions(SharedWatching.PERMISSION)
        val items = SharedPrograms(context).load()
        assertEquals(3, items.size)
        assertEquals("Blue Planet", items[0].title)
        assertEquals(true, items[0].included)
        assertEquals("https://www.bbc.co.uk/iplayer/episode/1", items[0].link)
        assertEquals("Paid Movie", items[1].title)
        assertEquals(false, items[1].included)
        assertEquals("Dune Clip", items[2].title)
        assertEquals(true, items[2].isClip)
    }

    @Test
    fun `SearchModel finds on-TV shared app rows locally even without a TMDB key`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val iplayer = TvApp("bbc.iplayer.android", "BBC iPlayer")
        val home = MutableStateFlow<HomeState?>(
            HomeState(
                apps = HomeApps(dock = listOf(iplayer), others = emptyList()),
                watching = emptyList(),
                searchesTitles = false,
            ),
        )
        val shared = listOf(
            SharedProgram(
                packageName = "bbc.iplayer.android",
                title = "Blue Planet",
                art = "https://example.invalid/bp.jpg",
                link = "https://www.bbc.co.uk/iplayer/episode/1",
                year = "2017",
                isMovie = false,
            ),
        )
        val model = SearchModel(
            home = home,
            searchable = flowOf(Searchable()),
            source = flowOf(null),
            watchable = flowOf(Watchable(home = "GB", packages = mapOf("iplayer" to "bbc.iplayer.android"))),
            scope = scope,
            sharedPrograms = flowOf(shared),
        )
        model.query.value = "blue"
        scope.advanceUntilIdle()

        val results = model.results.value
        assertEquals(1, results.titles.size)
        assertEquals("Blue Planet", results.titles.single().title.name)
        assertEquals("BBC iPlayer", results.titles.single().options.single().serviceName)
        assertEquals("https://www.bbc.co.uk/iplayer/episode/1", results.titles.single().options.single().directLink)
        assertEquals(false, results.hasTmdbTitles)
    }

    @Test
    fun `shared rows do not lock order before TMDB answers`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val iplayer = TvApp("bbc.iplayer.android", "BBC iPlayer")
        val home = MutableStateFlow<HomeState?>(
            HomeState(
                apps = HomeApps(dock = listOf(iplayer), others = emptyList()),
                watching = emptyList(),
                searchesTitles = true,
            ),
        )
        val tmdbSource = object : tv.tellypad.data.TitleSource {
            override suspend fun search(query: String): List<tv.tellypad.core.Title> = listOf(
                tv.tellypad.core.Title("movie/438631", "Dune", year = "2021"),
                tv.tellypad.core.Title("movie/693134", "Dune: Part Two", year = "2024"),
            )
            override suspend fun details(id: String): tv.tellypad.core.TitleDetails = tv.tellypad.core.TitleDetails()
        }
        val shared = listOf(
            SharedProgram("bbc.iplayer.android", "Dune Buggy Documentary", link = "iplayer://buggy", isMovie = true),
        )
        val model = SearchModel(
            home = home,
            searchable = flowOf(Searchable()),
            source = flowOf(tmdbSource),
            watchable = flowOf(Watchable(home = "GB", packages = mapOf("iplayer" to "bbc.iplayer.android"))),
            scope = scope,
            sharedPrograms = flowOf(shared),
        )
        model.query.value = "dune"
        scope.advanceUntilIdle()

        val results = model.results.value
        assertEquals(listOf("Dune", "Dune: Part Two", "Dune Buggy Documentary"), results.titles.map { it.title.name })
        assertTrue(results.hasTmdbTitles)
    }

    @Test
    fun `excluded shared rows before eligible ones do not crowd out SearchModel matches`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val netflix = TvApp("com.netflix.ninja", "Netflix")
        val iplayer = TvApp("bbc.iplayer.android", "BBC iPlayer")
        val home = MutableStateFlow<HomeState?>(
            HomeState(
                apps = HomeApps(dock = listOf(netflix, iplayer), others = emptyList()),
                watching = emptyList(),
                searchesTitles = false,
            ),
        )
        val excluded = (1..15).map { i ->
            SharedProgram("com.netflix.ninja", "Blue Show $i", link = "https://www.netflix.com/title/$i")
        }
        val eligible = SharedProgram("bbc.iplayer.android", "Blue Planet", link = "https://www.bbc.co.uk/iplayer/episode/1")
        val model = SearchModel(
            home = home,
            searchable = flowOf(Searchable()),
            source = flowOf(null),
            watchable = flowOf(Watchable(home = "GB", packages = mapOf("iplayer" to "bbc.iplayer.android"))),
            scope = scope,
            sharedPrograms = flowOf(excluded + eligible),
        )
        model.query.value = "blue"
        scope.advanceUntilIdle()

        assertEquals(listOf("Blue Planet"), model.results.value.titles.map { it.title.name })
    }

    @Test
    fun `Opener opens a shared program directLink pinned to its app`() = runTest {
        val packages = shadowOf(context.packageManager)
        val iplayer = ComponentName("bbc.iplayer.android", "bbc.iplayer.android.Main")
        packages.addActivityIfNotPresent(iplayer).exported = true
        packages.addIntentFilterForActivity(
            iplayer,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("https")
            },
        )
        shadowOf(context).checkActivities(true)
        val opener = Opener(context, Tellyport(context))

        assertTrue(opener.openTitle("bbc.iplayer.android", "Blue Planet", deepLinkUri = "https://www.bbc.co.uk/iplayer/episode/1"))
        val launched = shadowOf(context).nextStartedActivity
        assertEquals("bbc.iplayer.android", launched.`package`)
        assertEquals("https://www.bbc.co.uk/iplayer/episode/1", launched.dataString)
        assertNull(shadowOf(context).nextStartedActivity)
    }

    @Test
    fun `SharedPrograms joins preview channel display names from TvContract Channels`() {
        val channels = MatrixCursor(
            arrayOf(
                android.provider.BaseColumns._ID,
                TvContract.Channels.COLUMN_PACKAGE_NAME,
                TvContract.Channels.COLUMN_TYPE,
                TvContract.Channels.COLUMN_DISPLAY_NAME,
            ),
        ).apply {
            addRow(arrayOf<Any?>(10L, "bbc.iplayer.android", TvContract.Channels.TYPE_PREVIEW, "Trending on iPlayer"))
            addRow(arrayOf<Any?>(11L, "bbc.iplayer.android", TvContract.Channels.TYPE_PREVIEW, "Drama"))
            // Non-preview channel and another app's channel must not match.
            addRow(arrayOf<Any?>(12L, "bbc.iplayer.android", TvContract.Channels.TYPE_DVB_T, "BBC One"))
            addRow(arrayOf<Any?>(13L, "com.other.app", TvContract.Channels.TYPE_PREVIEW, "Other Row"))
        }
        val programs = MatrixCursor(
            arrayOf(
                PreviewPrograms.COLUMN_PACKAGE_NAME,
                PreviewPrograms.COLUMN_CHANNEL_ID,
                PreviewPrograms.COLUMN_TITLE,
                PreviewPrograms.COLUMN_BROWSABLE,
                PreviewPrograms.COLUMN_INTENT_URI,
                PreviewPrograms.COLUMN_TYPE,
            ),
        ).apply {
            addRow(arrayOf<Any?>("bbc.iplayer.android", 10L, "Blue Planet", 1L, "iplayer://bp", PreviewPrograms.TYPE_TV_SERIES.toLong()))
            addRow(arrayOf<Any?>("bbc.iplayer.android", 11L, "Happy Valley", 1L, "iplayer://hv", PreviewPrograms.TYPE_TV_SERIES.toLong()))
            addRow(arrayOf<Any?>("bbc.iplayer.android", 12L, "News", 1L, "iplayer://news", PreviewPrograms.TYPE_TV_SERIES.toLong()))
            addRow(arrayOf<Any?>("bbc.iplayer.android", 13L, "Cross Pkg", 1L, "iplayer://x", PreviewPrograms.TYPE_TV_SERIES.toLong()))
        }
        val info = ProviderInfo().apply { authority = TvContract.AUTHORITY }
        val provider = Robolectric.buildContentProvider(FakePreviewProvider::class.java).create(info).get()
        provider.channelsCursor = channels
        provider.cursor = programs
        shadowOf(context).grantPermissions(SharedWatching.PERMISSION)

        val items = SharedPrograms(context).load()
        assertEquals(
            listOf(
                "Blue Planet" to "Trending on iPlayer",
                "Happy Valley" to "Drama",
                "News" to null,
                "Cross Pkg" to null,
            ),
            items.map { it.title to it.rowName },
        )
    }

    class FakePreviewProvider : ContentProvider() {
        var cursor: Cursor? = null
        var channelsCursor: Cursor? = null
        override fun onCreate(): Boolean = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, sa: Array<out String>?, so: String?): Cursor? =
            if (uri == TvContract.Channels.CONTENT_URI) channelsCursor else cursor
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}
