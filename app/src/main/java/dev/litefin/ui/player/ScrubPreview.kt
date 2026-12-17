package dev.litefin.ui.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.litefin.data.api.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.conflate
import okhttp3.*
import java.util.concurrent.TimeUnit

private val previewClient = OkHttpClient.Builder().followRedirects(false)
    .callTimeout(2, TimeUnit.SECONDS).build()

// A keyframe probe gets a small, bounded window of the original, never a second full stream.
private class Ranges(val api: Jellyfin, val item: Item, val length: Long) : MediaDataSource() {
    private val chunks = mutableMapOf<Long, ByteArray>()
    private val deadline = SystemClock.elapsedRealtime() + 2200
    override fun getSize() = length
    override fun close() = chunks.clear()
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position !in 0 until length || SystemClock.elapsedRealtime() > deadline) return -1
        val start = position / 131072 * 131072
        val bytes = chunks[start] ?: run {
            if (chunks.size >= 12) return -1
            val end = minOf(start + 131071, length - 1)
            val request = Request.Builder().url("${api.base}/Videos/${item.Id}/stream?static=true&MediaSourceId=${item.sourceId}")
                .header("Authorization", api.authorization).header("Range", "bytes=$start-$end").build()
            previewClient.newCall(request).execute().use {
                if (it.code != 206 || it.header("Content-Range") != "bytes $start-$end/$length") return -1
                it.body!!.source().readByteArray(end - start + 1).also { data -> chunks[start] = data }
            }
        }
        val index = (position - start).toInt()
        val count = minOf(size, bytes.size - index)
        bytes.copyInto(buffer, offset, index, index + count)
        return count
    }
}

internal fun Item.previewGrid(): PreviewGrid? {
    val tracks = Trickplay ?: return null
    val source = tracks[sourceId] ?: tracks.entries.firstOrNull {
        it.key.replace("-", "").equals(sourceId.replace("-", ""), true)
    }?.value ?: return null
    return source.values.filter {
        it.Width in 1..640 && it.Height in 1..640 && it.Interval > 0 && it.ThumbnailCount > 0 &&
            it.TileWidth in 1..32 && it.TileHeight in 1..32
    }.minByOrNull { it.Width }
}

internal fun PreviewGrid.frameIndex(ms: Long) = (ms / Interval).coerceIn(0, ThumbnailCount - 1L)

private class Sheets(private val api: Jellyfin, private val item: Item) {
    // Keep adjacent sheets for direction changes. Only accessed on previewIO.
    private val sheets = android.util.LruCache<Long, Bitmap>(2)
    fun frame(g: PreviewGrid, ms: Long): Bitmap? {
        val index = g.frameIndex(ms)
        val sheet = index / (g.TileWidth * g.TileHeight)
        val bitmap = sheets.get(sheet) ?: run {
            val request = Request.Builder().url("${api.base}/Videos/${item.Id}/Trickplay/${g.Width}/$sheet.jpg?MediaSourceId=${item.sourceId}")
                .header("Authorization", api.authorization).build()
            previewClient.newCall(request).execute().use {
                if (!it.isSuccessful) return null
                val input = it.body!!.source()
                if (input.request(4194305)) return null
                val bytes = input.readByteArray()
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                if (options.outWidth !in 1..8192 || options.outHeight !in 1..8192) return null
                options.inJustDecodeBounds = false
                options.inPreferredConfig = Bitmap.Config.RGB_565
                options.inSampleSize = 1
                val pixels = options.outWidth.toLong() * options.outHeight
                while (pixels / options.inSampleSize / options.inSampleSize > 3000000) {
                    options.inSampleSize *= 2
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            }?.also { sheets.put(sheet, it) } ?: return null
        }
        val w = bitmap.width / g.TileWidth
        val h = g.Height * w / g.Width
        return Bitmap.createBitmap(bitmap, (index % g.TileWidth).toInt() * w,
            (index / g.TileWidth % g.TileHeight).toInt() * h, w, h)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private val previewIO = Dispatchers.IO.limitedParallelism(1)

internal class PreviewFrames(private val api: Jellyfin, private val item: Item, private val uri: String?) {
    private val sheets = Sheets(api, item)
    private var grid by mutableStateOf(if (uri == null) item.previewGrid() else null)
    val interval get() = grid?.Interval ?: 3000
    val waitMs get() = when { grid != null -> 25L; uri != null -> 70L; else -> 140L }

    // Check again on demand. Don't poll the server while nobody is scrubbing.
    private var checkAfter = SystemClock.elapsedRealtime() + 60_000
    private var failedProbes = 0
    private var probeAfter = 0L

    suspend fun warm(ms: Long) {
        val current = grid ?: return
        withContext(previewIO) { runCatching { sheets.frame(current, ms) } }
    }

    suspend fun refreshGrid() {
        if (uri != null || grid != null || SystemClock.elapsedRealtime() < checkAfter) return
        checkAfter = SystemClock.elapsedRealtime() + 60_000
        try {
            grid = withContext(Dispatchers.IO) { api.detail(item.Id).previewGrid() }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* A later drag can retry. */ }
    }

    private val cache = android.util.LruCache<Long, ImageBitmap>(12)
    private fun key(ms: Long) = grid?.frameIndex(ms) ?: -(ms / 3000) - 1
    fun cached(ms: Long) = cache.get(key(ms))

    suspend fun read(context: android.content.Context, ms: Long): ImageBitmap? = withContext(previewIO) {
        ensureActive()
        cached(ms)?.let { return@withContext it }
        val key = key(ms)
        val tile = grid?.let { runCatching { sheets.frame(it, ms) }.getOrNull() }
        ensureActive()
        if (tile == null && SystemClock.elapsedRealtime() < probeAfter) return@withContext null
        val result = runCatching {
            val bitmap = tile ?: run {
                val reader = MediaMetadataRetriever()
                try {
                    if (uri != null) reader.setDataSource(context, Uri.parse(uri))
                    else {
                        val length = item.MediaSources?.firstOrNull()?.Size ?: return@runCatching null
                        reader.setDataSource(Ranges(api, item, length))
                    }
                    reader.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 256, 144)
                } finally { reader.release() }
            }
            bitmap?.asImageBitmap()?.also { cache.put(key, it) }
        }.getOrNull()
        if (result != null) failedProbes = 0
        else if (++failedProbes >= 2) {
            // A decoder that cannot read this source must not repeatedly pull
            // video chunks while the user drags. Tiles bypass the cooldown.
            probeAfter = SystemClock.elapsedRealtime() + 60_000
            failedProbes = 0
        }
        result
    }
}

@Composable
internal fun ScrubPreview(frames: PreviewFrames, ms: Long, duration: Long) {
    val context = LocalContext.current
    var frame by remember(frames) { mutableStateOf(frames.cached(ms)) }
    val latest by rememberUpdatedState(ms)
    LaunchedEffect(frames) { frames.refreshGrid() }
    LaunchedEffect(frames, frames.interval) {
        // Always show completed work, then jump directly to the newest finger position.
        snapshotFlow { latest / frames.interval }.conflate().collect {
            if (frames.cached(latest) == null) delay(frames.waitMs)
            val target = latest
            val result = frames.read(context, target)
            if (result != null || latest / frames.interval == target / frames.interval) frame = result
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
        val width = minOf(146.dp, maxWidth)
        Column(Modifier.offset(x = (maxWidth - width) * (ms.toFloat() / duration.coerceAtLeast(1)).coerceIn(0f,1f))
            .width(width).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(.88f)),
            horizontalAlignment = Alignment.CenterHorizontally) {
            (frames.cached(ms) ?: frame)?.let {
                Image(it, "Seek preview", Modifier.fillMaxWidth().aspectRatio(1.78f), contentScale = ContentScale.Crop)
            }
            Text(time(ms), Modifier.padding(vertical = 4.dp), color = Color.White, fontSize = 13.sp)
        }
    }
}
