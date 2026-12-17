package dev.litefin

import dev.litefin.data.api.*
import dev.litefin.data.download.validRange
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ReleaseTests {
    private val row = Item(Id = "10", Type = "Episode", SeriesId = "show", IndexNumber = 10)
    private val mark = EpisodeStart("10", "show", 3, 10, 10000, 24000)

    @Test fun resumeAfterShortSession() {
        val rows = listOf(row.copy(Id = "7"), row, Item(Id = "movie", Type = "Movie"))
        val result = mergeResume(rows, listOf(mark), listOf(mark))
        assertEquals(listOf("10", "movie"), result.map { it.Id })
        assertEquals(24000L, result.first().position)
        assertTrue(mark.precedes(row.copy(Id = "11", IndexNumber = 11)))
        assertFalse(mark.precedes(row.copy(Id = "9", IndexNumber = 9)))
    }

    @Test fun finishedEpisodeDoesNotRevealOlderProgress() {
        val done = mark.copy(positionMs = 0, finished = true)
        val rows = listOf(row, row.copy(Id = "7"))
        assertTrue(mergeResume(rows, listOf(done), listOf(done)).isEmpty())
        assertTrue(mergeResume(rows.drop(1), listOf(done), listOf(done)).isEmpty())
    }

    @Test fun newerServerPositionWins() {
        val newer = row.copy(UserData = UserData(500000000, LastPlayedDate = "2026-12-01T00:00:00Z"))
        assertEquals(50000L, newer.withEpisode(listOf(mark)).position)
    }

    @Test fun oldAnchorsDontInventPlaybackPositions() {
        val legacy = Json.decodeFromString<EpisodeStart>("""{"id":"10","series":"show","season":3,"number":10,"time":10000}""")
        assertEquals(0L, row.withEpisode(listOf(legacy)).position)
    }

    @Test fun distinguishPrivateAndTailnetAddresses() {
        assertEquals("Tailscale", routeLabel("https://media.home.ts.net"))
        assertEquals("Tailscale", routeLabel("http://100.64.1.3:8096"))
        assertEquals("Server", routeLabel("https://100.128.1.3"))
        assertEquals("LAN", routeLabel("http://192.168.1.7:8096"))
    }

    @Test fun requireExactResumeRange() {
        assertTrue(validRange("bytes 100-199/200", 100, 200))
        assertFalse(validRange("bytes 0-199/200", 100, 200))
        assertFalse(validRange("bytes 100-200/201", 100, 200))
        assertFalse(validRange(null, 100, 200))
    }
}
