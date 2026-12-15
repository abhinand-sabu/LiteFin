package dev.litefin

import dev.litefin.data.api.*
import dev.litefin.data.prefs.*
import dev.litefin.ui.player.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class PlayerTest {
    @Test fun castingUsesCompatibleVideoAndKeepsQualityLimits() {
        assertEquals(Quality.FullHD, castQuality(Quality.Original))
        assertEquals(Quality.HD, castQuality(Quality.HD))
        assertEquals(Quality.Low, castQuality(Quality.Low))
    }

    @Test fun main10ConversionPreservesFullHd() {
        val video = Stream("Video", 0, Codec = "hevc", Profile = "Main 10", Height = 1080)
        assertTrue(needsMain10(video))
        assertTrue(needsMain10(video.copy(Profile = null, BitDepth = 10)))
        assertFalse(needsMain10(video.copy(Profile = "Main")))
        assertFalse(needsMain10(video.copy(Codec = "h264")))
        assertEquals(Quality.FullHD, serverQuality(1080))
        assertEquals(Quality.HD, serverQuality(720))
    }

    @Test fun thermalLimitAvoidsUpscalingAndRepeatedTranscoding() {
        assertTrue(needsCooling(Quality.Original, 1080, "c2.vendor.avc"))
        assertTrue(needsCooling(Quality.Original, 720, "ffmpegVideo"))
        assertFalse(needsCooling(Quality.Original, 720, "c2.vendor.avc"))
        assertFalse(needsCooling(Quality.HD, 720, "ffmpegVideo"))
        assertFalse(needsCooling(Quality.Low, 480, null))
    }

    @Test fun decoderFallbackIsBounded() {
        assertEquals(Quality.HD, recoveryQuality(Quality.Original, true, 4003))
        assertEquals(Quality.HD, recoveryQuality(Quality.FullHD, true, 4003))
        assertNull(recoveryQuality(Quality.HD, true, 4003))
        assertNull(recoveryQuality(Quality.Original, false, 4003))
        assertNull(recoveryQuality(Quality.Original, true, 2004))
    }

    @Test fun swipeIsRelativeAndClamped() {
        assertEquals(.75f, gestureLevel(.25f, -350f, 1000, 70, true), .001f)
        assertEquals(.02f, gestureLevel(.1f, 700f, 1000, 70, true), .001f)
        assertEquals(0f, gestureLevel(.1f, 700f, 1000, 70, false), .001f)
        assertEquals(1f, gestureLevel(.9f, -300f, 1000, 70, false), .001f)
    }

    @Test fun automaticModeRespectsExistingTracksAndExplicitOff() {
        val p = Preferences()
        assertFalse(p.shouldSearch(true, false))
        assertTrue(p.shouldSearch(false, false))
        assertTrue(p.shouldSearch(true, true))
        assertTrue(p.copy(online = OnlineMode.Prefer).shouldSearch(true, false))
        assertFalse(p.copy(captions = Captions.Off).shouldSearch(false, true))
        assertFalse(p.copy(online = OnlineMode.Manual).shouldSearch(false, true))
        assertEquals(Language.English,p.searchLanguage)
        assertEquals(Language.Malayalam,p.copy(subtitle = Language.Malayalam).searchLanguage)
    }

    @Test fun automaticSelectionSkipsUnsupportedAndForcedTracks() {
        fun track(id: String) = RemoteSubtitle(id, Format = "SRT")
        val rows = listOf(track("popular").copy(DownloadCount = 200),
            track("exact").copy(IsHashMatch = true), track("forced").copy(Forced = true),
            track("other").copy(ThreeLetterISOLanguageName = "spa"), track("unsupported").copy(Format = "pgs"),
            track("machine").copy(MachineTranslated = true))
        val sorted = rankSubtitles(rows, "eng")
        assertEquals(listOf("exact","popular","machine","forced"),sorted.map { it.Id })
        assertEquals(listOf("exact"),Preferences(exactOnly = true).autoCandidates(sorted).map { it.Id })
        assertEquals(emptyList<RemoteSubtitle>(), Preferences().autoCandidates(sorted.drop(2)))
    }

    @Test fun subtitlePreviewUsesOnlyAuthenticatedGet() = runBlocking {
        MockWebServer().use { server ->
            val base = normalize(server.url("/jf").toString())
            val api = Jellyfin(base,"device",Session(base,"","u","key"))
            server.enqueue(MockResponse().setBody("""[{"Id":"abc&123","Format":"srt","Unknown":42}]"""))
            server.enqueue(MockResponse().setBody("captions"))
            val result = api.findSubtitles("movie","eng").single()
            assertEquals("captions",api.subtitleFile(result).decodeToString())
            val query = server.takeRequest()
            assertEquals("/jf/Items/movie/RemoteSearch/Subtitles/eng",query.path)
            assertEquals("GET",query.method)
            val file = server.takeRequest()
            assertEquals("GET",file.method)
            assertEquals("/jf/Providers/Subtitles/Subtitles/abc&123",file.path)
            assertTrue(file.getHeader("Authorization")!!.contains("Token=\"key\""))
        }
    }
}
