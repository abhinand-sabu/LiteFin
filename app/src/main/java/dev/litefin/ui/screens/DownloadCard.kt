package dev.litefin.ui.screens

import android.media.MediaMetadataRetriever
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import dev.litefin.data.api.Jellyfin
import dev.litefin.data.download.Download
import kotlinx.coroutines.*

private val frames = android.util.LruCache<String, ImageBitmap>(18)
@OptIn(ExperimentalCoroutinesApi::class)
private val frameDispatcher = Dispatchers.IO.limitedParallelism(1)

@Composable
internal fun DownloadCard(api: Jellyfin, file: Download, play: () -> Unit, remove: () -> Unit) {
    val context = LocalContext.current
    val item = file.item
    val key = file.uri + file.bytes
    val extract = dev.litefin.data.prefs.LocalPreferences.current.localFrames
    val frame by produceState(frames.get(key), key, extract) {
        if (extract && value == null) value = withContext(frameDispatcher) {
            ensureActive()
            runCatching {
                val reader = MediaMetadataRetriever()
                try {
                    reader.setDataSource(context, Uri.parse(file.uri))
                    reader.getScaledFrameAtTime(30000000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        320, 180)?.asImageBitmap()?.also { frames.put(key, it) }
                } finally { reader.release() }
            }.getOrNull()
        }
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = "Play offline", onClick = play)
        .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.fillMaxWidth(.34f).aspectRatio(1.78f).clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            frame?.takeIf { extract }?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                ?: if (!item.Id.startsWith("local-")) Artwork(api, item, Modifier.fillMaxSize(), badges = false) else Unit
            Icon(Icons.Default.PlayArrow, "Play offline", Modifier.background(Color.Black.copy(.56f),
                RoundedCornerShape(50)).padding(4.dp), tint = Color.White)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(item.SeriesName ?: item.Name, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (item.SeriesName != null) Text("${item.code}  ${item.Name}", fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val height = item.streams.find { it.Type == "Video" }?.Height
            val details = listOfNotNull(item.minutes.ifBlank { null }, height?.let { "${it}p" },
                Formatter.formatFileSize(context, file.bytes))
            Text(details.joinToString(" · "), color = muted, fontSize = 12.sp)
            Text(listOfNotNull(if (file.converted) "H.264" else item.Container?.uppercase(),
                file.audioLabel, file.subtitles.size.takeIf { it > 0 }?.let { "CC ×$it" }).joinToString(" · "),
                color = accent, fontSize = 12.sp)
            if (file.missing > 0) Text("${file.missing} unavailable subtitles", color = MaterialTheme.colorScheme.error)
        }
        IconButton(onClick = remove) {
            Icon(Icons.Default.Delete, "Remove ${item.Name}", Modifier.size(19.dp), tint = muted)
        }
    }
    HorizontalDivider(color = muted.copy(.15f))
}
