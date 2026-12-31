package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSyncTest {
    @Test
    fun `untouched default local state with no remote is a no-op`() {
        val defaults = SettingsBundle(
            searchesTitles = true,
            notMyServices = emptySet(),
            myChannels = emptySet(),
            myPlans = emptySet(),
            homeOrder = HomeLayout.ACTIVE_SECTIONS,
            hiddenSections = emptySet(),
            appSort = AppSort.MOST_USED,
            mediaServers = emptyMap(),
            checksForUpdates = true,
            regionBadgeStyle = RegionBadgeStyle.ICON,
            gameTitleStyle = GameTitleStyle.AUTO,
            shownApps = emptySet(),
            hiddenApps = emptySet(),
        )
        assertEquals(SyncDecision.NoChange, SettingsSync.reconcile(defaults, 0L, remote = null, nowMillis = 1000L))
    }

    @Test
    fun `configured local state with no remote pushes with per-field timestamps`() {
        val local = SettingsBundle(tmdbKey = "tmdb-1", omdbKey = "omdb-2")
        assertEquals(
            SyncDecision.Push(local, 5000L, mapOf("tmdbKey" to 5000L, "omdbKey" to 5000L)),
            SettingsSync.reconcile(local, localUpdatedAtMillis = 0L, remote = null, nowMillis = 5000L),
        )
    }

    @Test
    fun `newer remote pulls and newer local pushes`() {
        val local = SettingsBundle(tmdbKey = "local-key", presentFields = setOf("tmdbKey"))
        val remote = CloudSettings(
            SettingsBundle(tmdbKey = "remote-key", presentFields = setOf("tmdbKey")),
            updatedAtMillis = 200L,
            fieldUpdatedAt = mapOf("tmdbKey" to 200L),
        )

        val pull = SettingsSync.reconcile(
            local,
            localUpdatedAtMillis = 100L,
            remote = remote,
            nowMillis = 300L,
            localFieldUpdatedAt = mapOf("tmdbKey" to 100L),
        )
        assertEquals(SyncDecision.Pull(remote.bundle, 200L, mapOf("tmdbKey" to 200L)), pull)

        val push = SettingsSync.reconcile(
            local,
            localUpdatedAtMillis = 300L,
            remote = remote,
            nowMillis = 400L,
            localFieldUpdatedAt = mapOf("tmdbKey" to 300L),
        )
        assertEquals(SyncDecision.Push(local, 300L, mapOf("tmdbKey" to 300L)), push)
    }

    @Test
    fun `second device touching one setting before signing in still pulls cloud keys from first device`() {
        // First device configured keys at t=1000.
        val cloud = CloudSettings(
            bundle = SettingsBundle(
                tmdbKey = "cloud-tmdb",
                omdbKey = "cloud-omdb",
                youtubeKey = "cloud-yt",
                appSort = AppSort.MOST_USED,
                presentFields = SettingsBundle.KNOWN_SETTING_KEYS,
            ),
            updatedAtMillis = 1000L,
            fieldUpdatedAt = mapOf("tmdbKey" to 1000L, "omdbKey" to 1000L, "youtubeKey" to 1000L),
        )
        // Second device only changed appSort at t=2000 before signing in; its keys are untouched (ts=0).
        val secondDevice = SettingsBundle(
            appSort = AppSort.NAME,
            presentFields = SettingsBundle.KNOWN_SETTING_KEYS,
        )

        val decision = SettingsSync.reconcile(
            local = secondDevice,
            localUpdatedAtMillis = 2000L,
            remote = cloud,
            nowMillis = 2500L,
            localFieldUpdatedAt = mapOf("appSort" to 2000L),
        )

        assertTrue(decision is SyncDecision.Merge)
        val merged = decision as SyncDecision.Merge
        assertEquals("cloud-tmdb", merged.bundle.tmdbKey)
        assertEquals("cloud-omdb", merged.bundle.omdbKey)
        assertEquals("cloud-yt", merged.bundle.youtubeKey)
        assertEquals(AppSort.NAME, merged.bundle.appSort)
        assertEquals(2000L, merged.updatedAtMillis)
        assertEquals(
            mapOf("tmdbKey" to 1000L, "omdbKey" to 1000L, "youtubeKey" to 1000L, "appSort" to 2000L),
            merged.fieldUpdatedAt,
        )
    }

    @Test
    fun `legacy remote without fieldUpdatedAt still wins over untouched fields on a second device`() {
        val legacyCloud = CloudSettings(
            bundle = SettingsBundle(tmdbKey = "cloud-tmdb", youtubeKey = "cloud-yt", presentFields = SettingsBundle.KNOWN_SETTING_KEYS),
            updatedAtMillis = 1000L,
            fieldUpdatedAt = emptyMap(),
        )
        val secondDevice = SettingsBundle(
            appSort = AppSort.NAME,
            presentFields = SettingsBundle.KNOWN_SETTING_KEYS,
        )

        val decision = SettingsSync.reconcile(
            local = secondDevice,
            localUpdatedAtMillis = 2000L,
            remote = legacyCloud,
            nowMillis = 2500L,
            localFieldUpdatedAt = mapOf("appSort" to 2000L),
        )

        assertTrue(decision is SyncDecision.Merge)
        val merged = decision as SyncDecision.Merge
        assertEquals("cloud-tmdb", merged.bundle.tmdbKey)
        assertEquals("cloud-yt", merged.bundle.youtubeKey)
        assertEquals(AppSort.NAME, merged.bundle.appSort)
    }

    @Test
    fun `newer field clear propagates null deletion to another device`() {
        val local = SettingsBundle(tmdbKey = "old-key", omdbKey = "keep-omdb", presentFields = SettingsBundle.KNOWN_SETTING_KEYS)
        val remote = CloudSettings(
            bundle = SettingsBundle(tmdbKey = null, omdbKey = "keep-omdb", presentFields = SettingsBundle.KNOWN_SETTING_KEYS),
            updatedAtMillis = 2000L,
            fieldUpdatedAt = mapOf("tmdbKey" to 2000L, "omdbKey" to 1000L),
        )

        val decision = SettingsSync.reconcile(
            local = local,
            localUpdatedAtMillis = 1000L,
            remote = remote,
            nowMillis = 2500L,
            localFieldUpdatedAt = mapOf("tmdbKey" to 1000L, "omdbKey" to 1000L),
        )

        assertTrue(decision is SyncDecision.Pull)
        val pulled = decision as SyncDecision.Pull
        assertNull(pulled.bundle.tmdbKey)
        assertTrue("tmdbKey" in pulled.bundle.presentFields)
        assertEquals("keep-omdb", pulled.bundle.omdbKey)
    }

    @Test
    fun `identical content is a no-op when timestamps match, and propagates newer revisions otherwise`() {
        val bundle = SettingsBundle(tmdbKey = "same", appSort = AppSort.NAME, presentFields = setOf("tmdbKey", "appSort"))
        val remote = CloudSettings(bundle, updatedAtMillis = 500L, fieldUpdatedAt = mapOf("tmdbKey" to 500L, "appSort" to 500L))
        assertEquals(
            SyncDecision.NoChange,
            SettingsSync.reconcile(bundle, localUpdatedAtMillis = 500L, remote = remote, nowMillis = 1000L, localFieldUpdatedAt = mapOf("tmdbKey" to 500L, "appSort" to 500L)),
        )
        assertEquals(
            SyncDecision.Push(bundle, 700L, mapOf("tmdbKey" to 700L, "appSort" to 700L)),
            SettingsSync.reconcile(bundle, localUpdatedAtMillis = 700L, remote = remote, nowMillis = 1000L, localFieldUpdatedAt = mapOf("tmdbKey" to 700L, "appSort" to 700L)),
        )
        assertEquals(
            SyncDecision.Pull(remote.bundle, 500L, mapOf("tmdbKey" to 500L, "appSort" to 500L)),
            SettingsSync.reconcile(bundle, localUpdatedAtMillis = 100L, remote = remote, nowMillis = 1000L, localFieldUpdatedAt = mapOf("tmdbKey" to 100L, "appSort" to 100L)),
        )
    }

    @Test
    fun `equal timestamps with different content prefer remote`() {
        val local = SettingsBundle(tmdbKey = "local", presentFields = setOf("tmdbKey"))
        val remote = CloudSettings(
            SettingsBundle(tmdbKey = "remote", presentFields = setOf("tmdbKey")),
            updatedAtMillis = 500L,
            fieldUpdatedAt = mapOf("tmdbKey" to 500L),
        )
        assertEquals(
            SyncDecision.Pull(remote.bundle, 500L, mapOf("tmdbKey" to 500L)),
            SettingsSync.reconcile(local, localUpdatedAtMillis = 500L, remote = remote, nowMillis = 600L, localFieldUpdatedAt = mapOf("tmdbKey" to 500L)),
        )
    }

    @Test
    fun `newer hiddenApps beats older shownApps when the same package overlaps`() {
        val local = SettingsBundle(
            shownApps = setOf("com.example.app"),
            hiddenApps = emptySet(),
            presentFields = SettingsBundle.KNOWN_SETTING_KEYS,
        )
        val remote = CloudSettings(
            bundle = SettingsBundle(
                shownApps = emptySet(),
                hiddenApps = setOf("com.example.app"),
                presentFields = SettingsBundle.KNOWN_SETTING_KEYS,
            ),
            updatedAtMillis = 2000L,
            fieldUpdatedAt = mapOf("hiddenApps" to 2000L),
        )

        val decision = SettingsSync.reconcile(
            local = local,
            localUpdatedAtMillis = 1000L,
            remote = remote,
            nowMillis = 2500L,
            localFieldUpdatedAt = mapOf("shownApps" to 1000L),
        )

        assertTrue(decision is SyncDecision.Merge)
        val merged = decision as SyncDecision.Merge
        assertEquals(emptySet<String>(), merged.bundle.shownApps)
        assertEquals(setOf("com.example.app"), merged.bundle.hiddenApps)
    }

    @Test
    fun `pre-sync local configured key without timestamp is preserved over unset remote null`() {
        val local = SettingsBundle(
            omdbKey = "saved-before-sync",
            presentFields = SettingsBundle.KNOWN_SETTING_KEYS,
        )
        val remote = CloudSettings(
            bundle = SettingsBundle.decode(SettingsBundle.encode(SettingsBundle(tmdbKey = "cloud-tmdb")))!!,
            updatedAtMillis = 300L,
            fieldUpdatedAt = mapOf("tmdbKey" to 300L),
        )

        val decision = SettingsSync.reconcile(
            local = local,
            localUpdatedAtMillis = 0L,
            remote = remote,
            nowMillis = 500L,
        )

        assertTrue(decision is SyncDecision.Merge)
        val merged = decision as SyncDecision.Merge
        assertEquals("cloud-tmdb", merged.bundle.tmdbKey)
        assertEquals("saved-before-sync", merged.bundle.omdbKey)
        assertEquals(500L, merged.fieldUpdatedAt["omdbKey"])
    }

    @Test
    fun `mediaServers merges per MediaServerKind so active server keeps its config`() {
        val jellyfin = MediaServerConfig(MediaServerKind.JELLYFIN, "https://jf.example", "jf-token")
        val plex = MediaServerConfig(MediaServerKind.PLEX, "https://plex.example", "plex-token")
        val tvB = SettingsBundle(
            activeMediaServer = MediaServerKind.JELLYFIN,
            mediaServers = mapOf(MediaServerKind.JELLYFIN to jellyfin),
            presentFields = SettingsBundle.KNOWN_SETTING_KEYS,
        )
        val tvA = CloudSettings(
            bundle = SettingsBundle(
                activeMediaServer = MediaServerKind.PLEX,
                mediaServers = mapOf(MediaServerKind.PLEX to plex),
                presentFields = SettingsBundle.KNOWN_SETTING_KEYS,
            ),
            updatedAtMillis = 300L,
            fieldUpdatedAt = mapOf(
                "activeMediaServer" to 100L,
                SettingsSync.mediaServerFieldKey(MediaServerKind.PLEX) to 300L,
            ),
        )

        val decision = SettingsSync.reconcile(
            local = tvB,
            localUpdatedAtMillis = 200L,
            remote = tvA,
            nowMillis = 400L,
            localFieldUpdatedAt = mapOf(
                "activeMediaServer" to 200L,
                SettingsSync.mediaServerFieldKey(MediaServerKind.JELLYFIN) to 200L,
            ),
        )

        assertTrue(decision is SyncDecision.Merge)
        val merged = decision as SyncDecision.Merge
        assertEquals(MediaServerKind.JELLYFIN, merged.bundle.activeMediaServer)
        assertEquals(mapOf(MediaServerKind.PLEX to plex, MediaServerKind.JELLYFIN to jellyfin), merged.bundle.mediaServers)
    }

    @Test
    fun `fieldUpdatedAt round-trips inside SettingsBundle payload JSON`() {
        val stamps = mapOf("tmdbKey" to 1234L, SettingsSync.mediaServerFieldKey(MediaServerKind.PLEX) to 5678L)
        val encoded = SettingsBundle.encode(SettingsBundle(tmdbKey = "k", fieldUpdatedAt = stamps))
        val decoded = SettingsBundle.decode(encoded)!!
        assertEquals(stamps, decoded.fieldUpdatedAt)
    }

    @Test
    fun `equal positive per-server timestamps honor remote server deletion`() {
        val plex = MediaServerConfig(MediaServerKind.PLEX, "https://plex.example", "plex-token")
        val plexKey = SettingsSync.mediaServerFieldKey(MediaServerKind.PLEX)
        val local = SettingsBundle(
            mediaServers = mapOf(MediaServerKind.PLEX to plex),
            presentFields = SettingsBundle.KNOWN_SETTING_KEYS,
        )
        val remote = CloudSettings(
            bundle = SettingsBundle(
                mediaServers = emptyMap(),
                presentFields = SettingsBundle.KNOWN_SETTING_KEYS,
            ),
            updatedAtMillis = 500L,
            fieldUpdatedAt = mapOf(plexKey to 500L),
        )

        val decision = SettingsSync.reconcile(
            local = local,
            localUpdatedAtMillis = 500L,
            remote = remote,
            nowMillis = 600L,
            localFieldUpdatedAt = mapOf(plexKey to 500L),
        )

        assertTrue(decision is SyncDecision.Pull)
        val pulled = decision as SyncDecision.Pull
        assertEquals(emptyMap<MediaServerKind, MediaServerConfig>(), pulled.bundle.mediaServers)
    }

    @Test
    fun `equal positive visibility timestamps honor remote hiddenApps over local shownApps`() {
        val local = SettingsBundle(
            shownApps = setOf("com.example.app"),
            hiddenApps = emptySet(),
            presentFields = SettingsBundle.KNOWN_SETTING_KEYS,
        )
        val remote = CloudSettings(
            bundle = SettingsBundle(
                shownApps = emptySet(),
                hiddenApps = setOf("com.example.app"),
                presentFields = SettingsBundle.KNOWN_SETTING_KEYS,
            ),
            updatedAtMillis = 1000L,
            fieldUpdatedAt = mapOf("hiddenApps" to 1000L),
        )

        val decision = SettingsSync.reconcile(
            local = local,
            localUpdatedAtMillis = 1000L,
            remote = remote,
            nowMillis = 1500L,
            localFieldUpdatedAt = mapOf("shownApps" to 1000L),
        )

        assertTrue(decision is SyncDecision.Merge)
        val merged = decision as SyncDecision.Merge
        assertEquals(emptySet<String>(), merged.bundle.shownApps)
        assertEquals(setOf("com.example.app"), merged.bundle.hiddenApps)
    }

    @Test
    fun `localTuners merges independently per LocalTunerKind`() {
        val hdhr = LocalTunerConfig(LocalTunerKind.HDHOMERUN, "http://hdhomerun.local")
        val tvh = LocalTunerConfig(LocalTunerKind.TVHEADEND, "http://192.168.1.30:9981", "u:p")
        val local = SettingsBundle(
            activeLocalTuner = LocalTunerKind.HDHOMERUN,
            localTuners = mapOf(LocalTunerKind.HDHOMERUN to hdhr),
            presentFields = SettingsBundle.KNOWN_SETTING_KEYS,
        )
        val remote = CloudSettings(
            bundle = SettingsBundle(
                activeLocalTuner = LocalTunerKind.TVHEADEND,
                localTuners = mapOf(LocalTunerKind.TVHEADEND to tvh),
                presentFields = SettingsBundle.KNOWN_SETTING_KEYS,
            ),
            updatedAtMillis = 300L,
            fieldUpdatedAt = mapOf(
                "activeLocalTuner" to 100L,
                SettingsSync.localTunerFieldKey(LocalTunerKind.TVHEADEND) to 300L,
            ),
        )
        val decision = SettingsSync.reconcile(
            local = local,
            localUpdatedAtMillis = 200L,
            remote = remote,
            nowMillis = 400L,
            localFieldUpdatedAt = mapOf(
                "activeLocalTuner" to 200L,
                SettingsSync.localTunerFieldKey(LocalTunerKind.HDHOMERUN) to 200L,
            ),
        )
        assertTrue(decision is SyncDecision.Merge)
        val merged = (decision as SyncDecision.Merge).bundle
        assertEquals(LocalTunerKind.HDHOMERUN, merged.activeLocalTuner)
        assertEquals(hdhr, merged.localTuners?.get(LocalTunerKind.HDHOMERUN))
        assertEquals(tvh, merged.localTuners?.get(LocalTunerKind.TVHEADEND))
    }

    private val severance = SyncedFollow(SyncedFollow.Kind.SERIES, "tv/1", "Severance")
    private val arsenal = SyncedFollow(SyncedFollow.Kind.SPORT, "eng.1", "Premier League", teamId = "359", teamName = "Arsenal")

    private fun following(vararg follows: SyncedFollow) =
        SettingsBundle(follows = follows.associateBy { it.key }, presentFields = setOf("follows"))

    @Test
    fun `what each TV follows is kept when they merge`() {
        val decision = SettingsSync.reconcile(
            following(severance), 100L,
            CloudSettings(following(arsenal), 200L, mapOf(SettingsSync.followFieldKey(arsenal.key) to 200L)),
            nowMillis = 300L,
            localFieldUpdatedAt = mapOf(SettingsSync.followFieldKey(severance.key) to 100L),
        ) as SyncDecision.Merge
        assertEquals(following(severance, arsenal).follows, decision.bundle.follows)
    }

    @Test
    fun `unfollowing on one TV unfollows on the others, and following again later brings it back`() {
        val field = SettingsSync.followFieldKey(severance.key)
        val unfollowed = CloudSettings(following(), 200L, mapOf(field to 200L))
        val pulled = SettingsSync.reconcile(following(severance), 100L, unfollowed, 300L, mapOf(field to 100L)) as SyncDecision.Pull
        assertEquals(emptyMap<String, SyncedFollow>(), pulled.bundle.follows)
        assertEquals(200L, pulled.fieldUpdatedAt[field])

        val again = SettingsSync.reconcile(following(severance), 400L, unfollowed, 500L, mapOf(field to 400L)) as SyncDecision.Push
        assertEquals(following(severance).follows, again.bundle.follows)
    }

    @Test
    fun `a new name or picture isn't a new follow, so it can't undo an unfollow on another TV`() {
        val channel = SyncedFollow(SyncedFollow.Kind.YOUTUBE_CHANNEL, "UC1", "Old name")
        val renamed = channel.copy(name = "New name", art = "https://example.com/a.jpg")
        assertEquals(emptySet<String>(), SettingsSync.changedFields(following(channel), following(renamed)))

        val stamps = mapOf(SettingsSync.followFieldKey(channel.key) to 100L)
        assertEquals(
            SyncDecision.NoChange,
            SettingsSync.reconcile(following(renamed), 100L, CloudSettings(following(channel), 100L, stamps), 300L, stamps),
        )

        val known = Follows(youTubeChannels = listOf(FollowedYouTubeChannel("UC1", "New name")))
        assertEquals(known, known.matching(following(channel).follows.orEmpty()))
    }

    @Test
    fun `follows from before they synced are uploaded, and then both sides settle`() {
        val local = following(severance).copy(tmdbKey = "k", presentFields = setOf("follows", "tmdbKey"))
        val old = CloudSettings(SettingsBundle(tmdbKey = "k", presentFields = setOf("tmdbKey")), 100L, mapOf("tmdbKey" to 100L))
        val merged = SettingsSync.reconcile(local, 100L, old, 300L, mapOf("tmdbKey" to 100L)) as SyncDecision.Merge
        assertEquals(local.follows, merged.bundle.follows)

        val stored = SettingsBundle.decode(SettingsBundle.encodeCompact(merged.bundle.copy(fieldUpdatedAt = merged.fieldUpdatedAt)))!!
        assertEquals(
            SyncDecision.NoChange,
            SettingsSync.reconcile(merged.bundle, merged.updatedAtMillis, CloudSettings(stored, merged.updatedAtMillis), 900L, merged.fieldUpdatedAt),
        )
    }

    @Test
    fun `only the latest unfollowed things are remembered`() {
        val stamps = (1..SettingsSync.MAX_UNFOLLOWED + 50).associate { SettingsSync.followFieldKey("follow:tv/9$it") to it.toLong() }
        val decision = SettingsSync.reconcile(
            following(severance), 5000L,
            CloudSettings(following(), 1000L, stamps),
            nowMillis = 6000L,
            localFieldUpdatedAt = mapOf(SettingsSync.followFieldKey(severance.key) to 5000L),
        ) as SyncDecision.Merge
        assertEquals(SettingsSync.MAX_UNFOLLOWED + 1, decision.fieldUpdatedAt.size)
        assertNull(decision.fieldUpdatedAt[SettingsSync.followFieldKey("follow:tv/92")])
        assertEquals(250L, decision.fieldUpdatedAt[SettingsSync.followFieldKey("follow:tv/9250")])
    }

    @Test
    fun `favorite channels from before they synced are joined, and later the newest list wins`() {
        fun favorites(vararg keys: String) = SettingsBundle(favoriteChannels = keys.toList(), presentFields = setOf("favoriteChannels"))
        val cloud = CloudSettings(favorites("one", "two"), 200L, mapOf("favoriteChannels" to 200L))
        val joined = SettingsSync.reconcile(favorites("three", "one"), 0L, cloud, 300L) as SyncDecision.Merge
        assertEquals(listOf("one", "two", "three"), joined.bundle.favoriteChannels)
        assertTrue(joined.fieldUpdatedAt.getValue("favoriteChannels") > 200L)

        // A TV that synced having no favorites doesn't clear them here.
        val none = CloudSettings(favorites(), 200L, mapOf("favoriteChannels" to 200L))
        val kept = SettingsSync.reconcile(favorites("three"), 0L, none, 300L)
        assertEquals(listOf("three"), (kept as SyncDecision.Merge).bundle.favoriteChannels)
        assertTrue(kept.fieldUpdatedAt.getValue("favoriteChannels") > 200L)

        val newer = SettingsSync.reconcile(favorites("two"), 400L, cloud, 500L, mapOf("favoriteChannels" to 400L)) as SyncDecision.Push
        assertEquals(listOf("two"), newer.bundle.favoriteChannels)
    }

    @Test
    fun `the compact form keeps settings, cleared ones and timestamps`() {
        val bundle = following(severance, arsenal).copy(
            homeOrder = HomeLayout.ACTIVE_SECTIONS,
            presentFields = setOf("follows", "homeOrder", "tmdbKey"),
            fieldUpdatedAt = mapOf("tmdbKey" to 5L),
        )
        val decoded = SettingsBundle.decode(SettingsBundle.encodeCompact(bundle))!!
        assertTrue(SettingsSync.sameContent(bundle, decoded))
        assertTrue("tmdbKey" in decoded.presentFields)
        assertTrue("omdbKey" !in decoded.presentFields)
        assertEquals(mapOf("tmdbKey" to 5L), decoded.fieldUpdatedAt)
    }
}
