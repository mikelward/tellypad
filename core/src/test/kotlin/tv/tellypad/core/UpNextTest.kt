package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Test

class UpNextTest {
    private fun episode(id: String, kind: FollowedUpdate.Kind) =
        FollowedUpdate(FollowedSeries("tv/$id", id), kind, EpisodeInfo(1, 2, "Two", "2026-12-25"))

    private fun saved(count: Int) = (1..count).map { LaterItem("title:movie/$it", "Saved $it") }

    @Test
    fun `what's new comes first, then what's saved, what's coming and recommendations`() {
        val soon = episode("soon", FollowedUpdate.Kind.UPCOMING)
        val out = episode("out", FollowedUpdate.Kind.NEW)
        val upload = FollowedYouTubeUpdate(FollowedYouTubeChannel("c", "Channel"), YouTubeChannelVideo("v", "Video", 0))
        val title = RecommendedTitle("movie/9", "Nine", packageName = "app", serviceName = "App")
        val later = saved(1)
        assertEquals(
            listOf(UpNext.Pick, UpNext.Episode(out), UpNext.Upload(upload), UpNext.Later(later[0]), UpNext.Episode(soon), UpNext.Recommendation(title)),
            UpNext.row(true, episodes = listOf(soon, out), uploads = listOf(upload), later = later, recommendations = listOf(title)),
        )
        assertEquals(emptyList<UpNext>(), UpNext.row())
    }

    @Test
    fun `only the ten latest saved are in it, with a way to the rest`() {
        assertEquals(saved(10).map(UpNext::Later), UpNext.row(later = saved(10)))
        assertEquals(saved(10).map(UpNext::Later) + UpNext.SeeAll, UpNext.row(later = saved(11)))
    }
}
