package dev.litefin.data.download

import dev.litefin.data.api.Item
import dev.litefin.data.api.Quality
import dev.litefin.data.api.Stream

enum class DownloadMode(val label: String, val target: Quality?) {
    Smart("Smart", null),
    Full("1080p · H.264", Quality.FullHD),
    HD("720p · H.264", Quality.HD),
    Small("480p · H.264", Quality.Low),
    Original("Original", Quality.Original);

    fun quality(item: Item): Quality {
        target?.let { return it }
        val video = item.streams.firstOrNull { it.Type == "Video" }
        val height = video?.Height ?: 1080
        if (height <= 1080 && video?.Codec?.lowercase() in listOf("h264", "avc", "avc1") &&
            (video?.BitDepth ?: 8) <= 8 && video?.Profile?.contains("10") != true) return Quality.Original
        return if (height <= 720) Quality.HD else Quality.FullHD
    }
}

internal fun Item.converted(quality: Quality): Item {
    val height = minOf(quality.height, streams.firstOrNull { it.Type == "Video" }?.Height ?: quality.height)
    return copy(Container = "ts", MediaSources = null, MediaStreams = listOf(
        Stream("Video", 0, Codec = "h264", Height = height, BitDepth = 8),
        Stream("Audio", 1, Codec = "aac")
    ))
}

// Progressive TS responses often have no Content-Length. Track video presentation
// timestamps across arbitrary HTTP chunk boundaries without buffering the movie.
internal class TransportProgress(private val durationMs: Long) {
    private val packet = ByteArray(188)
    private var used = 0
    private var first = -1L
    var elapsed = 0L
        private set
    val percent get() = if (durationMs > 0) (elapsed * 100 / durationMs).coerceAtMost(99).toInt() else -1
    val complete get() = used == 0 && first >= 0 &&
        (durationMs <= 0 || elapsed >= durationMs - minOf(3000L, durationMs / 20 + 150))

    fun accept(bytes: ByteArray, count: Int) {
        var offset = 0
        while (offset < count) {
            val size = minOf(188 - used, count - offset)
            bytes.copyInto(packet, used, offset, offset + size)
            used += size
            offset += size
            if (used == 188) {
                readPacket()
                used = 0
            }
        }
    }

    private fun b(i: Int) = packet[i].toInt() and 255
    private fun readPacket() {
        require(b(0) == 0x47)
        if (b(1) and 64 == 0 || b(3) and 16 == 0) return
        val p = if (b(3) and 32 == 0) 4 else 5 + b(4)
        if (p + 14 > 188 || b(p) != 0 || b(p+1) != 0 || b(p+2) != 1 ||
            b(p+3) !in 224..239 || b(p+7) and 128 == 0) return
        val pts = ((b(p+9) and 14).toLong() shl 29) or
            (b(p+10).toLong() shl 22) or ((b(p+11) shr 1).toLong() shl 15) or
            (b(p+12).toLong() shl 7) or (b(p+13) shr 1).toLong()
        if (first < 0) first = pts
        val delta = (pts - first) and ((1L shl 33) - 1)
        if (delta < (1L shl 32)) elapsed = maxOf(elapsed, delta / 90)
    }
}
