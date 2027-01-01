package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTvTest {
    @Test
    fun `builds live channels with currently-airing programs and skips hidden or preview channels`() {
        val now = 1_000_000L
        val channels = listOf(
            ChannelRow(1L, "101", "BBC One", browsable = 1L, type = "TYPE_DVB_T", packageName = "com.tv.tuner"),
            ChannelRow(2L, "205", "Pluto Sci-Fi", browsable = 1L, type = "TYPE_OTHER", packageName = "tv.pluto.android"),
            ChannelRow(3L, "999", "Hidden Channel", browsable = 0L, type = "TYPE_DVB_T", packageName = "com.tv.tuner"),
            ChannelRow(4L, null, "Preview Row", browsable = 1L, type = LiveTv.TYPE_PREVIEW, packageName = "bbc.iplayer.android"),
            ChannelRow(5L, "5", "  ", browsable = 1L, type = "TYPE_DVB_T", packageName = "com.tv.tuner"),
        )
        val programs = listOf(
            // Past program — ignored.
            ProgramRow(1L, "Earlier News", startMillis = now - 60_000L, endMillis = now - 1_000L),
            // Currently airing on BBC One.
            ProgramRow(1L, "Match of the Day", startMillis = now - 10_000L, endMillis = now + 50_000L),
            // Future program on Pluto Sci-Fi — ignored.
            ProgramRow(2L, "Later Movie", startMillis = now + 10_000L, endMillis = now + 70_000L),
        )

        val built = LiveTv.build(channels, programs, now)
        assertEquals(2, built.size)
        assertEquals("101 BBC One", built[0].label)
        assertEquals("Match of the Day", built[0].nowPlaying)
        assertEquals(now + 50_000L, built[0].programEndsAtMillis)
        assertEquals("205 Pluto Sci-Fi", built[1].label)
        assertEquals(null, built[1].nowPlaying)
        assertEquals(null, built[1].programEndsAtMillis)
        assertEquals(now + 10_000L, built[1].nextProgramStartsAtMillis)
        assertEquals(now + 10_000L, LiveTv.nextBoundaryMillis(built, now))
        assertEquals(null, LiveTv.nextBoundaryMillis(built, now + 70_000L))
    }

    @Test
    fun `a program starting after a gap is the next change when nothing ends sooner`() {
        val now = 1_000_000L
        val channels = listOf(
            ChannelRow(1L, null, "One", browsable = 1L, type = null, packageName = null),
            ChannelRow(2L, null, "Two", browsable = 1L, type = null, packageName = null),
        )
        val built = LiveTv.build(
            channels,
            listOf(
                ProgramRow(1L, "On now", startMillis = now - 1_000L, endMillis = now + 90_000L),
                ProgramRow(2L, "Later", startMillis = now + 60_000L, endMillis = now + 80_000L),
                ProgramRow(2L, "Next", startMillis = now + 30_000L, endMillis = now + 60_000L),
            ),
            now,
        )
        assertEquals(now + 30_000L, LiveTv.nextBoundaryMillis(built, now))
        assertEquals(null, built[1].nowPlaying)
    }

    @Test
    fun `channels already shown keep their place when the program that matched ends`() {
        val one = LiveChannel(1L, null, "One", nowPlaying = "Match of the Day")
        val two = LiveChannel(2L, null, "Two", nowPlaying = "Match Point")
        val now = listOf(one.copy(nowPlaying = "News"), two, LiveChannel(3L, null, "Match TV"))
        val held = LiveTv.holdStill(listOf(one, two), LiveTv.find("match", now), now)
        assertEquals(listOf(1L, 2L, 3L), held.map { it.id })
        assertEquals("News", held.first().nowPlaying)
        assertEquals(null, LiveTv.match("match", held.first()))
        // One that's no longer on the TV goes.
        assertEquals(listOf(2L), LiveTv.holdStill(listOf(one, two), listOf(two), listOf(two)).map { it.id })
    }

    @Test
    fun `finds live channels by name, channel number, or currently-airing program`() {
        val channels = listOf(
            LiveChannel(1L, "101", "BBC One", nowPlaying = "Match of the Day"),
            LiveChannel(2L, "205", "Pluto Sci-Fi", nowPlaying = "Star Trek"),
        )

        assertEquals(listOf(1L), LiveTv.find("bbc", channels).map { it.id })
        assertEquals(listOf(1L), LiveTv.find("101", channels).map { it.id })
        assertEquals(listOf(1L), LiveTv.find("match", channels).map { it.id })
        assertEquals(listOf(2L), LiveTv.find("trek", channels).map { it.id })
        assertEquals(emptyList<Long>(), LiveTv.find("   ", channels).map { it.id })
    }

    @Test
    fun `homeChannels focuses on news, weather, and breakfast while excluding films and hidden channels`() {
        val breakfast = LiveChannel(1L, "101", "BBC One", nowPlaying = "BBC Breakfast")
        val weather = LiveChannel(2L, "102", "The Weather Channel", nowPlaying = "Local Forecast")
        val newsNoEpg = LiveChannel(3L, "201", "Sky News", nowPlaying = null)
        val taggedNews = LiveChannel(4L, "104", "Channel 4", nowPlaying = "Evening Update", programKind = ProgramKind.NEWS)
        val gmb = LiveChannel(5L, "103", "ITV1", nowPlaying = "Good Morning Britain")
        val drama = LiveChannel(6L, "105", "Drama TV", nowPlaying = "The Crown")
        val film = LiveChannel(7L, "301", "Film4", nowPlaying = "Breakfast at Tiffany's", programKind = ProgramKind.FILM)
        val hidden = LiveChannel(8L, "202", "BBC News", nowPlaying = "BBC News at Six")
        val excluded = LiveChannel(9L, "203", "CNN", nowPlaying = "CNN Newsroom")

        val choices = ChannelChoices(
            favorites = listOf(gmb.choiceKey),
            hidden = setOf(hidden.choiceKey),
        )
        val picked = LiveTv.homeChannels(
            channels = listOf(breakfast, weather, newsNoEpg, taggedNews, gmb, drama, film, hidden, excluded),
            choices = choices,
            excludeChannelIds = setOf(excluded.id),
        )

        assertEquals(
            listOf(gmb.id, breakfast.id, weather.id, taggedNews.id, newsNoEpg.id),
            picked.map { it.id },
        )
    }

    @Test
    fun `channels added to the guide are only on this TV when one of their apps is`() {
        val tuner = LiveChannel(1L, "101", "BBC One", packageName = "com.example.tuner")
        val guide = UkGuide.live(null, now = 0)
        val jellyfin = LiveChannel(LocalLiveTv.FIRST_ID, name = "Sky News", packageName = "org.jellyfin.androidtv")
        val all = listOf(tuner) + guide + jellyfin
        fun names(vararg installed: String) = LiveTv.onThisTv(all, installed.toSet()).map { it.name }

        // The TV's own work without an app of the user's.
        assertEquals(listOf("BBC One"), names())
        assertEquals(listOf("BBC One", "ITV1", "ITV2", "ITV3", "ITV4"), names(Services.all.first { it.id == "itvx" }.packages.first()).take(5))
        // Any of a service's or server's apps will do.
        for (app in Services.all.first { it.id == "itvx" }.packages) assertTrue("ITV1" in names(app))
        assertEquals(listOf("BBC One", "Sky News"), names("org.jellyfin.mobile"))
    }

    @Test
    fun `homeChannels matches Today and German breakfast and news shows without matching unrelated titles`() {
        val today = LiveChannel(1L, "4", "NBC", nowPlaying = "Today")
        val notToday = LiveChannel(2L, "5", "MovieNet", nowPlaying = "Not Today")
        val tagesschau = LiveChannel(3L, "1", "Das Erste", nowPlaying = "Tagesschau")
        val sunrise = LiveChannel(4L, "7", "Seven", nowPlaying = "Sunrise")
        val picked = LiveTv.homeChannels(listOf(today, notToday, tagesschau, sunrise))
        assertEquals(listOf(today.id, tagesschau.id, sunrise.id), picked.map { it.id })
    }

    @Test
    fun `homeChannels discards expired program data when nowMillis is provided`() {
        val now = 2_000_000L
        val expiredBreakfast = LiveChannel(1L, "101", "BBC One", nowPlaying = "BBC Breakfast", programEndsAtMillis = now - 1_000L)
        val expiredNewsChannel = LiveChannel(2L, "201", "BBC News", nowPlaying = "Morning News", programEndsAtMillis = now)
        val activeNews = LiveChannel(3L, "104", "Channel 4", nowPlaying = "Channel 4 News", programEndsAtMillis = now + 60_000L)

        val picked = LiveTv.homeChannels(listOf(expiredBreakfast, expiredNewsChannel, activeNews), nowMillis = now)
        assertEquals(listOf(activeNews.id, expiredNewsChannel.id), picked.map { it.id })
        assertEquals(null, picked[1].nowPlaying)
    }
}
