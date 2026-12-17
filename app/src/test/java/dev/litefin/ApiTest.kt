package dev.litefin

import dev.litefin.data.api.*
import dev.litefin.data.prefs.Session
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class ApiTest {
    @Test fun portTypoDoesNotChangeHostnamesOrBasePaths() {
        assertEquals("http://192.168.1.7:8096/jf", normalize("http://192.168.1.7.8096/jf/"))
        assertEquals("https://media.example.org:8920", normalize("https://media.example.org:8920"))
        assertEquals("http://[::1]:8096", normalize("http://[::1]:8096"))
        assertThrows(IllegalArgumentException::class.java) { normalize("http://192.168.300.1.8096") }
        assertThrows(IllegalArgumentException::class.java) { normalize("http://192.168.1.7.123456") }
    }

    @Test fun correctedLanWinsAndFallbackOnlyReturnsToSameServer() = runBlocking {
        MockWebServer().use { lan ->
            MockWebServer().use { vpn ->
                val primary = normalize("http://127.0.0.1.${lan.port}")
                val secondary = normalize(vpn.url("/").toString())
                val session = Session(primary, secondary, "u", "secret")
                fun ok(id: String) = MockResponse().setBody("""{"Id":"$id"}""")
                lan.enqueue(ok("same"))
                assertEquals(primary, connect(primary, secondary, "d", session).base)
                assertEquals(0, vpn.requestCount)
                lan.enqueue(MockResponse().setResponseCode(503))
                vpn.enqueue(ok("same"))
                val api = connect(primary, secondary, "d", session)
                assertEquals(secondary, api.base)
                lan.enqueue(ok("other"))
                vpn.enqueue(MockResponse().setResponseCode(503))
                assertFalse(api.reconnect())
                assertEquals(secondary, api.base)
                lan.enqueue(ok("same"))
                assertTrue(api.reconnect())
                assertEquals(primary, api.base)
                lan.enqueue(MockResponse().setResponseCode(503))
                vpn.enqueue(ok("same"))
                assertTrue(api.reconnect())
                assertEquals(secondary, api.route.value)
            }
        }
    }

    @Test fun nextUpRejectsEarlierSeasonsAndEpisodesEvenWithResumeHidden() = runBlocking {
        MockWebServer().use { server ->
            val base = normalize(server.url("/").toString())
            val api = Jellyfin(base, "d", Session(base, "", "u", "token"))
            fun ep(series: String, season: Int, episode: Int, date: String = "null") =
                """{"Id":"$series$season$episode","Type":"Episode","SeriesId":"$series","ParentIndexNumber":$season,
                    "IndexNumber":$episode,"UserData":{"LastPlayedDate":$date,"PlaybackPositionTicks":123000000}}"""
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val rows = when (request.requestUrl!!.encodedPath) {
                        "/Users/u/Items/Resume" -> listOf(ep("a", 1, 2), ep("b", 1, 2))
                        "/Users/u/Items" -> listOf(ep("b", 2, 1, "\"2026-12-15T01:00:00Z\""), ep("a", 2, 4))
                        "/Shows/NextUp" -> listOf(ep("a", 1, 1), ep("b", 1, 3))
                        "/Shows/a/Episodes" -> listOf(ep("a", 1, 2), ep("a", 1, 3))
                        "/Shows/b/Episodes" -> listOf(ep("b", 2, 1), ep("b", 2, 2))
                        else -> emptyList()
                    }
                    return MockResponse().setBody("""{"Items":[${rows.joinToString()}]}""")
                }
            }
            val home = api.home(showResume = false)
            assertTrue(home.resume.isEmpty())
            assertEquals(listOf("b22", "a13"), home.next.map { it.Id })
        }
    }

    @Test fun creditsAndDetailsUseOneRequest() = runBlocking {
        MockWebServer().use { server ->
            val base = normalize(server.url("/").toString())
            val api = Jellyfin(base, "d", Session(base, "", "u", "token"))
            server.enqueue(MockResponse().setBody("""{"Id":"s","Name":"Title","People":[
                {"Name":"A","Type":"Director"},{"Name":"B","Type":"GuestStar","Role":"R"},
                {"Name":"B","Type":"GuestStar","Role":"R"}],"CommunityRating":8.2,"Studios":[{"Name":"Studio"}]}"""))
            val title = api.title("s")
            assertEquals("Title", title.item.Name)
            assertEquals(listOf("R","Director"), title.info.credits.map { it.description })
            assertEquals("Studio", title.info.Studios?.single()?.Name)
            assertEquals(1, server.requestCount)
            server.enqueue(MockResponse().setBody("""{"Id":"m","People":null}"""))
            assertTrue(api.title("m").info.credits.isEmpty())
            server.enqueue(MockResponse().setBody("""{"Items":[{"Id":"s"}]}"""))
            assertEquals("s", api.filmography("p").single().Id)
            server.takeRequest()
            server.takeRequest()
            assertEquals("p", server.takeRequest().requestUrl!!.queryParameter("PersonIds"))
        }
    }

    @Test fun recentAndResumableStaySeparateFromNextEpisode() = runBlocking {
        MockWebServer().use { server ->
            val base = normalize(server.url("/").toString())
            val api = Jellyfin(base, "d", Session(base, "", "u", "token"))
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val rows = when (request.requestUrl!!.encodedPath) {
                        "/Users/u/Items/Resume" -> """{"Id":"4","Type":"Episode","SeriesId":"s"}"""
                        "/Users/u/Items" -> """{"Id":"3","UserData":{"Played":true}}"""
                        "/Shows/s/Episodes" -> """{"Id":"4"},{"Id":"5"}"""
                        else -> ""
                    }
                    return MockResponse().setBody("""{"Items":[$rows]}""")
                }
            }
            val home = api.home()
            assertEquals(listOf("4"), home.resume.map { it.Id })
            assertEquals(listOf("5"), home.next.map { it.Id })
        }
    }

    @Test fun fallbackAndAuth() = runBlocking {
        MockWebServer().use { primary ->
            MockWebServer().use { other ->
                primary.enqueue(MockResponse().setResponseCode(503))
                other.enqueue(MockResponse().setBody("""{"Id":"abc"}"""))
                other.enqueue(MockResponse().setBody("""{"AccessToken":"key","User":{"Id":"u"}}"""))
                val p = normalize(primary.url("/").toString())
                val s = normalize(other.url("/jf/").toString())
                val api = connect(p, s, "device")
                assertEquals(Session(p, s, "u", "key"), api.login(p,s,"me","pass"))
                assertEquals("/System/Info/Public", primary.takeRequest().path)
                assertEquals("/jf/System/Info/Public", other.takeRequest().path)
                val request = other.takeRequest()
                assertEquals("POST", request.method)
                assertEquals("/jf/Users/AuthenticateByName", request.path)
                assertEquals("""MediaBrowser Client="LiteFin", Device="Android", DeviceId="device", Version="${BuildConfig.VERSION_NAME}"""",
                    request.getHeader("Authorization"))
                assertEquals("""{"Username":"me","Pw":"pass"}""", request.body.readUtf8())
            }
        }
    }

    @Test fun qualityAndSubtitles() = runBlocking {
        MockWebServer().use { server ->
            val base = normalize(server.url("/").toString())
            val api = Jellyfin(base,"d",Session(base,"","u","token"))
            val item = Item(Id = "movie", MediaSources = listOf(Source("src")))
            val url = java.net.URI(api.hls(item, Quality.HD, "play", 3))
            assertEquals("/Videos/movie/master.m3u8", url.path)
            assertTrue(url.query.contains("MaxHeight=720"))
            assertTrue(url.query.contains("VideoBitRate=4000000"))
            assertTrue(url.query.contains("AudioStreamIndex=3"))
            assertTrue(url.query.contains("MediaSourceId=src"))
            server.enqueue(MockResponse().setBody("WEBVTT"))
            assertEquals("WEBVTT",api.subtitles(item, 4).decodeToString())
            assertEquals("/Videos/movie/src/Subtitles/4/Stream.vtt", server.takeRequest().path)
        }
    }

    @Test fun progressAndSearch() = runBlocking {
        MockWebServer().use { server ->
            val base = normalize(server.url("/").toString())
            val api = Jellyfin(base,"d",Session(base,"","u","token"))
            server.enqueue(MockResponse().setBody("""{"Items":[{"Id":"ep","Type":"Episode",
                "ParentIndexNumber":3,"IndexNumber":1,"UserData":{"PlaybackPositionTicks":12340000}}]}"""))
            val item = api.search("a & b").single()
            assertEquals("S03E01", item.code)
            assertEquals(1234L, item.position)
            val req = server.takeRequest()
            assertEquals("a & b",req.requestUrl!!.queryParameter("SearchTerm"))
            assertTrue(req.getHeader("Authorization")!!.endsWith("Token=\"token\""))
            assertEquals("$base/Videos/ep/stream?static=true&MediaSourceId=ep&api_key=token",api.stream(item.Id))
            val paths = listOf("", "/Progress", "/Stopped")
            paths.forEach {
                server.enqueue(MockResponse().setResponseCode(204))
                api.report(it,item.Id,"p",item.position,false)
            }
            api.close()
            paths.forEach {
                val report = server.takeRequest(3,TimeUnit.SECONDS)!!
                assertEquals("/Sessions/Playing$it",report.path)
                assertTrue(report.body.readUtf8().contains("\"PositionTicks\":12340000"))
            }
        }
    }

    @Test fun homeDeduplicatesNextUpFromResume() = runBlocking {
        MockWebServer().use { server ->
            val base = normalize(server.url("/").toString())
            val api = Jellyfin(base, "d", Session(base, "", "u", "token"))
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when {
                    request.path!!.startsWith("/Users/u/Items/Resume") -> MockResponse().setBody(
                        """{"Items":[{"Id":"ep3","Type":"Episode","SeriesId":"s1","Name":"Ep 3"}]}"""
                    )
                    request.path!!.startsWith("/Shows/NextUp") -> {
                        assertTrue(request.path!!.contains("EnableResumable=false"))
                        MockResponse().setBody(
                            """{"Items":[{"Id":"ep3","Type":"Episode","SeriesId":"s1","Name":"Ep 3"},
                                {"Id":"ep4","Type":"Episode","SeriesId":"s1"},
                                {"Id":"ep9","Type":"Episode","SeriesId":"s2","Name":"Ep 9"}]}"""
                        )
                    }
                    request.path!!.startsWith("/Users/u/Views") -> MockResponse().setBody(
                        """{"Items":[{"Id":"lib1","Type":"CollectionFolder","CollectionType":"movies","Name":"Movies"}]}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val home = api.home()
            assertEquals(listOf("ep3"), home.resume.map { it.Id })
            assertEquals(listOf("ep4", "ep9"), home.next.map { it.Id })
            assertEquals("movies", home.libraries.single().CollectionType)
        }
    }
}
