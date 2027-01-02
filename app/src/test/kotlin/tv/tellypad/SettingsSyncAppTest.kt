package tv.tellypad

import android.content.Context
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.core.AppSort
import tv.tellypad.core.CloudSettings
import tv.tellypad.core.SettingsBundle
import tv.tellypad.core.SettingsSync
import tv.tellypad.core.SyncDecision
import tv.tellypad.data.CloudSettingsStore
import tv.tellypad.data.FirebaseSettingsSync
import tv.tellypad.data.SettingsSyncClient
import tv.tellypad.data.SyncSignInResult
import tv.tellypad.data.SyncStatus
import tv.tellypad.data.SyncUser

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-television-xhdpi", application = TestTellypadApp::class)
class SettingsSyncAppTest {
    @get:Rule
    val compose = createAndroidComposeRule<SettingsActivity>()

    @Test
    fun `FirebaseSettingsSync pushes local keys and pulls newer remote settings without wiping device state`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestTellypadApp>()
        val store = InMemoryCloudStore()
        val sync = FirebaseSettingsSync(
            context = app,
            home = app.home,
            scope = app.appScope,
            store = store,
            now = { 10_000L },
            firebaseAvailable = { true },
            webClientId = { "web-client-id" },
        )

        // Device-local preference + portable API key.
        app.home.setHomeButton(true)
        app.home.setTmdbKey("local-tmdb")
        compose.waitFor { runBlocking { app.home.state.first().tmdbKey == "local-tmdb" && app.home.state.first().homeButton } }

        // First sync pushes local settings to empty cloud store.
        assertTrue(sync.syncForUid("uid-1"))
        assertEquals("local-tmdb", store.docs["uid-1"]?.bundle?.tmdbKey)
        assertTrue(sync.status.value is SyncStatus.Synced)

        // A newer remote snapshot from another TV pulls cleanly and keeps device-local homeButton.
        val newerStamp = app.home.state.first().settingsUpdatedAtMillis + 5_000L
        store.docs["uid-1"] = CloudSettings(
            SettingsBundle.decode(
                SettingsBundle.encode(
                    SettingsBundle(tmdbKey = "cloud-tmdb", omdbKey = "cloud-omdb", appSort = AppSort.NAME),
                ),
            )!!,
            updatedAtMillis = newerStamp,
        )
        assertTrue(sync.syncForUid("uid-1"))
        val updated = app.home.state.first()
        assertEquals("cloud-tmdb", updated.tmdbKey)
        assertEquals("cloud-omdb", updated.omdbKey)
        assertEquals(AppSort.NAME, updated.appSort)
        assertTrue(updated.homeButton)
    }

    @Test
    fun `FirebaseSettingsSync revalidates local revision and preserves a concurrent local edit during pull`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestTellypadApp>()
        app.home.setTmdbKey("initial-key")
        compose.waitFor { runBlocking { app.home.state.first().tmdbKey == "initial-key" } }
        val initialStamp = app.home.state.first().settingsUpdatedAtMillis

        val store = InMemoryCloudStore()
        // Remote is slightly newer than initialStamp, but older than the concurrent edit we simulate mid-reconcile.
        store.docs["uid-1"] = CloudSettings(
            SettingsBundle.decode(SettingsBundle.encode(SettingsBundle(tmdbKey = "stale-cloud")))!!,
            updatedAtMillis = initialStamp + 10L,
        )
        var editedMidFlight = false
        val racingStore = object : CloudSettingsStore {
            override suspend fun reconcile(
                uid: String,
                local: SettingsBundle,
                localUpdatedAtMillis: Long,
                nowMillis: Long,
                localFieldUpdatedAt: Map<String, Long>,
            ): SyncDecision {
                val decision = store.reconcile(uid, local, localUpdatedAtMillis, nowMillis, localFieldUpdatedAt)
                if (!editedMidFlight && decision is SyncDecision.Pull) {
                    editedMidFlight = true
                    // User edits a key while the cloud read was in flight, with a timestamp newer than remote.
                    app.home.importSettingsNow(SettingsBundle(tmdbKey = "fresh-local"), updatedAtMillis = initialStamp + 500L)
                }
                return decision
            }
        }
        val sync = FirebaseSettingsSync(
            context = app,
            home = app.home,
            scope = app.appScope,
            store = racingStore,
            firebaseAvailable = { true },
            webClientId = { "web-client-id" },
        )

        assertTrue(sync.syncForUid("uid-1"))
        assertEquals("fresh-local", app.home.state.first().tmdbKey)
        assertEquals("fresh-local", store.docs["uid-1"]?.bundle?.tmdbKey)
    }

    @Test
    fun `FirebaseSettingsSync automatically pulls when remote snapshot listener fires on an idle TV`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestTellypadApp>()
        val store = InMemoryCloudStore()
        val sync = FirebaseSettingsSync(
            context = app,
            home = app.home,
            scope = app.appScope,
            store = store,
            firebaseAvailable = { true },
            webClientId = { "web-client-id" },
        )

        sync.onAuthUserChanged(SyncUser("uid-2", "viewer@example.com"))
        compose.waitFor { store.listeners["uid-2"] != null }

        // Another TV writes a newer settings bundle and notifies the listener.
        store.docs["uid-2"] = CloudSettings(
            SettingsBundle.decode(SettingsBundle.encode(SettingsBundle(youtubeKey = "remote-yt")))!!,
            updatedAtMillis = System.currentTimeMillis() + 60_000L,
        )
        store.notifyRemote("uid-2")

        compose.waitFor { runBlocking { app.home.state.first().youtubeKey == "remote-yt" } }
        sync.onAuthUserChanged(null)
        assertEquals(null, store.listeners["uid-2"])
    }

    @Test
    fun `FirebaseSettingsSync discards an in-flight pull when the user signs out mid-reconcile`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestTellypadApp>()
        app.home.setTmdbKey("keep-local-key")
        compose.waitFor { runBlocking { app.home.state.first().tmdbKey == "keep-local-key" } }

        lateinit var sync: FirebaseSettingsSync
        val signOutStore = object : CloudSettingsStore {
            override suspend fun reconcile(
                uid: String,
                local: SettingsBundle,
                localUpdatedAtMillis: Long,
                nowMillis: Long,
                localFieldUpdatedAt: Map<String, Long>,
            ): SyncDecision {
                sync.onAuthUserChanged(null)
                return SyncDecision.Pull(
                    bundle = SettingsBundle.decode(SettingsBundle.encode(SettingsBundle(tmdbKey = "stale-remote-key")))!!,
                    updatedAtMillis = localUpdatedAtMillis + 10_000L,
                )
            }
        }
        sync = FirebaseSettingsSync(
            context = app,
            home = app.home,
            scope = app.appScope,
            store = signOutStore,
            firebaseAvailable = { true },
            webClientId = { "web-client-id" },
        )
        sync.onAuthUserChanged(SyncUser("uid-signout", "viewer@example.com"))
        compose.waitFor { sync.user.value == null }

        assertEquals("keep-local-key", app.home.state.first().tmdbKey)
        assertEquals(SyncStatus.Idle, sync.status.value)
    }

    @Test
    fun `FirebaseSettingsSync merges second device edits with first device cloud keys instead of overwriting them`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestTellypadApp>()
        val store = InMemoryCloudStore()
        // First device already uploaded its keys to the cloud earlier.
        store.docs["uid-merge"] = CloudSettings(
            bundle = SettingsBundle.decode(
                SettingsBundle.encode(
                    SettingsBundle(
                        tmdbKey = "first-tv-tmdb",
                        omdbKey = "first-tv-omdb",
                        youtubeKey = "first-tv-yt",
                    ),
                ),
            )!!,
            updatedAtMillis = 1_000L,
            fieldUpdatedAt = mapOf("tmdbKey" to 1_000L, "omdbKey" to 1_000L, "youtubeKey" to 1_000L),
        )
        // Second device changed a different setting (appSort) AFTER the first device, before signing in.
        app.home.setAppSort(AppSort.NAME)
        compose.waitFor { runBlocking { app.home.state.first().appSort == AppSort.NAME } }

        val sync = FirebaseSettingsSync(
            context = app,
            home = app.home,
            scope = app.appScope,
            store = store,
            firebaseAvailable = { true },
            webClientId = { "web-client-id" },
        )
        assertTrue(sync.syncForUid("uid-merge"))

        val local = app.home.state.first()
        assertEquals("first-tv-tmdb", local.tmdbKey)
        assertEquals("first-tv-omdb", local.omdbKey)
        assertEquals("first-tv-yt", local.youtubeKey)
        assertEquals(AppSort.NAME, local.appSort)

        val remote = store.docs["uid-merge"]!!
        assertEquals("first-tv-tmdb", remote.bundle.tmdbKey)
        assertEquals("first-tv-omdb", remote.bundle.omdbKey)
        assertEquals("first-tv-yt", remote.bundle.youtubeKey)
        assertEquals(AppSort.NAME, remote.bundle.appSort)
    }

    @Test
    fun `FirebaseSettingsSync retries a failed offline upload when the snapshot listener reconnects`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestTellypadApp>()
        val backing = InMemoryCloudStore()
        var offline = true
        val flakyStore = object : CloudSettingsStore {
            override suspend fun reconcile(
                uid: String,
                local: SettingsBundle,
                localUpdatedAtMillis: Long,
                nowMillis: Long,
                localFieldUpdatedAt: Map<String, Long>,
            ): SyncDecision {
                if (offline) throw java.io.IOException("offline")
                return backing.reconcile(uid, local, localUpdatedAtMillis, nowMillis, localFieldUpdatedAt)
            }

            override fun observe(uid: String, onRemoteChange: () -> Unit): () -> Unit =
                backing.observe(uid, onRemoteChange)
        }
        val sync = FirebaseSettingsSync(
            context = app,
            home = app.home,
            scope = app.appScope,
            store = flakyStore,
            firebaseAvailable = { true },
            webClientId = { "web-client-id" },
        )

        app.home.setTmdbKey("offline-edit")
        compose.waitFor { runBlocking { app.home.state.first().tmdbKey == "offline-edit" } }

        sync.onAuthUserChanged(SyncUser("uid-offline", "viewer@example.com"))
        compose.waitFor { sync.status.value == SyncStatus.Failed }
        assertEquals(null, backing.docs["uid-offline"])

        // Connectivity returns: listener fires server-synced snapshot even though remote doc is unchanged.
        offline = false
        backing.notifyRemote("uid-offline")
        compose.waitFor { backing.docs["uid-offline"]?.bundle?.tmdbKey == "offline-edit" }
        assertTrue(sync.status.value is SyncStatus.Synced)
        sync.onAuthUserChanged(null)
    }

    @Test
    fun `FirebaseSettingsSync reports Failed when cloud store throws`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestTellypadApp>()
        val failingStore = object : CloudSettingsStore {
            override suspend fun reconcile(
                uid: String,
                local: SettingsBundle,
                localUpdatedAtMillis: Long,
                nowMillis: Long,
                localFieldUpdatedAt: Map<String, Long>,
            ): SyncDecision = throw java.io.IOException("offline")
        }
        val sync = FirebaseSettingsSync(
            context = app,
            home = app.home,
            scope = app.appScope,
            store = failingStore,
            firebaseAvailable = { true },
            webClientId = { "web-client-id" },
        )
        assertFalse(sync.syncForUid("uid-1"))
        assertEquals(SyncStatus.Failed, sync.status.value)
    }

    @Test
    fun `FirebaseSettingsSync stays dormant when default_web_client_id is missing`() {
        val app = ApplicationProvider.getApplicationContext<TestTellypadApp>()
        var authTouched = false
        val sync = FirebaseSettingsSync(
            context = app,
            home = app.home,
            scope = app.appScope,
            store = InMemoryCloudStore(),
            firebaseAvailable = { true },
            webClientId = { null },
            auth = {
                authTouched = true
                error("auth must not be accessed when sync is dormant")
            },
        )
        assertFalse(sync.available)
        sync.start()
        assertFalse(authTouched)
    }

    @Test
    fun `Sync settings signs in, syncs, signs out, and restores focus on Back with remote keys`() {
        val app = compose.activity.application as TestTellypadApp
        val fake = FakeSyncClient()
        app.syncClient = fake
        compose.activityRule.scenario.recreate()

        // Navigate to Sync settings (right after Transfer settings at index 19).
        compose.openGroup("Profiles and sync", 1)
        compose.onNodeWithText("Sync settings").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Sign in with Google").assertIsFocused()

        // Sign in with Google.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { fake.user.value != null }
        compose.onNodeWithText("Sync now").assertIsDisplayed()
        compose.onNodeWithText("viewer@example.com").assertIsDisplayed()
        compose.onNodeWithText("Up to date").assertIsDisplayed()
        compose.captureNow("settings-sync")

        // Trigger Sync now and Sign out.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, fake.syncCalls)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Sign out").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { fake.user.value == null }
        compose.onNodeWithText("Sign in with Google").assertIsFocused()

        // Back returns to Sync settings row.
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Sync settings").assertIsFocused()
    }

    @Test
    fun `setYouTubePlaylist syncs per profile to cloud and applies to another device`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestTellypadApp>()
        val cloud = InMemoryCloudStore()
        val sync = FirebaseSettingsSync(
            context = app,
            home = app.home,
            scope = app.appScope,
            store = cloud,
            firebaseAvailable = { true },
            webClientId = { "web-client-id" },
        )

        app.home.addProfile("Sam")
        compose.waitFor { runBlocking { app.home.state.first().profiles.size == 2 } }
        val initialProfiles = app.home.state.first().profiles
        val defaultId = initialProfiles[0].id
        val samId = initialProfiles[1].id

        // Link a playlist on the Default profile, then switch to Sam and link a different playlist.
        app.home.setYouTubePlaylist("PLdefault1234567")
        compose.waitFor { runBlocking { app.home.state.first().youtubePlaylistId == "PLdefault1234567" } }
        app.home.switchProfile(samId)
        compose.waitFor { runBlocking { app.home.state.first().activeProfileId == samId } }
        app.home.setYouTubePlaylist("PLsam12345678901")
        compose.waitFor { runBlocking { app.home.state.first().youtubePlaylistId == "PLsam12345678901" } }

        assertTrue(sync.syncForUid("uid-playlist"))
        val pushedProfiles = cloud.docs["uid-playlist"]?.bundle?.profiles.orEmpty()
        assertEquals("PLdefault1234567", pushedProfiles.first { it.id == defaultId }.youtubePlaylistId)
        assertEquals("PLsam12345678901", pushedProfiles.first { it.id == samId }.youtubePlaylistId)

        // Another TV pulls the synced bundle and gets both profiles' playlists with empty local caches.
        val otherTv = tv.tellypad.data.SavedState().applying(cloud.docs["uid-playlist"]!!.bundle)
        assertEquals("PLdefault1234567", otherTv.profiles.first { it.id == defaultId }.data.youtubePlaylistId)
        assertEquals("PLsam12345678901", otherTv.profiles.first { it.id == samId }.data.youtubePlaylistId)
        assertEquals("PLdefault1234567", otherTv.youtubePlaylistId)
        assertEquals(0L, otherTv.youtubePlaylistCheckedAtMillis)
    }

    private class InMemoryCloudStore : CloudSettingsStore {
        val docs = mutableMapOf<String, CloudSettings>()
        val listeners = mutableMapOf<String, () -> Unit>()

        override suspend fun reconcile(
            uid: String,
            local: SettingsBundle,
            localUpdatedAtMillis: Long,
            nowMillis: Long,
            localFieldUpdatedAt: Map<String, Long>,
        ): SyncDecision = synchronized(docs) {
            val decision = SettingsSync.reconcile(local, localUpdatedAtMillis, docs[uid], nowMillis, localFieldUpdatedAt)
            when (decision) {
                is SyncDecision.Push -> docs[uid] = CloudSettings(decision.bundle, decision.updatedAtMillis, decision.fieldUpdatedAt)
                is SyncDecision.Merge -> docs[uid] = CloudSettings(decision.bundle, decision.updatedAtMillis, decision.fieldUpdatedAt)
                SyncDecision.NoChange, is SyncDecision.Pull -> Unit
            }
            decision
        }

        override fun observe(uid: String, onRemoteChange: () -> Unit): () -> Unit {
            listeners[uid] = onRemoteChange
            return { listeners.remove(uid) }
        }

        fun notifyRemote(uid: String) {
            listeners[uid]?.invoke()
        }
    }

    private class FakeSyncClient : SettingsSyncClient {
        override val available: Boolean = true
        private val _user = MutableStateFlow<SyncUser?>(null)
        override val user: StateFlow<SyncUser?> = _user.asStateFlow()
        private val _status = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
        override val status: StateFlow<SyncStatus> = _status.asStateFlow()
        var syncCalls = 0

        override suspend fun signIn(activityContext: Context): SyncSignInResult {
            _user.value = SyncUser("uid-1", "viewer@example.com")
            _status.value = SyncStatus.Synced(1_000L)
            return SyncSignInResult.Success
        }

        override suspend fun signOut(context: Context) {
            _user.value = null
            _status.value = SyncStatus.Idle
        }

        override suspend fun syncNow(): Boolean {
            syncCalls++
            _status.value = SyncStatus.Synced(2_000L)
            return true
        }
    }
}
