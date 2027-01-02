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
            homeOrder = HomeLayout.SYNCED_SECTIONS,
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
            homeOrder = HomeLayout.SYNCED_SECTIONS,
            presentFields = setOf("follows", "homeOrder", "tmdbKey"),
            fieldUpdatedAt = mapOf("tmdbKey" to 5L),
        )
        val decoded = SettingsBundle.decode(SettingsBundle.encodeCompact(bundle))!!
        assertTrue(SettingsSync.sameContent(bundle, decoded))
        assertTrue("tmdbKey" in decoded.presentFields)
        assertTrue("omdbKey" !in decoded.presentFields)
        assertEquals(mapOf("tmdbKey" to 5L), decoded.fieldUpdatedAt)
    }

    @Test
    fun `profile follows merge independently from concurrent profile metadata edits`() {
        val baseAlex = SyncedProfile(id = "alex", name = "Alex", colorIndex = 0, follows = mapOf(severance.key to severance))
        val baseSam = SyncedProfile(id = "sam", name = "Sam", colorIndex = 1)
        val baseBundle = SettingsBundle(profiles = listOf(baseAlex, baseSam), presentFields = setOf("profiles"))

        // TV 1 follows Arsenal inside Alex at t=200.
        val tv1Alex = baseAlex.copy(follows = mapOf(severance.key to severance, arsenal.key to arsenal))
        val tv1Bundle = SettingsBundle(profiles = listOf(tv1Alex, baseSam), presentFields = setOf("profiles"))
        val tv1Changed = SettingsSync.changedFields(baseBundle, tv1Bundle)
        assertTrue("profiles" !in tv1Changed)
        assertEquals(setOf(SettingsSync.profileFollowFieldKey("alex", arsenal.key)), tv1Changed)
        val tv1Stamps = mapOf(
            "profiles" to 100L,
            SettingsSync.profileFollowFieldKey("alex", severance.key) to 100L,
            SettingsSync.profileFollowFieldKey("alex", arsenal.key) to 200L,
        )

        // TV 2 recolors Alex at t=300 (newer than t=200) without having seen Arsenal yet.
        val tv2Alex = baseAlex.copy(colorIndex = 4)
        val tv2Bundle = SettingsBundle(profiles = listOf(tv2Alex, baseSam), presentFields = setOf("profiles"))
        val tv2Stamps = mapOf(
            "profiles" to 300L,
            SettingsSync.profileFollowFieldKey("alex", severance.key) to 100L,
        )

        val decision = SettingsSync.reconcile(
            local = tv1Bundle,
            localUpdatedAtMillis = 200L,
            remote = CloudSettings(tv2Bundle, 300L, tv2Stamps),
            nowMillis = 400L,
            localFieldUpdatedAt = tv1Stamps,
        ) as SyncDecision.Merge
        val mergedAlex = decision.bundle.profiles!!.first { it.id == "alex" }
        assertEquals(4, mergedAlex.colorIndex)
        assertEquals(setOf(severance.key, arsenal.key), mergedAlex.follows.keys)
    }

    @Test
    fun `profile membership merges by profile ID without dropping newly added profiles on unrelated edits`() {
        val alex = SyncedProfile(id = "alex", name = "Alex", colorIndex = 0)
        val sam = SyncedProfile(id = "sam", name = "Sam", colorIndex = 1)
        val kids = SyncedProfile(id = "kids", name = "Kids", colorIndex = 2)

        // TV 1 adds Kids at t=200.
        val tv1Bundle = SettingsBundle(profiles = listOf(alex, sam, kids), presentFields = setOf("profiles"))
        val tv1Stamps = mapOf(
            SettingsSync.profileFieldKey("alex") to 100L,
            SettingsSync.profileFieldKey("sam") to 100L,
            SettingsSync.profileFieldKey("kids") to 200L,
        )

        // TV 2 renames Sam to Samuel at t=300 before learning about Kids.
        val tv2Bundle = SettingsBundle(profiles = listOf(alex, sam.copy(name = "Samuel")), presentFields = setOf("profiles"))
        val tv2Stamps = mapOf(
            SettingsSync.profileFieldKey("alex") to 100L,
            SettingsSync.profileFieldKey("sam") to 300L,
        )

        val merged = SettingsSync.reconcile(
            local = tv1Bundle,
            localUpdatedAtMillis = 200L,
            remote = CloudSettings(tv2Bundle, 300L, tv2Stamps),
            nowMillis = 400L,
            localFieldUpdatedAt = tv1Stamps,
        ) as SyncDecision.Merge
        assertEquals(listOf("alex", "sam", "kids"), merged.bundle.profiles!!.map { it.id })
        assertEquals("Samuel", merged.bundle.profiles.first { it.id == "sam" }.name)

        // Deleting Kids explicitly on TV 2 at t=500 (tombstone) removes Kids on TV 1.
        val afterDelete = SettingsSync.reconcile(
            local = merged.bundle,
            localUpdatedAtMillis = 400L,
            remote = CloudSettings(
                SettingsBundle(profiles = listOf(alex, sam.copy(name = "Samuel")), presentFields = setOf("profiles")),
                500L,
                merged.fieldUpdatedAt + (SettingsSync.profileFieldKey("kids") to 500L),
            ),
            nowMillis = 600L,
            localFieldUpdatedAt = merged.fieldUpdatedAt,
        ) as SyncDecision.Pull
        assertEquals(listOf("alex", "sam"), afterDelete.bundle.profiles!!.map { it.id })
    }

    @Test
    fun `single-user follows migrate into the primary profile when adopting synced profiles`() {
        // Local TV has single-user follow (arsenal) and no household profiles yet.
        val localBundle = SettingsBundle(
            follows = mapOf(arsenal.key to arsenal),
            profiles = emptyList(),
            presentFields = setOf("follows", "profiles"),
        )
        val localStamps = mapOf(SettingsSync.followFieldKey(arsenal.key) to 200L)

        // Cloud already has household profiles Alex (following severance) and Sam.
        val alex = SyncedProfile(id = "alex", name = "Alex", colorIndex = 0, follows = mapOf(severance.key to severance))
        val sam = SyncedProfile(id = "sam", name = "Sam", colorIndex = 1)
        val remoteBundle = SettingsBundle(
            follows = mapOf(severance.key to severance),
            profiles = listOf(alex, sam),
            presentFields = setOf("follows", "profiles"),
        )
        val remoteStamps = mapOf(
            SettingsSync.profileFieldKey("alex") to 100L,
            SettingsSync.profileFieldKey("sam") to 100L,
            SettingsSync.profileFollowFieldKey("alex", severance.key) to 100L,
            SettingsSync.followFieldKey(severance.key) to 100L,
        )

        val merged = SettingsSync.reconcile(
            local = localBundle,
            localUpdatedAtMillis = 200L,
            remote = CloudSettings(remoteBundle, 100L, remoteStamps),
            nowMillis = 300L,
            localFieldUpdatedAt = localStamps,
        ) as SyncDecision.Merge
        val mergedAlex = merged.bundle.profiles!!.first { it.id == "alex" }
        assertEquals(setOf(severance.key, arsenal.key), mergedAlex.follows.keys)
    }

    @Test
    fun `profile settings reconcile independently of profile metadata edits`() {
        val baseAlex = SyncedProfile(id = "alex", name = "Alex", colorIndex = 0, dock = listOf("vlc"))
        val baseSam = SyncedProfile(id = "sam", name = "Sam", colorIndex = 1)
        val baseBundle = SettingsBundle(profiles = listOf(baseAlex, baseSam), presentFields = setOf("profiles"))
        val baseStamps = SettingsSync.configuredFields(baseBundle).associateWith { 100L }

        // TV 1 edits Alex's dock at t=200.
        val tv1Bundle = SettingsBundle(profiles = listOf(baseAlex.copy(dock = listOf("vlc", "netflix")), baseSam), presentFields = setOf("profiles"))
        val tv1Changed = SettingsSync.changedFields(baseBundle, tv1Bundle)
        assertEquals(setOf(SettingsSync.profileSettingFieldKey("alex", "dock")), tv1Changed)
        val tv1Stamps = baseStamps + tv1Changed.associateWith { 200L }

        // TV 2 recolors Alex at t=300 before seeing TV 1's dock change.
        val tv2Bundle = SettingsBundle(profiles = listOf(baseAlex.copy(colorIndex = 5), baseSam), presentFields = setOf("profiles"))
        val tv2Changed = SettingsSync.changedFields(baseBundle, tv2Bundle)
        assertEquals(setOf(SettingsSync.profileSettingFieldKey("alex", "colorIndex")), tv2Changed)
        val tv2Stamps = baseStamps + tv2Changed.associateWith { 300L }

        val merged = SettingsSync.reconcile(
            local = tv1Bundle,
            localUpdatedAtMillis = 200L,
            remote = CloudSettings(tv2Bundle, 300L, tv2Stamps),
            nowMillis = 400L,
            localFieldUpdatedAt = tv1Stamps,
        ) as SyncDecision.Merge
        val mergedAlex = merged.bundle.profiles!!.first { it.id == "alex" }
        assertEquals(5, mergedAlex.colorIndex)
        assertEquals(listOf("vlc", "netflix"), mergedAlex.dock)
    }

    @Test
    fun `concurrent deletion of all remaining profiles converges to one shared surviving profile`() {
        val alex = SyncedProfile(id = "alex", name = "Alex", colorIndex = 0)
        val sam = SyncedProfile(id = "sam", name = "Sam", colorIndex = 1)

        // TV 1 deleted Alex at t=200 (leaving Sam).
        val tv1Bundle = SettingsBundle(profiles = listOf(sam), presentFields = setOf("profiles"))
        val tv1Stamps = mapOf(
            SettingsSync.profileFieldKey("alex") to 200L,
            SettingsSync.profileFieldKey("sam") to 100L,
        )

        // TV 2 deleted Sam at t=300 (leaving Alex).
        val tv2Bundle = SettingsBundle(profiles = listOf(alex), presentFields = setOf("profiles"))
        val tv2Stamps = mapOf(
            SettingsSync.profileFieldKey("alex") to 100L,
            SettingsSync.profileFieldKey("sam") to 300L,
        )

        val fromTv1 = SettingsSync.reconcile(tv1Bundle, 200L, CloudSettings(tv2Bundle, 300L, tv2Stamps), 400L, tv1Stamps) as SyncDecision.Merge
        val fromTv2 = SettingsSync.reconcile(tv2Bundle, 300L, CloudSettings(tv1Bundle, 200L, tv1Stamps), 400L, tv2Stamps) as SyncDecision.Merge
        assertEquals(listOf("alex"), fromTv1.bundle.profiles!!.map { it.id })
        assertEquals(fromTv1.bundle.profiles!!.map { it.id }, fromTv2.bundle.profiles!!.map { it.id })
    }

    @Test
    fun `profile favorite channels reconcile independently per profile and adopt single-user favorites`() {
        val baseAlex = SyncedProfile(id = "alex", name = "Alex", colorIndex = 0, favoriteChannels = listOf("bbc-one"))
        val baseSam = SyncedProfile(id = "sam", name = "Sam", colorIndex = 1, favoriteChannels = listOf("cbbc"))
        val baseBundle = SettingsBundle(
            favoriteChannels = baseAlex.favoriteChannels,
            profiles = listOf(baseAlex, baseSam),
            presentFields = setOf("favoriteChannels", "profiles"),
        )
        val baseStamps = SettingsSync.configuredFields(baseBundle).associateWith { 100L }

        // TV 1 updates Alex's favorite channels at t=200.
        val tv1Bundle = baseBundle.copy(
            favoriteChannels = listOf("bbc-one", "itv1"),
            profiles = listOf(baseAlex.copy(favoriteChannels = listOf("bbc-one", "itv1")), baseSam),
        )
        val tv1Changed = SettingsSync.changedFields(baseBundle, tv1Bundle)
        assertTrue(SettingsSync.profileSettingFieldKey("alex", "favoriteChannels") in tv1Changed)
        val tv1Stamps = baseStamps + tv1Changed.associateWith { 200L }

        // TV 2 updates Sam's favorite channels at t=300.
        val tv2Bundle = baseBundle.copy(
            profiles = listOf(baseAlex, baseSam.copy(favoriteChannels = listOf("cbbc", "cbeebies"))),
        )
        val tv2Changed = SettingsSync.changedFields(baseBundle, tv2Bundle)
        assertEquals(setOf(SettingsSync.profileSettingFieldKey("sam", "favoriteChannels")), tv2Changed)
        val tv2Stamps = baseStamps + tv2Changed.associateWith { 300L }

        val merged = SettingsSync.reconcile(
            local = tv1Bundle,
            localUpdatedAtMillis = 200L,
            remote = CloudSettings(tv2Bundle, 300L, tv2Stamps),
            nowMillis = 400L,
            localFieldUpdatedAt = tv1Stamps,
        ) as SyncDecision.Merge
        val mergedProfiles = merged.bundle.profiles!!
        assertEquals(listOf("bbc-one", "itv1"), mergedProfiles.first { it.id == "alex" }.favoriteChannels)
        assertEquals(listOf("cbbc", "cbeebies"), mergedProfiles.first { it.id == "sam" }.favoriteChannels)

        // A single-user TV with pre-sync favorite channels keeps them on the primary profile when joining a multi-profile cloud.
        val singleUserLocal = SettingsBundle(
            favoriteChannels = listOf("channel4"),
            presentFields = setOf("favoriteChannels"),
        )
        val adopted = SettingsSync.reconcile(
            local = singleUserLocal,
            localUpdatedAtMillis = 0L,
            remote = CloudSettings(merged.bundle, 400L, merged.fieldUpdatedAt),
            nowMillis = 500L,
        ) as SyncDecision.Merge
        val adoptedProfiles = adopted.bundle.profiles!!
        assertEquals(listOf("bbc-one", "itv1", "channel4"), adoptedProfiles.first { it.id == "alex" }.favoriteChannels)
        assertEquals(listOf("cbbc", "cbeebies"), adoptedProfiles.first { it.id == "sam" }.favoriteChannels)

        // An older multi-profile cloud bundle with only top-level favoriteChannels preserves them on the primary profile.
        val legacyCloud = CloudSettings(
            bundle = SettingsBundle(
                favoriteChannels = listOf("bbc-one", "bbc-two"),
                profiles = listOf(
                    SyncedProfile(id = "alex", name = "Alex", colorIndex = 0),
                    SyncedProfile(id = "sam", name = "Sam", colorIndex = 1),
                ),
                presentFields = setOf("favoriteChannels", "profiles"),
            ),
            updatedAtMillis = 300L,
            fieldUpdatedAt = mapOf(
                "favoriteChannels" to 300L,
                SettingsSync.profileFieldKey("alex") to 100L,
                SettingsSync.profileFieldKey("sam") to 100L,
            ),
        )
        val pulledLegacy = SettingsSync.reconcile(
            local = SettingsBundle(
                profiles = listOf(
                    SyncedProfile(id = "alex", name = "Alex", colorIndex = 0),
                    SyncedProfile(id = "sam", name = "Sam", colorIndex = 1),
                ),
                presentFields = setOf("profiles"),
            ),
            localUpdatedAtMillis = 100L,
            remote = legacyCloud,
            nowMillis = 400L,
            localFieldUpdatedAt = mapOf(
                SettingsSync.profileFieldKey("alex") to 100L,
                SettingsSync.profileFieldKey("sam") to 100L,
            ),
        ) as SyncDecision.Merge
        val legacyProfiles = pulledLegacy.bundle.profiles!!
        assertEquals(listOf("bbc-one", "bbc-two"), legacyProfiles.first { it.id == "alex" }.favoriteChannels)
        assertEquals(emptyList<String>(), legacyProfiles.first { it.id == "sam" }.favoriteChannels)
    }

    @Test
    fun `deleting primary profile while clearing surviving profile favorites keeps top-level mirror empty`() {
        val alex = SyncedProfile(id = "alex", name = "Alex", colorIndex = 0, favoriteChannels = listOf("a"))
        val sam = SyncedProfile(id = "sam", name = "Sam", colorIndex = 1, favoriteChannels = listOf("b"))
        val baseBundle = SettingsBundle(
            favoriteChannels = alex.favoriteChannels,
            profiles = listOf(alex, sam),
            presentFields = setOf("favoriteChannels", "profiles"),
        )
        val baseStamps = SettingsSync.configuredFields(baseBundle).associateWith { 100L }

        // TV 1 deletes Alex at t=300, promoting Sam and mirroring Sam's ["b"] to top-level favoriteChannels.
        val tv1Bundle = SettingsBundle(
            favoriteChannels = listOf("b"),
            profiles = listOf(sam),
            presentFields = setOf("favoriteChannels", "profiles"),
        )
        val tv1Stamps = baseStamps + SettingsSync.changedFields(baseBundle, tv1Bundle).associateWith { 300L }

        // TV 2 clears Sam's favorites at t=250.
        val tv2Bundle = SettingsBundle(
            favoriteChannels = alex.favoriteChannels,
            profiles = listOf(alex, sam.copy(favoriteChannels = emptyList())),
            presentFields = setOf("favoriteChannels", "profiles"),
        )
        val tv2Stamps = baseStamps + SettingsSync.changedFields(baseBundle, tv2Bundle).associateWith { 250L }

        val merged = SettingsSync.reconcile(
            local = tv1Bundle,
            localUpdatedAtMillis = 300L,
            remote = CloudSettings(tv2Bundle, 250L, tv2Stamps),
            nowMillis = 400L,
            localFieldUpdatedAt = tv1Stamps,
        ) as SyncDecision.Merge
        val mergedProfiles = merged.bundle.profiles!!
        assertEquals(listOf("sam"), mergedProfiles.map { it.id })
        assertEquals(emptyList<String>(), mergedProfiles.single().favoriteChannels)
        assertEquals(emptyList<String>(), merged.bundle.favoriteChannels)
    }

    @Test
    fun `fresh install inherits legacy cloud hideScrolledVideos false as Off`() {
        val freshLocal = SettingsBundle(
            hideScrolledVideos = true,
            hideScrolledMode = HideScrolledMode.WHEN_YOU_LEAVE,
            presentFields = SettingsBundle.KNOWN_SETTING_KEYS,
        )
        val legacyRemote = SettingsBundle(
            hideScrolledVideos = false,
            hideScrolledMode = null,
            presentFields = setOf("hideScrolledVideos"),
        )
        val remote = CloudSettings(
            bundle = legacyRemote,
            updatedAtMillis = 500L,
            fieldUpdatedAt = mapOf("hideScrolledVideos" to 500L),
        )
        val decision = SettingsSync.reconcile(
            local = freshLocal,
            localUpdatedAtMillis = 0L,
            remote = remote,
            nowMillis = 1_000L,
            localFieldUpdatedAt = emptyMap(),
        )
        val merged = when (decision) {
            is SyncDecision.Pull -> decision.bundle
            is SyncDecision.Merge -> decision.bundle
            else -> error("Expected Pull or Merge, got $decision")
        }
        assertEquals(HideScrolledMode.OFF, merged.hideScrolledMode)
        assertEquals(false, merged.hideScrolledVideos)
    }

    @Test
    fun `youtubePlaylistId syncs per profile independently and clears across TVs`() {
        val alex = SyncedProfile(id = "alex", name = "Alex", colorIndex = 0)
        val sam = SyncedProfile(id = "sam", name = "Sam", colorIndex = 1)
        val base = SettingsBundle(
            profiles = listOf(alex, sam),
            presentFields = setOf("profiles", "youtubePlaylistId"),
        )
        val baseStamps = SettingsSync.configuredFields(base).associateWith { 100L }

        // TV 1 sets Alex's playlist at t=200.
        val tv1 = SettingsBundle(
            youtubePlaylistId = "PLalex1234567890",
            profiles = listOf(alex.copy(youtubePlaylistId = "PLalex1234567890"), sam),
            presentFields = setOf("profiles", "youtubePlaylistId"),
        )
        val tv1Stamps = baseStamps + SettingsSync.changedFields(base, tv1).associateWith { 200L }

        // TV 2 concurrently sets Sam's playlist at t=250.
        val tv2 = SettingsBundle(
            profiles = listOf(alex, sam.copy(youtubePlaylistId = "PLsam09876543210")),
            presentFields = setOf("profiles", "youtubePlaylistId"),
        )
        val tv2Stamps = baseStamps + SettingsSync.changedFields(base, tv2).associateWith { 250L }

        val merged = SettingsSync.reconcile(
            local = tv1,
            localUpdatedAtMillis = 200L,
            remote = CloudSettings(tv2, 250L, tv2Stamps),
            nowMillis = 300L,
            localFieldUpdatedAt = tv1Stamps,
        ) as SyncDecision.Merge
        val mergedProfiles = merged.bundle.profiles!!
        assertEquals("PLalex1234567890", mergedProfiles.first { it.id == "alex" }.youtubePlaylistId)
        assertEquals("PLsam09876543210", mergedProfiles.first { it.id == "sam" }.youtubePlaylistId)
        assertEquals("PLalex1234567890", merged.bundle.youtubePlaylistId)

        // TV 1 clears Alex's playlist at t=400; Sam's stays intact and cloud clears Alex's.
        val clearedAlex = merged.bundle.copy(
            youtubePlaylistId = null,
            profiles = mergedProfiles.map { if (it.id == "alex") it.copy(youtubePlaylistId = null) else it },
            presentFields = setOf("profiles", "youtubePlaylistId"),
        )
        val clearedStamps = merged.fieldUpdatedAt + SettingsSync.changedFields(merged.bundle, clearedAlex).associateWith { 400L }
        val pushedClear = SettingsSync.reconcile(
            local = clearedAlex,
            localUpdatedAtMillis = 400L,
            remote = CloudSettings(merged.bundle, merged.updatedAtMillis, merged.fieldUpdatedAt),
            nowMillis = 450L,
            localFieldUpdatedAt = clearedStamps,
        ) as SyncDecision.Push
        assertEquals(null, pushedClear.bundle.profiles!!.first { it.id == "alex" }.youtubePlaylistId)
        assertEquals("PLsam09876543210", pushedClear.bundle.profiles.first { it.id == "sam" }.youtubePlaylistId)
        assertEquals(null, pushedClear.bundle.youtubePlaylistId)

        // TV 2 pulls the clear and clears Alex's playlist while keeping Sam's.
        val pulledClear = SettingsSync.reconcile(
            local = merged.bundle,
            localUpdatedAtMillis = merged.updatedAtMillis,
            remote = CloudSettings(pushedClear.bundle, pushedClear.updatedAtMillis, pushedClear.fieldUpdatedAt),
            nowMillis = 500L,
            localFieldUpdatedAt = merged.fieldUpdatedAt,
        ) as SyncDecision.Pull
        assertEquals(null, pulledClear.bundle.profiles!!.first { it.id == "alex" }.youtubePlaylistId)
        assertEquals("PLsam09876543210", pulledClear.bundle.profiles.first { it.id == "sam" }.youtubePlaylistId)
    }

    @Test
    fun `pre-sync local profile youtubePlaylistId is pushed instead of wiped by older cloud bundle`() {
        val alex = SyncedProfile(id = "alex", name = "Alex", colorIndex = 0)
        val olderCloudBundle = SettingsBundle(
            profiles = listOf(alex),
            presentFields = setOf("profiles"),
        )
        val olderStamps = mapOf(
            SettingsSync.profileFieldKey("alex") to 100L,
            SettingsSync.profileSettingFieldKey("alex", "name") to 100L,
        )
        val localWithPreSyncPlaylist = SettingsBundle(
            youtubePlaylistId = "PLpresync1234567",
            profiles = listOf(alex.copy(youtubePlaylistId = "PLpresync1234567")),
            presentFields = setOf("profiles", "youtubePlaylistId"),
        )

        val decision = SettingsSync.reconcile(
            local = localWithPreSyncPlaylist,
            localUpdatedAtMillis = 100L,
            remote = CloudSettings(olderCloudBundle, 100L, olderStamps),
            nowMillis = 500L,
            localFieldUpdatedAt = olderStamps,
        ) as SyncDecision.Merge
        assertEquals("PLpresync1234567", decision.bundle.profiles!!.single().youtubePlaylistId)
        assertEquals("PLpresync1234567", decision.bundle.youtubePlaylistId)
    }

    @Test
    fun `single-user youtubePlaylistId syncs and adopts into primary profile`() {
        val tv1 = SettingsBundle(
            youtubePlaylistId = "PLsingle12345678",
            presentFields = setOf("youtubePlaylistId"),
        )
        val pushed = SettingsSync.reconcile(
            local = tv1,
            localUpdatedAtMillis = 200L,
            remote = null,
            nowMillis = 200L,
            localFieldUpdatedAt = mapOf("youtubePlaylistId" to 200L),
        ) as SyncDecision.Push
        assertEquals("PLsingle12345678", pushed.bundle.youtubePlaylistId)

        // Multi-profile TV without a playlist adopts the single-user cloud playlist onto its primary profile.
        val multiLocal = SettingsBundle(
            profiles = listOf(
                SyncedProfile(id = "alex", name = "Alex", colorIndex = 0),
                SyncedProfile(id = "sam", name = "Sam", colorIndex = 1),
            ),
            presentFields = setOf("profiles", "youtubePlaylistId"),
        )
        val merged = SettingsSync.reconcile(
            local = multiLocal,
            localUpdatedAtMillis = 100L,
            remote = CloudSettings(pushed.bundle, pushed.updatedAtMillis, pushed.fieldUpdatedAt),
            nowMillis = 300L,
            localFieldUpdatedAt = mapOf(
                SettingsSync.profileFieldKey("alex") to 100L,
                SettingsSync.profileFieldKey("sam") to 100L,
            ),
        ) as SyncDecision.Merge
        val profiles = merged.bundle.profiles!!
        assertEquals("PLsingle12345678", profiles.first { it.id == "alex" }.youtubePlaylistId)
        assertEquals(null, profiles.first { it.id == "sam" }.youtubePlaylistId)
        assertEquals("PLsingle12345678", merged.bundle.youtubePlaylistId)
    }
}
