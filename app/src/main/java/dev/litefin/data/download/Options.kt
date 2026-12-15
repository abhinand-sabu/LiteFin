package dev.litefin.data.download

import dev.litefin.data.api.*
import kotlinx.serialization.Serializable

@Serializable
data class Options(val audio: Int? = null, val texts: List<Int> = emptyList(), val languages: List<String> = emptyList())

@Serializable
data class SavedText(val track: Stream, val file: String)

internal fun Item.downloadRate(quality: Quality): Int {
    val video = streams.firstOrNull { it.Type == "Video" }
    val duration = (RunTimeTicks ?: 0) / 10000000
    val source = video?.BitRate?.takeIf { it > 0 } ?: MediaSources?.firstOrNull()?.Bitrate
        ?: originalSize()?.takeIf { duration > 0 }?.let { (it * 8 / duration).coerceAtMost(100000000).toInt() }
    val height = minOf(video?.Height ?: 1080, quality.height)
    val range = when {
        height <= 480 -> 1000000..1500000
        height <= 720 -> 2000000..3000000
        else -> 4000000..5000000
    }
    val ratio = if (video?.Codec?.lowercase() in listOf("hevc","h265","av1","vp9")) 1.35 else 1.0
    return ((source ?: range.first) * ratio).toInt().coerceIn(range)
}

private fun Item.originalSize() = MediaSources?.firstOrNull()?.Size?.takeIf { it > 0 }
internal fun Item.estimate(quality: Quality): Long? {
    if (quality == Quality.Original) return originalSize()
    val ticks = RunTimeTicks?.takeIf { it > 0 } ?: return null
    return ((downloadRate(quality) + 128000) * (ticks / 10000000.0) * 1.06 / 8).toLong()
}
