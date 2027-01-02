package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilesTest {
    private val sampleItem = WatchItem(
        packageName = "com.netflix.ninja",
        title = "Severance",
        at = 1000L,
        art = "https://example.com/art.jpg",
    )

    @Test
    fun `adding first profile preserves existing state in default profile and seeds layout`() {
        val current = ProfileData(
            dock = listOf("com.netflix.ninja", "com.disney.disneyplus"),
            seen = listOf(sampleItem),
            homeOrder = listOf(HomeSection.DOCK, HomeSection.CONTINUE_WATCHING, HomeSection.FOLLOWING, HomeSection.APPS),
            followedSeries = listOf(FollowedSeries(tmdbId = "tv:1", name = "Severance")),
        )

        val result = Profiles.add(emptyList(), null, current, "  Sam  ")

        assertNotNull(result)
        result!!
        assertEquals(2, result.profiles.size)
        assertEquals(Profiles.DEFAULT_ID, result.activeProfileId)
        assertEquals("Default", result.profiles[0].name)
        assertEquals(current, result.profiles[0].data)
        assertEquals("Sam", result.profiles[1].name)
        assertEquals("S", result.profiles[1].initial)
        assertEquals(1, result.profiles[1].colorSlot)
        // New profile keeps the TV's dock and Home layout, but starts fresh on watching & followed shows.
        assertEquals(current.dock, result.profiles[1].data.dock)
        assertEquals(current.homeOrder, result.profiles[1].data.homeOrder)
        assertTrue(result.profiles[1].data.seen.isEmpty())
        assertTrue(result.profiles[1].data.followedSeries.isEmpty())
    }

    @Test
    fun `adding blank name returns null`() {
        assertNull(Profiles.add(emptyList(), null, ProfileData(), "   "))
    }

    @Test
    fun `switching stashes current profile data and loads target data`() {
        val alexData = ProfileData(
            dock = listOf("app.alex"),
            seen = listOf(sampleItem),
        )
        val samData = ProfileData(
            dock = listOf("app.sam"),
            followedSeries = listOf(FollowedSeries(tmdbId = "tv:2", name = "Slow Horses")),
        )
        val profiles = listOf(
            UserProfile(id = "alex", name = "Alex", colorIndex = 0, data = ProfileData()),
            UserProfile(id = "sam", name = "Sam", colorIndex = 1, data = samData),
        )

        val switched = Profiles.switchTo(profiles, "alex", alexData, "sam")

        assertNotNull(switched)
        switched!!
        assertEquals("sam", switched.activeProfileId)
        assertEquals(samData, switched.nextData)
        assertEquals(alexData, switched.profiles.first { it.id == "alex" }.data)

        // Switching to the already-active profile is a no-op.
        assertNull(Profiles.switchTo(switched.profiles, "sam", samData, "sam"))
        // Switching to an unknown profile is a no-op.
        assertNull(Profiles.switchTo(switched.profiles, "sam", samData, "missing"))
    }

    @Test
    fun `deleting active profile switches to first remaining and refuses last profile`() {
        val alexData = ProfileData(dock = listOf("app.alex"))
        val samData = ProfileData(dock = listOf("app.sam"))
        val profiles = listOf(
            UserProfile(id = "alex", name = "Alex", colorIndex = 0, data = alexData),
            UserProfile(id = "sam", name = "Sam", colorIndex = 1, data = samData),
        )

        val deleted = Profiles.delete(profiles, "alex", alexData, "alex")

        assertNotNull(deleted)
        deleted!!
        assertEquals(1, deleted.profiles.size)
        assertEquals("sam", deleted.activeProfileId)
        assertEquals(samData, deleted.nextData)

        // Cannot delete the final remaining profile.
        assertNull(Profiles.delete(deleted.profiles, "sam", samData, "sam"))
    }

    @Test
    fun `moving watch item removes and hides from active profile and records in target`() {
        val alexData = ProfileData(seen = listOf(sampleItem))
        val samData = ProfileData(hidden = mapOf(sampleItem.key to 500L))
        val profiles = listOf(
            UserProfile(id = "alex", name = "Alex", colorIndex = 0, data = alexData),
            UserProfile(id = "sam", name = "Sam", colorIndex = 1, data = samData),
        )

        val moved = Profiles.moveWatchItem(profiles, "alex", alexData, sampleItem, "sam")

        assertNotNull(moved)
        moved!!
        assertEquals("alex", moved.activeProfileId)
        assertTrue(moved.nextCurrentData.seen.isEmpty())
        assertEquals(sampleItem.at, moved.nextCurrentData.hidden[sampleItem.key])

        val updatedSam = moved.profiles.first { it.id == "sam" }.data
        assertEquals(listOf(sampleItem), updatedSam.seen)
        assertNull(updatedSam.hidden[sampleItem.key])
    }

    @Test
    fun `a moved YouTube video doesn't stay behind under the name YouTube shares it by`() {
        val youTube = "com.google.android.youtube.tv"
        val seen = WatchItem(youTube, "How Bridges Work (Full)", 300_000, 1_200_000, at = 20, link = "https://www.youtube.com/watch?v=aaaaaaaaaaa")
        val shared = listOf(seen.copy(title = "How bridges work", at = 10))
        val alex = ProfileData(seen = listOf(seen))
        val sam = ProfileData(hidden = seen.hideKeys.associateWith { 20L })
        val profiles = listOf(UserProfile("alex", "Alex", data = alex), UserProfile("sam", "Sam", data = sam))
        fun row(data: ProfileData) = Watching.row(shared, data.seen, setOf(youTube), data.hidden)

        val moved = Profiles.moveWatchItem(profiles, "alex", alex, seen, "sam")!!
        assertEquals(emptyList<WatchItem>(), row(moved.nextCurrentData))
        assertEquals(listOf(seen), row(moved.profiles.first { it.id == "sam" }.data))

        val later = LaterItem(key = WatchLater.key(seen), title = seen.title, packageName = youTube, watching = seen)
        val movedLater = Profiles.moveLaterItem(profiles, "alex", alex.copy(watchLater = listOf(later)), later, "sam", nowMillis = 30)!!
        assertEquals(emptyList<WatchItem>(), row(movedLater.nextCurrentData))
        assertEquals(listOf(seen), row(movedLater.profiles.first { it.id == "sam" }.data))
    }

    @Test
    fun `a moved YouTube video takes its copies under other names with it`() {
        val youTube = "com.google.android.youtube.tv"
        val video = WatchItem(youTube, "How bridges work", 300_000, 1_200_000, at = 20, link = "https://www.youtube.com/watch?v=aaaaaaaaaaa")
        val older = video.copy(title = "How bridges work!", at = 10, link = null)
        val alex = ProfileData(seen = listOf(older))
        val profiles = listOf(UserProfile("alex", "Alex", data = alex), UserProfile("sam", "Sam"))
        fun row(shared: List<WatchItem>, data: ProfileData) = Watching.row(shared, data.seen, setOf(youTube), data.hidden)

        val moved = Profiles.moveWatchItem(profiles, "alex", alex, video, "sam")!!
        assertEquals(emptyList<WatchItem>(), row(emptyList(), moved.nextCurrentData))

        val seen = ProfileData(seen = listOf(video))
        val movedShared = Profiles.moveWatchItem(profiles, "alex", seen, video, "sam", shared = listOf(older))!!
        assertEquals(emptyList<WatchItem>(), row(listOf(older), movedShared.nextCurrentData))
        assertEquals(listOf(video), row(listOf(older), movedShared.profiles.first { it.id == "sam" }.data))

        val later = LaterItem(key = WatchLater.key(video), title = video.title, packageName = youTube, watching = video)
        val movedLater = Profiles.moveLaterItem(profiles, "alex", seen.copy(watchLater = listOf(later)), later, "sam", nowMillis = 30, shared = listOf(older))!!
        assertEquals(emptyList<WatchItem>(), row(listOf(older), movedLater.nextCurrentData))
    }

    @Test
    fun `a YouTube video moved to a profile that removed it under another name shows there`() {
        val youTube = "com.google.android.youtube.tv"
        val video = WatchItem(youTube, "How bridges work", 300_000, 1_200_000, at = 20, link = "https://www.youtube.com/watch?v=aaaaaaaaaaa")
        val theirs = video.copy(title = "How Bridges Work (Full)", at = 10)
        val alex = ProfileData(seen = listOf(video))
        val sam = ProfileData(seen = listOf(theirs), hidden = theirs.hideKeys.associateWith { 30L })
        val profiles = listOf(UserProfile("alex", "Alex", data = alex), UserProfile("sam", "Sam", data = sam))
        fun samsRow(moved: Profiles.MoveWatchItemResult?) = moved!!.profiles.first { it.id == "sam" }.data.let {
            Watching.row(emptyList(), it.seen, setOf(youTube), it.hidden)
        }

        assertEquals(listOf(video), samsRow(Profiles.moveWatchItem(profiles, "alex", alex, video, "sam")))
        val later = LaterItem(key = WatchLater.key(video), title = video.title, packageName = youTube, watching = video)
        assertEquals(listOf(video), samsRow(Profiles.moveLaterItem(profiles, "alex", alex.copy(watchLater = listOf(later)), later, "sam", nowMillis = 30)))
    }

    @Test
    fun `rename, recolor, initial, and sanitizeName handle edge cases`() {
        val profiles = listOf(UserProfile(id = "a", name = "Alex", colorIndex = 0))
        val renamed = Profiles.rename(profiles, "a", "  Alex   Smith  ")
        assertEquals("Alex Smith", renamed.single().name)
        assertEquals("A", renamed.single().initial)
        // Blank rename keeps previous name.
        assertEquals(renamed, Profiles.rename(renamed, "a", "   "))

        val recolored = Profiles.setColor(renamed, "a", -1)
        assertEquals(Profiles.COLOR_COUNT - 1, recolored.single().colorSlot)

        val light = Profiles.setLightTheme(recolored, "a", true)
        assertTrue(light.single().lightTheme)
        assertTrue(light.single().toSyncedProfile().toUserProfile().lightTheme)
        assertTrue(!Profiles.setLightTheme(light, "a", false).single().lightTheme)

        assertEquals("?", UserProfile(id = "x", name = "   ").initial)
        assertEquals(Profiles.MAX_NAME_LENGTH, Profiles.sanitizeName("a".repeat(50)).length)
    }

    @Test
    fun `others excludes active profile`() {
        val profiles = listOf(
            UserProfile(id = "a", name = "Alex"),
            UserProfile(id = "s", name = "Sam"),
            UserProfile(id = "k", name = "Kids"),
        )
        assertEquals(listOf("s", "k"), Profiles.others(profiles, "a").map { it.id })
        assertEquals(listOf("a", "k"), Profiles.others(profiles, "s").map { it.id })
        assertTrue(Profiles.others(emptyList(), null).isEmpty())
    }

    @Test
    fun `deleting a profile and adding another does not reuse the deleted profile ID`() {
        val added1 = Profiles.add(emptyList(), null, ProfileData(), "Sam")!!
        val deleted = Profiles.delete(added1.profiles, added1.activeProfileId, ProfileData(), added1.added.id)!!
        val added2 = Profiles.add(deleted.profiles, deleted.activeProfileId, ProfileData(), "Kids")!!
        assertTrue(added1.added.id != added2.added.id)
    }

    @Test
    fun `moveLaterItem moves Watch later item to target profile and hides its underlying Continue watching key`() {
        val watching = WatchItem("netflix", "Severance", 100_000, 3_600_000, at = 500L)
        val later = WatchLater.from(watching).copy(savedAt = 600L)
        val alexData = ProfileData(seen = listOf(watching), watchLater = listOf(later))
        val alex = UserProfile(id = "alex", name = "Alex", data = alexData)
        val sam = UserProfile(id = "sam", name = "Sam")

        val moved = Profiles.moveLaterItem(
            profiles = listOf(alex, sam),
            activeId = "alex",
            currentData = alexData,
            item = later,
            targetId = "sam",
            nowMillis = 1000L,
        )!!
        assertTrue(moved.nextCurrentData.watchLater.isEmpty())
        assertTrue(moved.nextCurrentData.seen.isEmpty())
        assertEquals(1000L, moved.nextCurrentData.hidden[watching.key])
        val samAfter = moved.profiles.first { it.id == "sam" }
        assertEquals(listOf(later.key), samAfter.data.watchLater.map { it.key })
        assertEquals(1000L, samAfter.data.watchLater.single().savedAt)
        assertEquals(listOf(watching.key), samAfter.data.seen.map { it.key })

        // Moving back to Alex clears Alex's hide marker and restores Alex's seen record so removing from Watch later can restore it.
        val movedBack = Profiles.moveLaterItem(
            profiles = moved.profiles,
            activeId = "sam",
            currentData = samAfter.data,
            item = samAfter.data.watchLater.single(),
            targetId = "alex",
            nowMillis = 2000L,
        )!!
        val alexBack = movedBack.profiles.first { it.id == "alex" }
        assertTrue(watching.key !in alexBack.data.hidden)
        assertEquals(listOf(later.key), alexBack.data.watchLater.map { it.key })
        assertEquals(listOf(watching.key), alexBack.data.seen.map { it.key })
    }

    @Test
    fun `moveLaterItem hides linked playlist copy when moving a shared YouTube watchlist item`() {
        val sharedWatchlist = WatchItem(
            packageName = "com.google.android.youtube.tv",
            title = "Shared YT Video",
            at = 500L,
            link = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            isWatchlist = true,
        )
        val later = WatchLater.fromSharedWatchlist(listOf(sharedWatchlist), emptyList(), emptyList()).single()
        assertEquals("dQw4w9WgXcQ", later.youTubeId)
        val playlistVideo = YouTubeChannelVideo(id = "dQw4w9WgXcQ", title = "Shared YT Video", publishedAtMillis = 400L)
        val alexData = ProfileData(
            youtubePlaylistId = "PL1",
            cachedPlaylistVideos = listOf(playlistVideo),
        )
        val alex = UserProfile(id = "alex", name = "Alex", data = alexData)
        val sam = UserProfile(id = "sam", name = "Sam")

        val moved = Profiles.moveLaterItem(
            profiles = listOf(alex, sam),
            activeId = "alex",
            currentData = alexData,
            item = later,
            targetId = "sam",
            nowMillis = 1000L,
            shared = listOf(sharedWatchlist),
        )!!
        assertEquals(1000L, moved.nextCurrentData.hidden[sharedWatchlist.key])
        assertTrue("dQw4w9WgXcQ" in moved.nextCurrentData.hiddenYouTubeVideos)
        val samAfter = moved.profiles.first { it.id == "sam" }
        assertEquals(listOf(later.key), samAfter.data.watchLater.map { it.key })
        assertTrue(samAfter.data.seen.isEmpty())
    }

    @Test
    fun `moveFollowedSeries, moveFollowedYouTubeChannel, moveRecommendation, and moveFollowedSport transfer items cleanly`() {
        val series = FollowedSeries("tv/10", "Severance")
        val channel = FollowedYouTubeChannel("UC1234567890123456789012", "Veritasium")
        val rec = RecommendedTitle(
            key = "rec/movie/42",
            title = "Arrival",
            packageName = "netflix",
            serviceName = "Netflix",
            tmdbId = "movie/42",
        )
        val sport = FollowedSport("eng.1", "Premier League", "359", "Arsenal")
        val alexData = ProfileData(
            followedSeries = listOf(series),
            followedYouTubeChannels = listOf(channel),
            followedSports = listOf(sport),
        )
        val alex = UserProfile(id = "alex", name = "Alex", data = alexData)
        val sam = UserProfile(id = "sam", name = "Sam")
        val profiles = listOf(alex, sam)

        val movedSeries = Profiles.moveFollowedSeries(profiles, "alex", alexData, series, "sam")!!
        assertTrue(movedSeries.nextCurrentData.followedSeries.isEmpty())
        assertEquals(listOf("tv/10"), movedSeries.profiles.first { it.id == "sam" }.data.followedSeries.map { it.tmdbId })

        val movedChannel = Profiles.moveFollowedYouTubeChannel(movedSeries.profiles, "alex", movedSeries.nextCurrentData, channel, "sam")!!
        assertTrue(movedChannel.nextCurrentData.followedYouTubeChannels.isEmpty())
        assertEquals(listOf(channel.channelId), movedChannel.profiles.first { it.id == "sam" }.data.followedYouTubeChannels.map { it.channelId })

        val movedRec = Profiles.moveRecommendation(movedChannel.profiles, "alex", movedChannel.nextCurrentData, rec, "sam", nowMillis = 500L)!!
        assertTrue(Recommendations.hideKey(rec) in movedRec.nextCurrentData.hiddenRecommendations)
        assertEquals(listOf("Arrival"), movedRec.profiles.first { it.id == "sam" }.data.watchLater.map { it.title })

        val movedSport = Profiles.moveFollowedSport(movedRec.profiles, "alex", movedRec.nextCurrentData, sport, "sam")!!
        assertTrue(movedSport.nextCurrentData.followedSports.isEmpty())
        assertEquals(listOf(sport.key), movedSport.profiles.first { it.id == "sam" }.data.followedSports.map { it.key })
    }

    @Test
    fun `favorite channels, channel order, and hidden channels are per profile and favorite channels sync`() {
        val alexData = ProfileData(
            favoriteChannels = listOf("bbc-one", "itv1"),
            channelOrder = listOf("c4", "five"),
            hiddenChannels = setOf("cbbc"),
        )
        val added = Profiles.add(emptyList(), null, alexData, "Sam")!!
        assertEquals(alexData, added.profiles[0].data)
        assertTrue(added.profiles[1].data.favoriteChannels.isEmpty())
        assertTrue(added.profiles[1].data.channelOrder.isEmpty())
        assertTrue(added.profiles[1].data.hiddenChannels.isEmpty())

        val switchedToSam = Profiles.switchTo(added.profiles, added.activeProfileId, alexData, added.added.id)!!
        assertTrue(switchedToSam.nextData.favoriteChannels.isEmpty())

        val samData = switchedToSam.nextData.copy(
            favoriteChannels = listOf("cbbc", "cbeebies"),
            hiddenChannels = setOf("bbc-news"),
        )
        val backToAlex = Profiles.switchTo(switchedToSam.profiles, switchedToSam.activeProfileId, samData, Profiles.DEFAULT_ID)!!
        assertEquals(listOf("bbc-one", "itv1"), backToAlex.nextData.favoriteChannels)
        assertEquals(listOf("c4", "five"), backToAlex.nextData.channelOrder)
        assertEquals(setOf("cbbc"), backToAlex.nextData.hiddenChannels)

        val synced = backToAlex.profiles.first { it.id == added.added.id }.toSyncedProfile()
        assertEquals(listOf("cbbc", "cbeebies"), synced.favoriteChannels)
        val restored = synced.toUserProfile(existing = backToAlex.profiles.first { it.id == added.added.id })
        assertEquals(listOf("cbbc", "cbeebies"), restored.data.favoriteChannels)
        assertEquals(setOf("bbc-news"), restored.data.hiddenChannels)
    }

    @Test
    fun stepCycleAdvancesPendingTargetAndWrapsAround() {
        val alex = UserProfile("alex", "Alex", 0)
        val sam = UserProfile("sam", "Sam", 1)
        val kids = UserProfile("kids", "Kids", 2)

        assertEquals(null, Profiles.stepCycle(listOf(alex), "alex", null))
        val profiles = listOf(alex, sam, kids)
        assertEquals(sam, Profiles.stepCycle(profiles, activeId = "alex", pendingId = null))
        assertEquals(kids, Profiles.stepCycle(profiles, activeId = "alex", pendingId = "sam"))
        assertEquals(alex, Profiles.stepCycle(profiles, activeId = "alex", pendingId = "kids"))
    }
}
