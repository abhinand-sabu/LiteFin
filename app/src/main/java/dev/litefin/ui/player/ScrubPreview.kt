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
import kotlinx.coroutines.flow.first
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

private class Sheets(private val api: Jellyfin, private val item: Item) {
    private var last = -1L
    private var image: Bitmap? = null
    val grid = item.Trickplay?.get(item.sourceId)?.values?.filter {
        it.Width in 1..640 && it.Height in 1..640 && it.Interval > 0 && it.ThumbnailCount > 0 &&
            it.TileWidth in 1..32 && it.TileHeight in 1..32
    }?.minByOrNull { it.Width }

    fun frame(ms: Long): Bitmap? {
        val g = grid ?: return null
        val index = (ms / g.Interval).coerceIn(0, g.ThumbnailCount - 1L)
        val sheet = index / (g.TileWidth * g.TileHeight)
        if (sheet != last) {
            val request = Request.Builder().url("${api.base}/Videos/${item.Id}/Trickplay/${g.Width}/$sheet.jpg?MediaSourceId=${item.sourceId}")
                .header("Authorization", api.authorization).build()
            image = previewClient.newCall(request).execute().use {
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
            }
            last = sheet
        }
        val bitmap = image ?: return null
        val w = bitmap.width / g.TileWidth
        val h = g.Height * w / g.Width
        return Bitmap.createBitmap(bitmap, (index % g.TileWidth).toInt() * w,
            (index / g.TileWidth % g.TileHeight).toInt() * h, w, h)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private val previewIO = Dispatchers.IO.limitedParallelism(1)

@Composable
internal fun ScrubPreview(api: Jellyfin, item: Item, uri: String?, ms: Long, duration: Long) {
    val context = LocalContext.current
    val sheets = remember(api, item.Id) { Sheets(api, item) }
    val grid = if (uri == null) sheets.grid else null
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    val latest by rememberUpdatedState(ms)
    LaunchedEffect(sheets, uri) {
        val interval = grid?.Interval ?: 3000
        var previous = -1L
        while (isActive) {
            snapshotFlow { latest / interval }.first { it != previous }
            if (grid == null) delay(if (uri == null) 250 else 90)
            val target = latest
            previous = target / interval
            val bitmap = withContext(previewIO) {
                ensureActive()
                runCatching {
                    if (grid != null) sheets.frame(target) else {
                        val reader = MediaMetadataRetriever()
                        try {
                            if (uri != null) reader.setDataSource(context, Uri.parse(uri))
                            else {
                                val length = item.MediaSources?.firstOrNull()?.Size ?: return@runCatching null
                                reader.setDataSource(Ranges(api, item, length))
                            }
                            reader.getScaledFrameAtTime(target * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 256, 144)
                        } finally { reader.release() }
                    }
                }.getOrNull()
            }
            frame = bitmap?.asImageBitmap()
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
        val width = minOf(146.dp, maxWidth)
        Column(Modifier.offset(x = (maxWidth - width) * (ms.toFloat() / duration.coerceAtLeast(1)).coerceIn(0f,1f))
            .width(width).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(.88f)),
            horizontalAlignment = Alignment.CenterHorizontally) {
            frame?.let { Image(it, null, Modifier.fillMaxWidth().aspectRatio(1.78f), contentScale = ContentScale.Crop) }
            Text(time(ms), Modifier.padding(vertical = 4.dp), color = Color.White, fontSize = 13.sp)
        }
    }
}
