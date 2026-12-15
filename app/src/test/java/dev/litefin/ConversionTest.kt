package dev.litefin

import dev.litefin.data.api.*
import dev.litefin.data.download.*
import dev.litefin.data.prefs.Session
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class ConversionTest {
    private val video = Item(Id="episode", MediaStreams=listOf(
        Stream("Video",0, Codec="hevc", BitDepth=10, Height=1080)))

    @Test fun smartChoosesConservativeFormats() {
        assertEquals(Quality.FullHD, DownloadMode.Smart.quality(video))
        val avc = video.copy(MediaStreams=listOf(Stream("Video",0,Codec="h264",BitDepth=8)))
        assertEquals(Quality.Original, DownloadMode.Smart.quality(avc))
        assertEquals(Quality.Original, DownloadMode.Original.quality(video))
        assertEquals(Quality.Low, DownloadMode.Small.quality(avc))
    }

    @Test fun requestsStandaloneTranscodeWithoutTokenInUrl() {
        val api = Jellyfin("https://test.invalid","device", Session("https://test.invalid","","user","secret"))
        val url = api.convertedUrl(video, Quality.FullHD, "play").toHttpUrl()
        assertEquals("/Videos/episode/stream.ts",url.encodedPath)
        assertEquals("false",url.queryParameter("AllowVideoStreamCopy"))
        assertEquals("1080",url.queryParameter("MaxHeight"))
        assertFalse(url.toString().contains("secret"))
    }

    @Test fun partialTransportCannotBeSaved() {
        fun packet(seconds: Long) = ByteArray(188).apply {
            val pts = seconds * 90000
            this[0]=71
            this[1]=64
            this[3]=16
            this[6]=1
            this[7]=0xe0.toByte()
            this[11]=0x80.toByte()
            this[13]=(33 or ((pts shr 29).toInt() and 14)).toByte()
            this[14]=(pts shr 22).toByte()
            this[15]=((pts shr 14) or 1).toByte()
            this[16]=(pts shr 7).toByte()
            this[17]=((pts shl 1) or 1).toByte()
        }
        val progress = TransportProgress(100000)
        progress.accept(packet(2),188)
        progress.accept(packet(52),188)
        assertEquals(50,progress.percent)
        assertFalse(progress.complete)
        progress.accept(packet(102), 50)
        assertFalse(progress.complete)
        progress.accept(packet(102).copyOfRange(50,188),138)
        assertTrue(progress.complete)
    }
}
