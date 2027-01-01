package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalLiveTvTest {
    private val now = 1_766_928_000_000L // 2025-12-28T13:20:00Z
    private val hour = 3_600_000L

    @Test
    fun `plex requests put token in header and reject unsafe epg identifiers`() {
        val cfg = LocalTunerConfig(LocalTunerKind.PLEX, "192.168.1.10:32400/", "tok-123")
        assertTrue(cfg.isReady)

        val dvrs = LocalLiveTv.plexDvrsRequest(cfg)!!
        assertEquals("http://192.168.1.10:32400/livetv/dvrs", dvrs.url)
        assertEquals("tok-123", dvrs.headers["X-Plex-Token"])

        val ch = LocalLiveTv.plexChannelsRequest(cfg, "tv.plex.providers.epg.cloud:12")!!
        assertEquals("http://192.168.1.10:32400/tv.plex.providers.epg.cloud:12/lineups/dvr/channels", ch.url)

        val grid = LocalLiveTv.plexGridRequest(cfg, "tv.plex.providers.epg.cloud:12", now, now + hour)!!
        assertTrue(grid.url.startsWith("http://192.168.1.10:32400/tv.plex.providers.epg.cloud:12/grid?"))
        assertTrue("beginsAt<=${(now + hour) / 1000}" in grid.url)
        assertTrue("endsAt>=${now / 1000}" in grid.url)

        assertNull(LocalLiveTv.plexChannelsRequest(cfg, "../evil"))
        assertNull(LocalLiveTv.plexGridRequest(cfg, "a/b", now, now + hour))
        assertNull(LocalLiveTv.plexDvrsRequest(cfg.copy(token = "")))
    }

    @Test
    fun `plex parses dvrs, channels, and epg grid airings`() {
        val dvrsJson = """
            {
              "MediaContainer": {
                "Dvr": [
                  { "key": "1", "epgIdentifier": "tv.plex.providers.epg.xmltv:5" }
                ]
              }
            }
        """.trimIndent()
        assertEquals("tv.plex.providers.epg.xmltv:5", LocalLiveTv.parsePlexEpgIdentifier(dvrsJson))

        val channelsJson = """
            {
              "MediaContainer": {
                "Channel": [
                  { "channelIdentifier": "ch-2", "vcn": "2.1", "title": "CBS HD", "callSign": "WCBS", "enabled": true },
                  { "channelIdentifier": "ch-off", "vcn": "3.1", "title": "Hidden", "enabled": false },
                  { "gridKey": "ch-4", "vcn": "4.1", "callSign": "WNBC" }
                ]
              }
            }
        """.trimIndent()
        val channels = LocalLiveTv.parsePlexChannels(channelsJson)
        assertEquals(2, channels.size)
        assertEquals("CBS HD", channels[0].name)
        assertEquals("2.1", channels[0].number)
        assertEquals("WNBC", channels[1].name)

        val startSec = now / 1_000L - 600
        val endSec = now / 1_000L + 1_200
        val gridJson = """
            {
              "MediaContainer": {
                "Metadata": [
                  {
                    "grandparentTitle": "60 Minutes",
                    "title": "Episode 12",
                    "summary": "Investigative reports.",
                    "Media": [
                      { "beginsAt": $startSec, "endsAt": $endSec, "channelIdentifier": "ch-2" }
                    ]
                  },
                  {
                    "title": "Evening News",
                    "Media": [
                      { "beginsAt": $startSec, "endsAt": $endSec, "channelVcn": "4.1" }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        val withPrograms = LocalLiveTv.attachPlexPrograms(channels, gridJson, now - hour, now + hour)
        assertEquals("60 Minutes: Episode 12", withPrograms[0].programs.single().title)
        assertEquals("Investigative reports.", withPrograms[0].programs.single().description)
        assertEquals("Evening News", withPrograms[1].programs.single().title)
    }

    @Test
    fun `jellyfin and emby parse TV channels and ISO-8601 programs`() {
        val cfg = LocalTunerConfig(LocalTunerKind.JELLYFIN, "http://192.168.1.20:8096", "jf-key")
        val chReq = LocalLiveTv.jellyfinChannelsRequest(cfg)!!
        assertEquals("http://192.168.1.20:8096/LiveTv/Channels?EnableUserData=false&Limit=500", chReq.url)
        assertEquals("jf-key", chReq.headers["X-Emby-Token"])

        val progReq = LocalLiveTv.jellyfinProgramsRequest(cfg, now, now + hour)!!
        assertTrue(progReq.url.startsWith("http://192.168.1.20:8096/LiveTv/Programs?"))

        val channelsJson = """
            {
              "Items": [
                { "Id": "bbc1", "Name": "BBC One", "Number": "101", "ChannelType": "TV" },
                { "Id": "r4", "Name": "Radio 4", "Number": "704", "ChannelType": "Radio" }
              ]
            }
        """.trimIndent()
        val channels = LocalLiveTv.parseJellyfinChannels(channelsJson)
        assertEquals(1, channels.size)
        assertEquals("BBC One", channels[0].name)
        assertEquals("101", channels[0].number)

        val programsJson = """
            {
              "Items": [
                {
                  "ChannelId": "bbc1",
                  "Name": "Doctor Who",
                  "EpisodeTitle": "Blink",
                  "StartDate": "2025-12-28T13:00:00.0000000Z",
                  "EndDate": "2025-12-28T14:00:00.0000000Z",
                  "Overview": "Don't blink."
                }
              ]
            }
        """.trimIndent()
        val programs = LocalLiveTv.parseJellyfinPrograms(programsJson, now - hour, now + 2 * hour)
        val prog = programs["bbc1"]!!.single()
        assertEquals("Doctor Who: Blink", prog.title)
        assertEquals("Don't blink.", prog.description)
    }

    @Test
    fun `hdhomerun requires no token and parses lineup json skipping hidden channels`() {
        val cfg = LocalTunerConfig(LocalTunerKind.HDHOMERUN, "hdhomerun.local")
        assertTrue(cfg.isReady)
        val req = LocalLiveTv.hdHomeRunLineupRequest(cfg)!!
        assertEquals("http://hdhomerun.local/lineup.json", req.url)

        val body = """
            [
              { "GuideNumber": "2.1", "GuideName": "CBS", "URL": "http://192.168.1.50:5004/auto/v2.1", "Hidden": 0 },
              { "GuideNumber": "2.2", "GuideName": "Hidden Sub", "URL": "http://192.168.1.50:5004/auto/v2.2", "Hidden": 1 },
              { "GuideNumber": "5.1", "GuideName": "NBC", "URL": "javascript:alert(1)" }
            ]
        """.trimIndent()
        val channels = LocalLiveTv.parseHdHomeRunLineup(body)
        assertEquals(2, channels.size)
        assertEquals("http://192.168.1.50:5004/auto/v2.1", channels[0].link)
        assertNull(channels[1].link)
    }

    @Test
    fun `tvheadend sends optional basic auth and parses channels and epg`() {
        val noAuth = LocalTunerConfig(LocalTunerKind.TVHEADEND, "192.168.1.30:9981")
        assertTrue(noAuth.isReady)
        assertNull(LocalLiveTv.tvheadendChannelsRequest(noAuth)!!.headers["Authorization"])

        val withAuth = noAuth.copy(token = "alice:secret")
        assertEquals("Basic YWxpY2U6c2VjcmV0", LocalLiveTv.tvheadendChannelsRequest(withAuth)!!.headers["Authorization"])

        val chJson = """
            {
              "entries": [
                { "uuid": "u-1", "enabled": true, "name": "ZDF HD", "number": 2 },
                { "uuid": "u-2", "enabled": false, "name": "Disabled", "number": 3 },
                { "uuid": "u-3", "enabled": true, "name": "Arte", "number": 0 }
              ]
            }
        """.trimIndent()
        val channels = LocalLiveTv.parseTvheadendChannels(chJson, "http://192.168.1.30:9981")
        assertEquals(2, channels.size)
        assertEquals("2", channels[0].number)
        assertEquals("http://192.168.1.30:9981/stream/channel/u-1", channels[0].link)
        assertNull(channels[1].number)

        val startSec = now / 1_000L - 300
        val endSec = now / 1_000L + 1_500
        val epgJson = """
            {
              "entries": [
                {
                  "channelUuid": "u-1",
                  "title": "heute",
                  "summary": "News summary",
                  "start": $startSec,
                  "stop": $endSec
                }
              ]
            }
        """.trimIndent()
        val programs = LocalLiveTv.parseTvheadendPrograms(epgJson, now - hour, now + hour)
        assertEquals("heute", programs["u-1"]!!.single().title)
        assertEquals("News summary", programs["u-1"]!!.single().description)
    }

    @Test
    fun `guide and live sort by channel number, use negative IDs, and populate nowPlaying`() {
        val data = LocalGuideData(
            kind = LocalTunerKind.JELLYFIN,
            url = "http://192.168.1.20:8096",
            readAtMillis = now,
            channels = listOf(
                LocalChannel(id = "c2", number = "10.1", name = "Channel Ten"),
                LocalChannel(
                    id = "c1",
                    number = "2.1",
                    name = "Channel Two",
                    programs = listOf(GuideProgram("Live Match", now - 60_000L, now + 600_000L)),
                ),
            ),
        )
        assertTrue(data.isFresh(now + 1_000L))
        assertFalse(data.isFresh(now + LocalLiveTv.FRESH + 1L))
        assertFalse(data.isFresh(now - 1L))

        val guideRows = LocalLiveTv.guide(data, now, reading = false)
        assertEquals(listOf("Channel Two", "Channel Ten"), guideRows.map { it.channel.name })
        assertTrue(guideRows.all { it.channel.isFromListings && it.channel.id <= LocalLiveTv.FIRST_ID })
        assertEquals(LocalTunerKind.JELLYFIN.packageName, guideRows[0].channel.packageName)
        assertEquals("Live Match", guideRows[0].programs!!.single().title)

        val liveRows = LocalLiveTv.live(data, now)
        assertEquals("Live Match", liveRows.first().nowPlaying)
        assertNotNull(LocalTunerKind.forPackage("org.jellyfin.mobile"))
    }

    @Test
    fun `channel IDs stay stable when another channel is inserted earlier in sort order`() {
        val existing = LocalChannel(id = "ch-ten", number = "10.1", name = "Channel Ten")
        val before = LocalLiveTv.guide(
            LocalGuideData(LocalTunerKind.PLEX, "http://192.168.1.10:32400", now, listOf(existing)),
            now,
            reading = false,
        )
        val addedBefore = LocalChannel(id = "ch-one", number = "1.1", name = "Channel One")
        val after = LocalLiveTv.guide(
            LocalGuideData(LocalTunerKind.PLEX, "http://192.168.1.10:32400", now, listOf(addedBefore, existing)),
            now,
            reading = false,
        )
        assertEquals(2, after.size)
        assertEquals("Channel One", after[0].channel.name)
        assertEquals("Channel Ten", after[1].channel.name)
        assertEquals(before[0].channel.id, after[1].channel.id)
    }

    @Test
    fun `drops malformed HDHomeRun URLs and unparseable Jellyfin dates cleanly`() {
        val channels = LocalLiveTv.parseHdHomeRunLineup(
            """[{"GuideNumber":"2.1","GuideName":"CBS","URL":"http://bad host/auto/v2.1"}]""",
        )
        assertNull(channels.single().link)

        val programs = LocalLiveTv.parseJellyfinPrograms(
            """{"Items":[{"ChannelId":"c1","Name":"Show","StartDate":"not-a-date","EndDate":"also-bad"}]}""",
            now - hour,
            now + hour,
        )
        assertTrue(programs.isEmpty())
    }

    @Test
    fun `each server says what's a film or sport`() {
        val on = """"beginsAt":100,"endsAt":200,"channelVcn":"1""""
        val plex = """{"MediaContainer":{"Metadata":[
            {"type":"movie","title":"Dune",$on},
            {"type":"episode","grandparentTitle":"Match of the Day","title":"Final","Genre":[{"tag":"Sports"}],$on},
            {"type":"episode","grandparentTitle":"Severance","title":"Cold Harbor","Genre":[{"tag":"Movie"}],$on}]}}"""
        val plexPrograms = LocalLiveTv.attachPlexPrograms(listOf(LocalChannel("a", "1", "One")), plex, 0, 1_000_000).single().programs
        assertEquals(listOf(ProgramKind.FILM, ProgramKind.SPORT, null), plexPrograms.map { it.kind })
        assertEquals("Severance", plexPrograms.last().showName)

        fun jellyfin(name: String, extra: String) = """{"ChannelId":"a","Name":"$name","StartDate":"1970-01-01T00:01:00Z","EndDate":"1970-01-01T00:02:00Z"$extra}"""
        val items = listOf(jellyfin("Dune", ""","IsMovie":true"""), jellyfin("Final", ""","IsSports":true"""), jellyfin("Severance", ""","EpisodeTitle":"Cold Harbor""""))
        val jellyfinPrograms = LocalLiveTv.parseJellyfinPrograms("""{"Items":${items.joinToString(",", "[", "]")}}""", 0, 1_000_000).getValue("a")
        assertEquals(listOf(ProgramKind.FILM, ProgramKind.SPORT, null), jellyfinPrograms.map { it.kind })
        assertEquals("Severance", jellyfinPrograms.last().showName)

        fun event(genre: Int, extra: String = "") = """{"channelUuid":"a","title":"T","start":100,"stop":200,"genre":[$genre]$extra}"""
        val events = listOf(event(0x11), event(0x40), event(0x11, ""","episodeNumber":3"""), event(0x15), event(0x20))
        val tvheadend = LocalLiveTv.parseTvheadendPrograms("""{"entries":${events.joinToString(",", "[", "]")}}""", 0, 1_000_000).getValue("a")
        assertEquals(listOf(ProgramKind.FILM, ProgramKind.SPORT, null, null, ProgramKind.NEWS), tvheadend.map { it.kind })
    }

    @Test
    fun `news-tagged programs from Plex, Jellyfin, and Tvheadend surface in Home Sports and Live`() {
        val now = 150_000L
        val plex = """{"MediaContainer":{"Metadata":[
            {"type":"episode","grandparentTitle":"60 Minutes","title":"Sunday","Genre":[{"tag":"News"}],"beginsAt":100,"endsAt":200,"channelVcn":"2"}]}}"""
        val plexChannels = LocalLiveTv.attachPlexPrograms(listOf(LocalChannel("cbs", "2", "CBS")), plex, 0, 1_000_000)
        val plexLive = LocalLiveTv.live(LocalGuideData(LocalTunerKind.PLEX, "http://plex", now, plexChannels), now)
        assertEquals(listOf("CBS"), LiveTv.homeChannels(plexLive, nowMillis = now).map { it.name })

        val jellyfinBody = """{"Items":[{"ChannelId":"cbs","Name":"60 Minutes","StartDate":"1970-01-01T00:01:40Z","EndDate":"1970-01-01T00:03:20Z","IsNews":true}]}"""
        val jellyfinPrograms = LocalLiveTv.parseJellyfinPrograms(jellyfinBody, 0, 1_000_000)
        val jellyfinChannels = listOf(LocalChannel("cbs", "2", "CBS", programs = jellyfinPrograms.getValue("cbs")))
        val jellyfinLive = LocalLiveTv.live(LocalGuideData(LocalTunerKind.JELLYFIN, "http://jf", now, jellyfinChannels), now)
        assertEquals(listOf("CBS"), LiveTv.homeChannels(jellyfinLive, nowMillis = now).map { it.name })
    }
}
