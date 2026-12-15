package dev.litefin.ui.player

import dev.litefin.data.api.Quality

internal fun recoveryQuality(current: Quality, enabled: Boolean, error: Int): Quality? {
    if (!enabled || current == Quality.HD) return null
    // Only retry format, decoder and audio sink failures. An authentication
    // or network error won't be fixed by requesting a different bitrate.
    return if (error in 3000..5999) Quality.HD else null
}
