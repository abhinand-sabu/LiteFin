package dev.litefin.ui.player

import dev.litefin.data.api.Quality

internal fun needsMain10(video: dev.litefin.data.api.Stream?) =
    video?.Codec?.lowercase() in setOf("hevc", "h265", "h.265") &&
        (video?.BitDepth == 10 || video?.Profile?.replace(" ", "")?.equals("Main10", true) == true)

internal fun serverQuality(height: Int) = if (height > 720) Quality.FullHD else Quality.HD

internal fun recoveryQuality(current: Quality, enabled: Boolean, error: Int): Quality? {
    if (!enabled || current == Quality.HD) return null
    // Only retry format, decoder and audio sink failures. An authentication
    // or network error won't be fixed by requesting a different bitrate.
    return if (error in 3000..5999) Quality.HD else null
}

internal fun softwareDecoder(name: String?) = name?.lowercase()?.let {
    it.startsWith("omx.google.") || it.startsWith("c2.android.") ||
        it.contains("ffmpeg") || it.contains(".sw.") || it.startsWith("c2.google.")
} == true

internal fun needsCooling(quality: Quality, height: Int, decoder: String?) =
    quality == Quality.FullHD || (quality == Quality.Original && (height > 720 || softwareDecoder(decoder)))
