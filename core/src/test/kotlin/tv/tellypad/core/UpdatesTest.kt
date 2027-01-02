package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    @Test
    fun `finds the newest non-draft release and its debug APK URL`() {
        val json = """
            [
              {
                "tag_name": "v20",
                "draft": true,
                "html_url": "https://github.com/mikelward/tellypad/releases/tag/v20"
              },
              {
                "tag_name": "v18",
                "draft": false,
                "html_url": "https://github.com/mikelward/tellypad/releases/tag/v18",
                "assets": [
                  {
                    "name": "tellypad-debug.apk",
                    "browser_download_url": "https://github.com/mikelward/tellypad/releases/download/v18/tellypad-debug.apk"
                  }
                ]
              },
              {
                "tag_name": "notes-only",
                "draft": false
              }
            ]
        """.trimIndent()

        val result = Updates.latestUpdate(json, currentVersionCode = 15)
        assertEquals(
            UpdateCheck.Available(
                AvailableUpdate(
                    versionCode = 18,
                    tagName = "v18",
                    releaseUrl = "https://github.com/mikelward/tellypad/releases/tag/v18",
                    debugApkUrl = "https://github.com/mikelward/tellypad/releases/download/v18/tellypad-debug.apk",
                ),
            ),
            result,
        )
    }

    @Test
    fun `returns UpToDate when installed version is at or ahead of latest`() {
        val json = """[{"tag_name":"v15","draft":false}]"""
        assertEquals(UpdateCheck.UpToDate, Updates.latestUpdate(json, 15))
        assertEquals(UpdateCheck.UpToDate, Updates.latestUpdate(json, 16))
        assertEquals(UpdateCheck.UpToDate, Updates.latestUpdate("[]", 15))
    }

    @Test
    fun `ignores untrusted APK download URLs`() {
        val json = """
            [{
              "tag_name": "v19",
              "draft": false,
              "assets": [{
                "name": "tellypad-debug.apk",
                "browser_download_url": "https://evil.example/tellypad-debug.apk"
              }]
            }]
        """.trimIndent()

        val available = Updates.latestUpdate(json, 15) as UpdateCheck.Available
        assertNull(available.update.debugApkUrl)
        assertFalse(Updates.isTrustedDownloadUrl("https://evil.example/tellypad-debug.apk"))
        assertTrue(Updates.isTrustedDownloadUrl("https://objects.githubusercontent.com/some/file"))
    }

    @Test
    fun `returns Failed on malformed JSON or invalid current version`() {
        assertEquals(UpdateCheck.Failed, Updates.latestUpdate("not json", 15))
        assertEquals(UpdateCheck.Failed, Updates.latestUpdate("{}", 15))
        assertEquals(UpdateCheck.Failed, Updates.latestUpdate("[]", 0))
    }

    @Test
    fun `Play checks ignore releases without on-google-play marker`() {
        val json = """
            [
              {
                "tag_name": "v21",
                "draft": false,
                "assets": [{"name": "tellypad-debug.apk", "browser_download_url": "https://github.com/mikelward/tellypad/releases/download/v21/tellypad-debug.apk"}]
              },
              {
                "tag_name": "v19",
                "draft": false,
                "assets": [{"name": "on-google-play.txt"}]
              }
            ]
        """.trimIndent()

        val play = Updates.latestUpdate(json, currentVersionCode = 18, requirePlayPublished = true) as UpdateCheck.Available
        assertEquals(19, play.update.versionCode)
        assertEquals(UpdateCheck.UpToDate, Updates.latestUpdate(json, currentVersionCode = 19, requirePlayPublished = true))
    }

    @Test
    fun `formats build age up to days and omits unknown or future timestamps`() {
        val builtAt = 1_700_000_000_000L
        val minute = 60_000L
        val hour = 60 * minute
        val day = 24 * hour

        assertNull(Updates.formatBuildAge(0L, builtAt))
        assertNull(Updates.formatBuildAge(-1L, builtAt))
        assertNull(Updates.formatBuildAge(builtAt, builtAt - 1L))
        assertEquals("just now", Updates.formatBuildAge(builtAt, builtAt))
        assertEquals("just now", Updates.formatBuildAge(builtAt, builtAt + 59_999L))
        assertEquals("1 minute ago", Updates.formatBuildAge(builtAt, builtAt + minute))
        assertEquals("59 minutes ago", Updates.formatBuildAge(builtAt, builtAt + 59 * minute + 59_999L))
        assertEquals("1 hour ago", Updates.formatBuildAge(builtAt, builtAt + hour))
        assertEquals("2 hours ago", Updates.formatBuildAge(builtAt, builtAt + 2 * hour))
        assertEquals("23 hours ago", Updates.formatBuildAge(builtAt, builtAt + 23 * hour + 59 * minute))
        assertEquals("1 day ago", Updates.formatBuildAge(builtAt, builtAt + day))
        assertEquals("3 days ago", Updates.formatBuildAge(builtAt, builtAt + 3 * day))
        assertEquals("45 days ago", Updates.formatBuildAge(builtAt, builtAt + 45 * day))
    }
}
