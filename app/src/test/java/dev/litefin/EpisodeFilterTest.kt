package dev.litefin

import dev.litefin.data.api.Item
import dev.litefin.data.api.UserData
import dev.litefin.ui.player.WatchFilter
import org.junit.Assert.assertEquals
import org.junit.Test

class EpisodeFilterTest {
    @Test fun filtersUseJellyfinPlayedFlag() {
        val episodes = listOf(Item(Id = "new"), Item(Id = "partial", UserData = UserData(12000000)),
            Item(Id = "complete", UserData = UserData(Played = true)))
        assertEquals(episodes, episodes.filter(WatchFilter.All::includes))
        assertEquals(episodes.take(2), episodes.filter(WatchFilter.Unwatched::includes))
        assertEquals(episodes.takeLast(1), episodes.filter(WatchFilter.Watched::includes))
    }
}
