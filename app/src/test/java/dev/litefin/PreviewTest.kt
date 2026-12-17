package dev.litefin

import dev.litefin.data.api.*
import dev.litefin.ui.player.frameIndex
import dev.litefin.ui.player.previewGrid
import org.junit.Assert.*
import org.junit.Test

class PreviewTest {
    private val grid = PreviewGrid(320, 180, 10, 10, 215, 10000)
    @Test fun matchesSourceWithoutUsingAnotherVersion() {
        val item = Item(Id = "movie", MediaSources = listOf(Source("ab-12")),
            Trickplay = mapOf("AB12" to mapOf("320" to grid, "160" to grid.copy(Width = 160, Interval = 0))))
        assertEquals(grid, item.previewGrid())
        assertNull(item.copy(MediaSources = listOf(Source("different"))).previewGrid())
        assertNull(item.copy(Trickplay = emptyMap()).previewGrid())
    }

    @Test fun positionsUseTheCorrectSheetAndClampToTheLastImage() {
        assertEquals(0L, grid.frameIndex(-1))
        assertEquals(99L, grid.frameIndex(999999))
        assertEquals(100L, grid.frameIndex(1000000))
        assertEquals(214L, grid.frameIndex(9999999))
    }
}
