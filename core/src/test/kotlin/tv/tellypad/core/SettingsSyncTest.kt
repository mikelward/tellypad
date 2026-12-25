package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsSyncTest {
    @Test
    fun `untouched default local state with no remote is a no-op`() {
        val defaults = SettingsBundle(
            searchesTitles = true,
            notMyServices = emptySet(),
            myChannels = emptySet(),
            myPlans = emptySet(),
            homeOrder = HomeSection.entries,
            hiddenSections = emptySet(),
            appSort = AppSort.MOST_USED,
            mediaServers = emptyMap(),
            checksForUpdates = true,
        )
        assertEquals(SyncDecision.NoChange, SettingsSync.reconcile(defaults, 0L, remote = null, nowMillis = 1000L))
    }

    @Test
    fun `configured local state with no remote pushes with timestamp`() {
        val local = SettingsBundle(tmdbKey = "tmdb-1", omdbKey = "omdb-2")
        assertEquals(
            SyncDecision.Push(local, 5000L),
            SettingsSync.reconcile(local, localUpdatedAtMillis = 0L, remote = null, nowMillis = 5000L),
        )
    }

    @Test
    fun `newer remote pulls and newer local pushes`() {
        val local = SettingsBundle(tmdbKey = "local-key")
        val remote = CloudSettings(SettingsBundle(tmdbKey = "remote-key"), updatedAtMillis = 200L)

        assertEquals(
            SyncDecision.Pull(remote.bundle, 200L),
            SettingsSync.reconcile(local, localUpdatedAtMillis = 100L, remote = remote, nowMillis = 300L),
        )
        assertEquals(
            SyncDecision.Push(local, 300L),
            SettingsSync.reconcile(local, localUpdatedAtMillis = 300L, remote = remote, nowMillis = 400L),
        )
    }

    @Test
    fun `identical content is a no-op when timestamps match, and propagates newer revisions otherwise`() {
        val bundle = SettingsBundle(tmdbKey = "same", appSort = AppSort.NAME)
        val remote = CloudSettings(bundle.copy(presentFields = setOf("tmdbKey", "appSort")), updatedAtMillis = 500L)
        assertEquals(
            SyncDecision.NoChange,
            SettingsSync.reconcile(bundle, localUpdatedAtMillis = 500L, remote = remote, nowMillis = 1000L),
        )
        assertEquals(
            SyncDecision.Push(bundle, 700L),
            SettingsSync.reconcile(bundle, localUpdatedAtMillis = 700L, remote = remote, nowMillis = 1000L),
        )
        assertEquals(
            SyncDecision.Pull(remote.bundle, 500L),
            SettingsSync.reconcile(bundle, localUpdatedAtMillis = 100L, remote = remote, nowMillis = 1000L),
        )
    }

    @Test
    fun `equal timestamps with different content prefer remote`() {
        val local = SettingsBundle(tmdbKey = "local")
        val remote = CloudSettings(SettingsBundle(tmdbKey = "remote"), updatedAtMillis = 500L)
        assertEquals(
            SyncDecision.Pull(remote.bundle, 500L),
            SettingsSync.reconcile(local, localUpdatedAtMillis = 500L, remote = remote, nowMillis = 600L),
        )
    }
}
