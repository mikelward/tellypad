package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.time.OffsetDateTime

class YouTubeChannelsTest {
    private val validChannelId = "UC0intLFzLaudFG-xAvUEO-A"
    private val secondChannelId = "UCBcRF18a7Qf58cCRy5xuWwQ"
    private val nowMillis = OffsetDateTime.parse("2026-12-30T18:00:00Z").toInstant().toEpochMilli()

    @Test
    fun `validates YouTube channel IDs and builds feed URLs`() {
        assertTrue(YouTubeChannels.isValidChannelId(validChannelId))
        assertFalse(YouTubeChannels.isValidChannelId("not-a-channel"))
        assertFalse(YouTubeChannels.isValidChannelId("UCshort"))
        assertFalse(YouTubeChannels.isValidChannelId("UC0intLFzLaudFG-xAvUEO-A&evil=1"))
        assertEquals(
            "https://www.youtube.com/feeds/videos.xml?channel_id=$validChannelId",
            YouTubeChannels.feedUrl(validChannelId),
        )
        try {
            YouTubeChannels.feedUrl("../evil")
            fail("Expected invalid channel ID to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test
    fun `parses YouTube Atom RSS feed newest first with 16x9 mqdefault thumbnails`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns:media="http://search.yahoo.com/mrss/" xmlns="http://www.w3.org/2005/Atom">
              <yt:channelId>$validChannelId</yt:channelId>
              <title>Blender Studio</title>
              <entry>
                <id>yt:video:aqz-KE-bpKQ</id>
                <yt:videoId>aqz-KE-bpKQ</yt:videoId>
                <title>Big Buck Bunny 4K</title>
                <author><name>Blender Studio</name></author>
                <published>2026-12-28T12:00:00+00:00</published>
                <media:group>
                  <media:title>Ignored Media Title</media:title>
                  <media:thumbnail url="https://i2.ytimg.com/vi/aqz-KE-bpKQ/hqdefault.jpg" width="480" height="360"/>
                </media:group>
              </entry>
              <entry>
                <id>yt:video:YE7VzlLtp-4</id>
                <yt:videoId>YE7VzlLtp-4</yt:videoId>
                <title>Sintel Behind the Scenes</title>
                <author><name>Blender Studio</name></author>
                <published>2026-12-30T10:00:00+00:00</published>
                <media:group>
                  <media:thumbnail url="https://i2.ytimg.com/vi/YE7VzlLtp-4/hqdefault.jpg" width="480" height="360"/>
                </media:group>
              </entry>
              <entry>
                <yt:videoId>bad id!</yt:videoId>
                <title>Invalid ID</title>
                <published>2026-12-30T11:00:00+00:00</published>
              </entry>
              <entry>
                <yt:videoId>YE7VzlLtp-4</yt:videoId>
                <title>Duplicate</title>
                <published>2026-12-30T09:00:00+00:00</published>
              </entry>
            </feed>
        """.trimIndent()

        val feed = YouTubeChannels.parseFeed(xml, fallbackChannelId = validChannelId)
        assertEquals(validChannelId, feed.channelId)
        assertEquals("Blender Studio", feed.name)
        assertEquals(listOf("YE7VzlLtp-4", "aqz-KE-bpKQ"), feed.videos.map { it.id })
        assertEquals("Sintel Behind the Scenes", feed.videos[0].title)
        assertEquals("https://i.ytimg.com/vi/YE7VzlLtp-4/mqdefault.jpg", feed.videos[0].thumbnail)
        assertEquals("Big Buck Bunny 4K", feed.videos[1].title)
    }

    @Test
    fun `rejects malformed XML and DOCTYPE XXE feeds without leaking payload`() {
        val xxe = """
            <?xml version="1.0"?>
            <!DOCTYPE feed [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <feed><title>&xxe;</title></feed>
        """.trimIndent()
        try {
            YouTubeChannels.parseFeed(xxe, validChannelId)
            fail("Expected DOCTYPE feed to throw IOException")
        } catch (e: IOException) {
            assertFalse(e.message.orEmpty().contains("passwd"))
        }
    }

    @Test
    fun `updates surfaces recent unwatched uploads capped per channel and excludes Continue watching and hidden videos`() {
        val day = 24L * 60 * 60 * 1000
        val ch1 = FollowedYouTubeChannel(
            channelId = validChannelId,
            name = "Channel One",
            latestVideos = listOf(
                YouTubeChannelVideo("vidNew00001", "Brand New Upload", nowMillis - 2 * 3_600_000L, "https://i.ytimg.com/vi/vidNew00001/mqdefault.jpg"),
                YouTubeChannelVideo("vidWatch002", "Already Watching", nowMillis - 4 * 3_600_000L),
                YouTubeChannelVideo("vidHidden03", "Dismissed Upload", nowMillis - 5 * 3_600_000L),
                YouTubeChannelVideo("vidSecond04", "Second Recent", nowMillis - 2 * day),
                YouTubeChannelVideo("vidThird005", "Third Recent Capped", nowMillis - 3 * day),
                YouTubeChannelVideo("vidTooOld06", "Old Upload", nowMillis - 20 * day),
            ),
            checkedAtMillis = nowMillis,
        )
        val ch2 = FollowedYouTubeChannel(
            channelId = secondChannelId,
            name = "Channel Two",
            latestVideos = listOf(
                YouTubeChannelVideo("vidOther007", "Title Match Watching", nowMillis - 3_600_000L),
                YouTubeChannelVideo("vidOther008", "Fresh From Two", nowMillis - 6 * 3_600_000L),
                YouTubeChannelVideo("vidSameTit9", "Weekly update", nowMillis - 7 * 3_600_000L),
            ),
            checkedAtMillis = nowMillis,
        )
        val watching = listOf(
            WatchItem(
                packageName = "com.google.android.youtube.tv",
                title = "Weekly update",
                link = "https://www.youtube.com/watch?v=vidWatch002",
            ),
            WatchItem(
                packageName = "com.google.android.youtube.tv",
                title = "Title Match Watching",
                channel = "Channel Two",
            ),
            WatchItem(
                packageName = "com.google.android.youtube.tv",
                title = "Brand New Upload",
                channel = "Different Channel",
            ),
        )

        val uncappedBackfill = YouTubeChannels.updates(
            followed = listOf(ch1, ch2),
            nowMillis = nowMillis,
            watching = watching,
            hiddenVideoIds = setOf("vidHidden03"),
            minUpdates = 0,
        )
        assertEquals(
            listOf("vidNew00001", "vidOther008", "vidSameTit9", "vidSecond04"),
            uncappedBackfill.map { it.video.id },
        )
        assertEquals("https://www.youtube.com/watch?v=vidNew00001", uncappedBackfill.first().toYouTubeVideo().watchUrl)

        // When fewer than MIN_UPDATES fresh uploads exist, older and additional uploads backfill the row.
        val backfilled = YouTubeChannels.updates(
            followed = listOf(ch1, ch2),
            nowMillis = nowMillis,
            watching = watching,
            hiddenVideoIds = setOf("vidHidden03"),
        )
        assertEquals(
            listOf("vidNew00001", "vidOther008", "vidSameTit9", "vidSecond04", "vidThird005", "vidTooOld06"),
            backfilled.map { it.video.id },
        )
    }

    @Test
    fun `follow, unfollow, refresh interval, and API channel parsers work`() {
        val ch = FollowedYouTubeChannel(validChannelId, "Blender Studio")
        val added = YouTubeChannels.follow(emptyList(), ch)
        assertTrue(YouTubeChannels.isFollowed(added, validChannelId))
        assertEquals(added, YouTubeChannels.follow(added, ch))
        assertEquals(emptyList<FollowedYouTubeChannel>(), YouTubeChannels.unfollow(added, validChannelId))
        assertTrue(YouTubeChannels.needsRefresh(ch, nowMillis))
        assertFalse(YouTubeChannels.needsRefresh(ch.copy(checkedAtMillis = nowMillis - 10_000L), nowMillis))
        assertTrue(YouTubeChannels.needsRefresh(ch.copy(checkedAtMillis = nowMillis - YouTubeChannels.REFRESH_INTERVAL_MILLIS), nowMillis))

        val videoBody = """{"items":[{"id":"aqz-KE-bpKQ","snippet":{"channelId":"$validChannelId","channelTitle":"Blender &amp; Friends"}}]}"""
        assertEquals(
            YouTubeChannelRef(validChannelId, "Blender & Friends"),
            YouTubeVideos.parseVideoChannel(videoBody),
        )

        val channelSearchBody = """{"items":[
            {"id":{"channelId":"$secondChannelId"},"snippet":{"channelTitle":"Blender Fan Clips"}},
            {"id":{"channelId":"$validChannelId"},"snippet":{"channelTitle":"Blender Studio"}}
        ]}"""
        val channels = YouTubeVideos.parseChannelSearch(channelSearchBody)
        assertEquals(2, channels.size)
        assertEquals(
            YouTubeChannelRef(validChannelId, "Blender Studio"),
            YouTubeVideos.pickChannel("blender studio", channels),
        )
        assertNull(YouTubeVideos.pickChannel("Completely Different", channels))
    }

    @Test
    fun `completedVideoIds matches finished uploads by ID, title, or prior session metadata`() {
        val ch = FollowedYouTubeChannel(
            channelId = validChannelId,
            name = "Blender Studio",
            latestVideos = listOf(
                YouTubeChannelVideo("aqz-KE-bpKQ", "Big Buck Bunny 4K", nowMillis - 3_600_000L),
                YouTubeChannelVideo("YE7VzlLtp-4", "Sintel Behind the Scenes", nowMillis - 7_200_000L),
            ),
            checkedAtMillis = nowMillis,
        )
        val followed = listOf(ch)

        // Unfinished (< 95%) is ignored.
        val partway = WatchItem(
            packageName = "com.google.android.youtube.tv",
            title = "Big Buck Bunny 4K",
            positionMillis = 5 * 60_000L,
            durationMillis = 15 * 60_000L,
            link = "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
        )
        assertEquals(emptySet<String>(), YouTubeChannels.completedVideoIds(partway, followed))

        // Finished (95%+) matches by video ID and by title even without link/art.
        assertEquals(
            setOf("aqz-KE-bpKQ"),
            YouTubeChannels.completedVideoIds(partway.copy(positionMillis = 15 * 60_000L), followed),
        )
        assertEquals(
            setOf("YE7VzlLtp-4"),
            YouTubeChannels.completedVideoIds(
                WatchItem(
                    packageName = "com.google.android.youtube.tv",
                    title = "Sintel Behind the Scenes",
                    positionMillis = 4 * 60_000L,
                    durationMillis = 4 * 60_000L,
                ),
                followed,
            ),
        )

        // Completion report missing link/channel inherits them from previous seen WatchItem.
        val preFeedFinished = WatchItem(
            packageName = "com.google.android.youtube.tv",
            title = "Brand New Unfetched Upload",
            positionMillis = 19 * 60_000L,
            durationMillis = 20 * 60_000L,
        )
        val previous = preFeedFinished.copy(
            positionMillis = 5 * 60_000L,
            link = "https://www.youtube.com/watch?v=newUpload01",
            channel = "Blender Studio",
        )
        assertEquals(
            setOf("newUpload01"),
            YouTubeChannels.completedVideoIds(preFeedFinished, followed, previous = previous),
        )

        // Known video ID only hides that exact upload, even if another upload shares the same title.
        val dupChannel = ch.copy(
            latestVideos = ch.latestVideos + YouTubeChannelVideo("dupTitle001", "Big Buck Bunny 4K", nowMillis - 1_000L),
        )
        assertEquals(
            setOf("aqz-KE-bpKQ"),
            YouTubeChannels.completedVideoIds(partway.copy(positionMillis = 15 * 60_000L), listOf(dupChannel)),
        )
        // Known video ID from an unrelated channel with a colliding title does not hide followed uploads.
        assertEquals(
            emptySet<String>(),
            YouTubeChannels.completedVideoIds(
                WatchItem(
                    packageName = "com.google.android.youtube.tv",
                    title = "Big Buck Bunny 4K",
                    positionMillis = 15 * 60_000L,
                    durationMillis = 15 * 60_000L,
                    link = "https://www.youtube.com/watch?v=otherVid001",
                ),
                listOf(dupChannel),
            ),
        )

        // Unrelated channel and non-YouTube apps are ignored.
        assertEquals(
            emptySet<String>(),
            YouTubeChannels.completedVideoIds(
                WatchItem(
                    packageName = "com.google.android.youtube.tv",
                    title = "Some Other Video",
                    positionMillis = 15 * 60_000L,
                    durationMillis = 15 * 60_000L,
                    link = "https://www.youtube.com/watch?v=otherVid001",
                    channel = "Other Channel",
                ),
                followed,
            ),
        )
        assertEquals(
            emptySet<String>(),
            YouTubeChannels.completedVideoIds(
                partway.copy(packageName = "com.netflix.ninja", positionMillis = 15 * 60_000L),
                followed,
            ),
        )
    }

    @Test
    fun `markChecked advances checkedAtMillis while preserving cached uploads`() {
        val video = YouTubeChannelVideo("aqz-KE-bpKQ", "Big Buck Bunny 4K", nowMillis - 3_600_000L)
        val ch = FollowedYouTubeChannel(validChannelId, "Blender Studio", listOf(video), checkedAtMillis = 1_000L)
        val checked = YouTubeChannels.markChecked(ch, nowMillis)
        assertEquals(listOf(video), checked.latestVideos)
        assertEquals(nowMillis, checked.checkedAtMillis)
        assertFalse(YouTubeChannels.needsRefresh(checked, nowMillis + 30 * 60 * 1000L))
        assertTrue(YouTubeChannels.needsRefresh(checked, nowMillis + YouTubeChannels.REFRESH_INTERVAL_MILLIS))
    }

    @Test
    fun `rememberHiddenVideos retains pre-feed completions and caps at MAX_HIDDEN_VIDEOS`() {
        val retained = YouTubeChannels.rememberHiddenVideos(
            existing = setOf("preFeed0001", "aqz-KE-bpKQ"),
            adding = listOf("YE7VzlLtp-4", "invalid!"),
        )
        assertEquals(setOf("preFeed0001", "aqz-KE-bpKQ", "YE7VzlLtp-4"), retained)

        val full = (1..YouTubeChannels.MAX_HIDDEN_VIDEOS)
            .mapTo(LinkedHashSet()) { "vid%08d".format(it) }
        val capped = YouTubeChannels.rememberHiddenVideos(full, listOf("newestVid01"))
        assertEquals(YouTubeChannels.MAX_HIDDEN_VIDEOS, capped.size)
        assertFalse("vid00000001" in capped)
        assertTrue("newestVid01" in capped)
    }

    @Test
    fun `parseFeed detects Shorts links and updates caps to one per channel when more than 5 total`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns="http://www.w3.org/2005/Atom">
              <yt:channelId>UC0intLFzLaudFG-xAvUEO-A</yt:channelId>
              <title>Blender Studio</title>
              <entry>
                <yt:videoId>shortVid001</yt:videoId>
                <title>Quick Tip</title>
                <link rel="alternate" href="https://www.youtube.com/shorts/shortVid001"/>
                <published>2026-12-30T12:00:00+00:00</published>
              </entry>
              <entry>
                <yt:videoId>longVid0001</yt:videoId>
                <title>Full Breakdown</title>
                <link rel="alternate" href="https://www.youtube.com/watch?v=longVid0001"/>
                <published>2026-12-29T12:00:00+00:00</published>
              </entry>
            </feed>
        """.trimIndent()
        val feed = YouTubeChannels.parseFeed(xml, "UC0intLFzLaudFG-xAvUEO-A")
        assertEquals(2, feed.videos.size)
        assertTrue(feed.videos[0].isShort)
        assertFalse(feed.videos[1].isShort)

        val now = 1_800_000_000_000L
        val channelWithBoth = FollowedYouTubeChannel("UC0intLFzLaudFG-xAvUEO-A", "Blender Studio", feed.videos)
        assertEquals(
            listOf("shortVid001", "longVid0001"),
            YouTubeChannels.updates(listOf(channelWithBoth), now, includeShorts = true).map { it.video.id },
        )
        assertEquals(
            listOf("longVid0001"),
            YouTubeChannels.updates(listOf(channelWithBoth), now, includeShorts = false).map { it.video.id },
        )

        // With 6 channels each having 2 fresh uploads (12 total > 5), cap strictly to 1 per channel.
        val sixChannels = (1..6).map { idx ->
            FollowedYouTubeChannel(
                channelId = "UC000000000000000000000$idx",
                name = "Channel $idx",
                latestVideos = listOf(
                    YouTubeChannelVideo("ch${idx}vid00001", "Newest $idx", now - idx * 60_000L),
                    YouTubeChannelVideo("ch${idx}vid00002", "Second $idx", now - idx * 60_000L - 1_000L),
                ),
            )
        }
        val capped = YouTubeChannels.updates(sixChannels, now)
        assertEquals(6, capped.size)
        assertEquals(6, capped.map { it.channel.channelId }.toSet().size)
        assertEquals((1..6).map { "ch${it}vid00001" }, capped.map { it.video.id })
    }
}
