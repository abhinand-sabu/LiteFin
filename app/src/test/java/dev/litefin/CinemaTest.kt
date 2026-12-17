package dev.litefin

import dev.litefin.data.api.*
import org.junit.Assert.*
import org.junit.Test

class CinemaTest {
    private fun movie(n: Int) = Item(Id = n.toString(), Type = "Movie")

    @Test fun splitsUniqueVideosWithoutLosingOrder() {
        for (count in 0..12) {
            val items = (1..count).map(::movie)
            val rows = homeRows(items.flatMap { listOf(it, it) }, items, items)
            assertEquals(items.take(3), rows.hero)
            assertEquals(items.drop(3), rows.continuing)
            assertTrue(rows.next.isEmpty() && rows.recent.isEmpty())
        }
    }

    @Test fun nextEpisodeStaysVisibleAndSeriesPosterIsNotRepeated() {
        val current = Item(Id = "e10", Type = "Episode", SeriesId = "s")
        val next = current.copy(Id = "e11")
        val rows = homeRows(listOf(current), listOf(current, next, next),
            listOf(current, next, Item(Id = "s", Type = "Series"), movie(1)))
        assertEquals(listOf(current), rows.hero)
        assertEquals(listOf(next), rows.next)
        assertEquals(listOf(movie(1)), rows.recent)
    }

    @Test fun reducingSpotlightKeepsAllOtherItems() {
        val all = (1..5).map(::movie)
        for (count in 0..3) {
            val rows = homeRows(all, emptyList(), all, count)
            assertEquals(count, rows.hero.size)
            assertEquals(all, rows.hero + rows.continuing)
        }
    }

    @Test fun emptyResumeFeaturesRecentTitlesOnlyOnce() {
        val rows = homeRows(emptyList(), emptyList(), (1..6).map(::movie))
        assertEquals((1..3).map(::movie), rows.hero)
        assertEquals((4..6).map(::movie), rows.recent)
        assertTrue(rows.continuing.isEmpty())
    }
}
