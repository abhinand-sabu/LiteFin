package dev.litefin

import dev.litefin.data.api.Quality
import dev.litefin.data.download.BytePacer
import dev.litefin.data.prefs.*
import dev.litefin.ui.player.lowerQuality
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class BufferTest {
    @Test fun lowerBitratesOnly() {
        assertEquals(Quality.HD, lowerQuality(Quality.FullHD, null, null))
        assertEquals(Quality.SD, lowerQuality(Quality.Original, 3000000, 1080))
        assertEquals(Quality.Low, lowerQuality(Quality.Original, 6000000, 480))
        assertNull(lowerQuality(Quality.Saver, null, null))
        assertNull(lowerQuality(Quality.Original, 200000, 720))
    }

    @Test fun sharedDownloadPacingDoesNotBankIdleTime() {
        val clock = BytePacer()
        assertEquals(0L, clock.reserve(0, 100000, 2000000))
        assertEquals(50L, clock.reserve(0, 100000, 1000000))
        assertEquals(150L, clock.reserve(0, 100000, 1000000))
        assertEquals(0L, clock.reserve(5000, 100000, 2000000))
        assertEquals(50L, clock.reserve(5000, 100000, 2000000))
    }

    @Test fun oldExplicitQualityAndNewAuto() {
        assertTrue(readPreferences("{}", null, null).adaptive)
        assertFalse(readPreferences("""{"quality":"HD"}""", null, null).adaptive)
        assertFalse(readPreferences(Json.encodeToString(Preferences(adaptive = false)), null, null).adaptive)
    }

    @Test fun subtitlesSurviveRelaunch() {
        val p = Preferences().withCaptions("ep", true, "eng", 4)
        val saved = readPreferences(Json.encodeToString(p), null, null)
        assertEquals(Language.English, saved.subtitle)
        assertEquals(Captions.On, saved.captions)
        assertEquals(4, saved.captionTrack)
        val off = saved.withCaptions("ep", false, null)
        assertEquals(Captions.Off, readPreferences(Json.encodeToString(off), null, null).captions)
    }
}
