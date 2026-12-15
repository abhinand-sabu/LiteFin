package dev.litefin

import dev.litefin.data.api.*
import dev.litefin.data.prefs.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class PreferencesTest {
    @Test fun preservesOrientationWhenUpgrading() {
        val p = readPreferences(null, "System", "Portrait")
        assertEquals(Orientation.System, p.browsing)
        assertEquals(Orientation.Portrait, p.playback)
        assertEquals(Preferences(), readPreferences("{}", "System", "Portrait"))
    }

    @Test fun holdSpeedDefaultsOnAndCanBeDisabledWithoutChangingPlaybackSpeed() {
        val old = readPreferences("""{"speed":1.5}""", null, null)
        assertTrue(old.holdToSpeed)
        val saved = readPreferences(Json.encodeToString(old.copy(holdToSpeed = false)), null, null)
        assertFalse(saved.holdToSpeed)
        assertEquals(1.5f, saved.speed)
    }

    @Test fun roundTripsNewSettings() {
        val p = Preferences(columns = 5, subtitle = Language.Malayalam, speed = 1.25f,
            nextRow = false, captions = Captions.On, accent = Accent.Lagoon, playback = Orientation.System)
        assertEquals(p, readPreferences(Json.encodeToString(p), null, null))
        assertTrue(p.subtitle.matches("mal"))
        assertTrue(p.subtitle.matches("ml-IN"))
        assertFalse(p.subtitle.matches("eng"))
    }

    @Test fun invalidPreferencesRecover() {
        assertEquals(Preferences(), readPreferences("{", null, null))
        val p = readPreferences("""{"columns":-1,"quality":"removed","extra":true}""", null, null)
        assertEquals(2, p.columns)
        assertEquals(Quality.Original, p.quality)
    }

    @Test fun hevcCompatibilityOnlyOverridesOriginalForHevc() {
        val episode = Item(Id = "episode", MediaStreams = listOf(Stream("Video",0,Codec = "hevc")))
        val p = Preferences(convertHevc = true)
        assertEquals(Quality.HD, p.startingQuality(episode))
        assertEquals(Quality.Original, Preferences().startingQuality(episode))
        assertEquals(Quality.Low, p.copy(quality = Quality.Low).startingQuality(episode))
        assertEquals(Quality.Original, p.startingQuality(episode.copy(MediaStreams = null)))
    }

    @Test fun disabledRowsSkipNetworkCalls() = runBlocking {
        MockWebServer().use { server ->
            repeat(3) { server.enqueue(MockResponse().setBody("""{"Items":[]}""")) }
            val base = normalize(server.url("/").toString())
            val api = Jellyfin(base,"d",Session(base,"","u","key"))
            api.home(false, false)
            assertEquals(1, server.requestCount)
            assertEquals("/Users/u/Views", server.takeRequest().path)
        }
    }
}
