package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchingTest {
    private val minute = 60_000L
    private val show = WatchItem("hulu", "The Bear", positionMillis = 21 * minute, durationMillis = 30 * minute, at = 10)
    private val film = WatchItem("netflix", "A Film", positionMillis = 50 * minute, durationMillis = 100 * minute, at = 20)
    private val both = setOf("hulu", "netflix")

    @Test
    fun `remembers the videos that were finished, each once`() {
        val youTube = "com.google.android.youtube.tv"
        val clip = WatchItem(youTube, "A Clip", 120_000, 120_000, at = 1, art = "file:///picture", channel = "Someone")
        val kept = WatchItem(youTube, "A Clip", at = 1)
        assertEquals(listOf(kept), Watching.recordFinished(emptyList(), clip))
        // Again, and then saying which it is.
        assertEquals(listOf(kept.copy(at = 2)), Watching.recordFinished(listOf(kept), clip.copy(at = 2)))
        val named = clip.copy(link = "https://www.youtube.com/watch?v=aaaaaaaaaaa")
        assertEquals(listOf(kept.copy(link = named.link)), Watching.recordFinished(listOf(kept), named))

        assertEquals(emptyList<WatchItem>(), Watching.recordFinished(emptyList(), clip.copy(positionMillis = 60_000)))
        assertEquals(emptyList<WatchItem>(), Watching.recordFinished(emptyList(), clip.copy(durationMillis = 0)))

        // Elsewhere, what's as long as a film is one, unless the app says.
        val film = WatchItem("com.example.films", "A Film", 60 * 60_000, 60 * 60_000, at = 1)
        val short = film.copy(positionMillis = 59 * 60_000, durationMillis = 59 * 60_000)
        val keptFilm = WatchItem("com.example.films", "A Film", at = 1, isMovie = true)
        assertEquals(listOf(keptFilm), Watching.recordFinished(emptyList(), film))
        assertEquals(emptyList<WatchItem>(), Watching.recordFinished(emptyList(), short))
        assertEquals(listOf(keptFilm), Watching.recordFinished(emptyList(), short, isMovie = true))
        assertEquals(emptyList<WatchItem>(), Watching.recordFinished(emptyList(), film, isMovie = false))

        val many = (1..Watching.MAX_FINISHED).map { kept.copy(title = "Video $it") }
        assertEquals(listOf(kept) + many.dropLast(1), Watching.recordFinished(many, clip))
    }

    @Test
    fun `the row is latest first, without apps that are gone`() {
        assertEquals(listOf(film, show), Watching.row(listOf(show, film), emptyList(), both, emptyMap()))
        assertEquals(listOf(show), Watching.row(listOf(show, film), emptyList(), setOf("hulu"), emptyMap()))
    }

    @Test
    fun `what was seen playing fills in only for apps that share nothing`() {
        val seenOnHulu = show.copy(title = "Something else", at = 30)
        assertEquals(listOf(film, show), Watching.row(listOf(show), listOf(film, seenOnHulu), both, emptyMap()))
    }

    private val youTube = "com.google.android.youtube.tv"
    private val video = WatchItem(youTube, "How bridges work", positionMillis = 5 * minute, durationMillis = 20 * minute, at = 10, link = "https://www.youtube.com/watch?v=aaaaaaaaaaa")
    private val otherAccounts = video.copy(title = "A long hike", at = 30, link = "https://www.youtube.com/watch?v=bbbbbbbbbbb")

    private fun youTubeRow(shared: List<WatchItem>, seen: List<WatchItem>, hidden: Map<String, Long> = emptyMap()) =
        Watching.row(shared, seen, setOf(youTube), hidden)

    @Test
    fun `videos YouTube leaves out, such as another account's, show beside those it shares`() {
        assertEquals(listOf(otherAccounts, video), youTubeRow(listOf(video), listOf(otherAccounts)))
    }

    @Test
    fun `a video YouTube shares and Tellypad saw shows once, as last watched`() {
        val shared = video.copy(art = "https://i.ytimg.com/vi/aaaaaaaaaaa/hq.jpg")
        val renamed = video.copy(title = "How Bridges Work (Full)", positionMillis = 9 * minute, at = 20, channel = "Builders")
        assertEquals(listOf(renamed.copy(art = shared.art)), youTubeRow(listOf(shared), listOf(renamed)))
        assertEquals(listOf(shared.copy(at = 40, channel = "Builders")), youTubeRow(listOf(shared.copy(at = 40)), listOf(renamed)))
        // Without an ID on both, the name says.
        val unlinked = video.copy(title = "How bridges work!", at = 20, link = null)
        assertEquals(listOf(unlinked.copy(link = video.link)), youTubeRow(listOf(video), listOf(unlinked)))
    }

    @Test
    fun `different videos with nearly the same name both show`() {
        val another = otherAccounts.copy(title = "How Bridges Work")
        assertEquals(listOf(another, video), youTubeRow(listOf(video), listOf(another)))
    }

    @Test
    fun `a removed video stays away under its other name until it's watched again`() {
        val renamed = video.copy(title = "How Bridges Work (Full)", at = 20)
        val hidden = renamed.hideKeys.associateWith { 20L }
        assertEquals(emptyList<WatchItem>(), youTubeRow(listOf(video), listOf(renamed), hidden))
        assertEquals(emptyList<WatchItem>(), youTubeRow(listOf(video), emptyList(), hidden))
        val again = video.copy(at = 21)
        assertEquals(listOf(again), youTubeRow(listOf(again), listOf(renamed), hidden))
    }

    @Test
    fun `a video removed by one name alone stays away when a copy under another name is newer`() {
        val renamed = video.copy(title = "How Bridges Work (Full)", at = 20)
        val hidden = mapOf(video.key to 25L)
        assertEquals(emptyList<WatchItem>(), youTubeRow(listOf(video), listOf(renamed), hidden))
        val again = renamed.copy(at = 26)
        assertEquals(listOf(again), youTubeRow(listOf(video), listOf(again), hidden))
    }

    @Test
    fun `a removed item stays away until it's watched again`() {
        val hidden = mapOf(show.key to 10L)
        assertEquals(emptyList<WatchItem>(), Watching.row(listOf(show), emptyList(), both, hidden))
        val again = show.copy(at = 11)
        assertEquals(listOf(again), Watching.row(listOf(again), emptyList(), both, hidden))
    }

    @Test
    fun `time left is rounded up, and left out when it isn't known`() {
        assertEquals(9, show.minutesLeft)
        assertEquals(10, show.copy(positionMillis = 20 * minute + 1).minutesLeft)
        assertEquals(0.7f, show.progress!!, 0.001f)
        assertNull(show.copy(durationMillis = 0).minutesLeft)
        assertNull(show.copy(isNew = true).minutesLeft)
    }

    @Test
    fun `playing something updates it, and finishing it drops it`() {
        val later = show.copy(positionMillis = 25 * minute, at = 30)
        assertEquals(listOf(later, film), Watching.record(listOf(film, show), later))
        assertEquals(listOf(film), Watching.record(listOf(film, show), show.copy(positionMillis = 29 * minute)))
    }

    @Test
    fun `songs, untitled video and the first minute aren't kept`() {
        val song = WatchItem("music", "A Song", 2 * minute, 4 * minute)
        assertEquals(listOf(film), Watching.record(listOf(film), song))
        assertEquals(listOf(film), Watching.record(listOf(film), show.copy(title = " ")))
        assertEquals(listOf(film), Watching.record(listOf(film), show.copy(positionMillis = 1000)))
    }

    private val row = SharedRow("hulu", " The Kitchen ", 1, 0, 5, 10, 99, "", "https://example.com/t.png", "link")

    @Test
    fun `reads what an app shares`() {
        assertEquals(WatchItem("hulu", "The Kitchen", 5, 10, 99, art = "https://example.com/t.png", link = "link"), Watching.read(row))
        assertEquals("p", Watching.read(row.copy(poster = "p"))?.art)
        assertEquals(WatchItem("hulu", "The Kitchen"), Watching.read(SharedRow("hulu", "The Kitchen")))
    }

    @Test
    fun `leaves out what's hidden or has no name, and marks watchlist rows separately`() {
        assertEquals(null, Watching.read(row.copy(browsable = 0)))
        assertEquals(null, Watching.read(row.copy(title = " ")))
        assertEquals(null, Watching.read(row.copy(packageName = null)))

        val watchlist = Watching.read(row.copy(type = 3, programType = SharedCatalog.TYPE_MOVIE))!!
        assertEquals(true, watchlist.isWatchlist)
        assertEquals(false, watchlist.isNew)
        assertEquals(0L, watchlist.positionMillis)
        assertEquals(null, watchlist.progress)
        assertEquals(true, watchlist.isMovie)
    }

    @Test
    fun `watchlist items stay out of Continue watching, keep seen fallback working, and filter by installed and hidden`() {
        val wlNew = WatchItem("hulu", "Saved Movie", at = 200, isMovie = true, isWatchlist = true)
        val wlOld = WatchItem("hulu", "Older Saved", at = 100, isMovie = false, isWatchlist = true)
        val wlUninstalled = WatchItem("gone", "Gone Show", at = 300, isWatchlist = true)
        val seenHulu = WatchItem("hulu", "Playing Show", positionMillis = 120_000, durationMillis = 1_200_000, at = 150)

        // Watchlist rows do not appear in Continue watching and do not suppress Now playing (`seen`) fallback for that app.
        assertEquals(
            listOf(seenHulu),
            Watching.row(listOf(wlNew, wlOld, wlUninstalled), listOf(seenHulu), setOf("hulu"), emptyMap()),
        )

        // Watching.watchlist returns installed watchlist items latest-first and respects hidden timestamps.
        assertEquals(
            listOf(wlNew, wlOld),
            Watching.watchlist(listOf(wlOld, wlNew, wlUninstalled, seenHulu), setOf("hulu"), emptyMap()),
        )
        assertEquals(
            listOf(wlNew),
            Watching.watchlist(listOf(wlOld, wlNew), setOf("hulu"), mapOf(wlOld.key to 100L)),
        )
    }

    @Test
    fun `next and new episodes are new`() {
        assertEquals(listOf(false, true, true), listOf(0L, 1L, 2L).map { Watching.read(row.copy(type = it))?.isNew })
    }

    @Test
    fun `something counts as started after a minute, or half of something shorter than two`() {
        fun started(position: Long, duration: Long) = Watching.isStarted(WatchItem("app", "A Film", position, duration))
        assertEquals(listOf(false, true), listOf(started(59_000, 6_000_000), started(60_000, 6_000_000)))
        assertEquals(listOf(false, true), listOf(started(14_000, 30_000), started(15_000, 30_000)))
        // Its app doesn't say how long it is.
        assertEquals(listOf(false, true), listOf(started(59_000, 0), started(60_000, 0)))
    }

    @Test
    fun `shared YouTube rows upgrade http art and fall back to a thumbnail from their watch link`() {
        val httpArt = Watching.read(
            SharedRow(
                packageName = youTube,
                title = "HTTP Thumb",
                poster = "http://i.ytimg.com/vi/aaaaaaaaaaa/hqdefault.jpg",
            ),
        )
        assertEquals("https://i.ytimg.com/vi/aaaaaaaaaaa/hqdefault.jpg", httpArt?.art)

        val linkOnly = Watching.read(
            SharedRow(
                packageName = youTube,
                title = "Link Only",
                link = "https://www.youtube.com/watch?v=bbbbbbbbbbb",
            ),
        )
        assertEquals("https://i.ytimg.com/vi/bbbbbbbbbbb/mqdefault.jpg", linkOnly?.art)
    }

    @Test
    fun `finished key helpers match finished uploads, recommendations, and Watch later items without colliding videos with app-less films`() {
        val channel = FollowedYouTubeChannel("UC1234567890123456789012", "Tech Talk")
        val finished = listOf(
            WatchItem(youTube, "Finished Upload", link = "https://www.youtube.com/watch?v=aaaaaaaaaaa"),
            WatchItem(youTube, "Title Only Video"),
            WatchItem("com.netflix.ninja", "The Great Movie", isMovie = true),
        )

        val matchedById = FollowedYouTubeUpdate(channel, YouTubeChannelVideo("aaaaaaaaaaa", "Different Title", 1_000L))
        val matchedByTitle = FollowedYouTubeUpdate(channel, YouTubeChannelVideo("bbbbbbbbbbb", "Title Only Video", 1_000L))
        val unmatchedUpload = FollowedYouTubeUpdate(channel, YouTubeChannelVideo("ccccccccccc", "Unwatched", 1_000L))
        assertEquals(
            setOf("aaaaaaaaaaa", "bbbbbbbbbbb"),
            Watching.finishedUploadIds(listOf(matchedById, matchedByTitle, unmatchedUpload), finished),
        )
        assertEquals(emptySet<String>(), Watching.finishedUploadIds(listOf(matchedById), emptyList()))

        val matchedMovieRec = RecommendedTitle(
            key = "rec/shared/movie/com.netflix.ninja/1",
            title = "The Great Movie",
            packageName = "com.netflix.ninja",
            serviceName = "Netflix",
        )
        val matchedYtRec = RecommendedTitle(
            key = "rec/yt/1",
            title = "Any",
            packageName = youTube,
            serviceName = "YouTube",
            directLink = "https://www.youtube.com/watch?v=aaaaaaaaaaa",
        )
        val showRecSharingFilmTitle = RecommendedTitle(
            key = "rec/tmdb/tv/99",
            title = "The Great Movie",
            packageName = "com.netflix.ninja",
            serviceName = "Netflix",
            tmdbId = "tv/99",
        )
        val unmatchedRec = RecommendedTitle(
            key = "rec/shared/movie/com.netflix.ninja/2",
            title = "Another Movie",
            packageName = "com.netflix.ninja",
            serviceName = "Netflix",
        )
        assertEquals(
            setOf("rec/shared/movie/com.netflix.ninja/1", "rec/yt/1"),
            Watching.finishedRecommendationKeys(
                listOf(matchedMovieRec, matchedYtRec, showRecSharingFilmTitle, unmatchedRec),
                finished,
            ),
        )
        assertEquals(emptySet<String>(), Watching.finishedRecommendationKeys(listOf(matchedMovieRec), emptyList()))

        val laterYt = LaterItem("yt:aaaaaaaaaaa", "Saved YT", savedAt = 1_000L, youTubeId = "aaaaaaaaaaa")
        val laterMovie = LaterItem("m:1", "The Great Movie", savedAt = 1_000L, packageName = "com.netflix.ninja")
        val laterWatching = LaterItem("w:1", "The Great Movie", savedAt = 1_000L, watching = WatchItem("com.netflix.ninja", "The Great Movie"))
        val laterUnmatched = LaterItem("m:2", "Unwatched Movie", savedAt = 1_000L, packageName = "com.netflix.ninja")
        val laterAppLessFilm = LaterItem("t:1", "The Great Movie", savedAt = 1_000L, tmdbId = "movie/10")
        // App-less saved film sharing a title with a finished YouTube video must NOT match.
        val laterAppLessCollidingWithVideo = LaterItem("t:2", "Title Only Video", savedAt = 1_000L)
        // Known TV shows sharing a title with a finished film must NOT match (with or without a package).
        val laterAppLessShow = LaterItem("s:1", "The Great Movie", savedAt = 1_000L, tmdbId = "tv/10")
        val laterPackageShow = LaterItem("s:2", "The Great Movie", savedAt = 1_000L, packageName = "com.netflix.ninja", tmdbId = "tv/11")
        assertEquals(
            setOf("yt:aaaaaaaaaaa", "m:1", "w:1", "t:1"),
            Watching.finishedLaterKeys(
                listOf(
                    laterYt,
                    laterMovie,
                    laterWatching,
                    laterUnmatched,
                    laterAppLessFilm,
                    laterAppLessCollidingWithVideo,
                    laterAppLessShow,
                    laterPackageShow,
                ),
                finished,
            ),
        )
        assertEquals(emptySet<String>(), Watching.finishedLaterKeys(listOf(laterYt), emptyList()))
    }

    @Test
    fun `non-YouTube clips with the same title and different links remain distinct when matching finished items`() {
        val twitch = "tv.twitch.android.app"
        val finished = listOf(
            WatchItem(twitch, "Highlights", link = "https://www.twitch.tv/videos/111"),
        )
        val sameClipRec = RecommendedTitle(
            key = "rec/shared/video/tv.twitch.android.app/111",
            title = "Highlights",
            packageName = twitch,
            serviceName = "Twitch",
            directLink = "https://www.twitch.tv/videos/111",
        )
        val otherClipRec = RecommendedTitle(
            key = "rec/shared/video/tv.twitch.android.app/222",
            title = "Highlights",
            packageName = twitch,
            serviceName = "Twitch",
            directLink = "https://www.twitch.tv/videos/222",
        )
        assertEquals(
            setOf("rec/shared/video/tv.twitch.android.app/111"),
            Watching.finishedRecommendationKeys(listOf(sameClipRec, otherClipRec), finished),
        )

        val sameClipLater = LaterItem("c:1", "Highlights", savedAt = 1_000L, packageName = twitch, link = "https://www.twitch.tv/videos/111")
        val otherClipLater = LaterItem("c:2", "Highlights", savedAt = 1_000L, packageName = twitch, link = "https://www.twitch.tv/videos/222")
        val linklessClipLater = LaterItem("c:3", "Highlights", savedAt = 1_000L, packageName = twitch)
        assertEquals(
            setOf("c:1", "c:3"),
            Watching.finishedLaterKeys(listOf(sameClipLater, otherClipLater, linklessClipLater), finished),
        )
    }
}
