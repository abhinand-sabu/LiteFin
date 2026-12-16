package dev.litefin

import dev.litefin.data.api.*
import dev.litefin.ui.player.subtitleName
import org.junit.Assert.*
import org.junit.Test

class PlaybackRegressionTest {
    private val movie = Item(Id = "m", Type = "Movie", RunTimeTicks = 87329325420L,
        UserData = UserData(0, true))

    @Test fun partialMovieSurvivesBriefReopenAndOldPlayedFlag() {
        val saved = updatedMovies(emptyList(), movie, 198288, 1234)
        val restored = movie.withBookmark(updatedMovies(saved, movie, 2153, 2000).single())
        assertEquals(198288L, restored.position)
        assertEquals(false, restored.UserData?.Played)
    }

    @Test fun newerServerProgressWinsAndCompletionClears() {
        val saved = updatedMovies(emptyList(), movie, 600000, 1000)
        val newer = movie.copy(UserData = UserData(0, true, "2026-12-16T10:00:00Z"))
        assertEquals(newer, newer.withBookmark(saved.single()))
        assertEquals(30000L, movie.copy(UserData = UserData(300000000)).withBookmark(saved.single()).position)
        assertTrue(updatedMovies(saved, movie, 8732932, 5000).isEmpty())
    }

    @Test fun cleanReleaseLabels() {
        assertEquals("Title S03E05 · SDH", subtitleName("folder/Title.S03E05.1080p.WEB-DL.x265.SDH.srt"))
        assertEquals("English", subtitleName("English.srt"))
        assertEquals("Subtitle", subtitleName(null))
    }
}
